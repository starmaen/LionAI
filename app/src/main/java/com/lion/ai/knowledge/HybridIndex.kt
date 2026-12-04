package com.lion.ai.knowledge

/**
 * بحث هجين داخل التطبيق فوق فهرس مقاطع الشيفرة — «الاسترجاع» الذي يجعل lion-1 يقتبس بدل أن يخمّن.
 *
 * المشكلة التي يحلّها:
 *  lion-1 لا يعرف ملفات المشروع. الأدوات الحالية تُعيد الملف كاملاً (أو صفحة 60 ألف حرف)،
 *  فسياق 4096 رمز يمتلئ بسطور لا علاقة لها بالسؤال، فيبدأ النموذج بالتخمين.
 *  المطلوب: إعادة **أفضل 5–8 مقاطع** مع `path:line`، بميزانية أحرف صغيرة.
 *
 * التصميم (بلا أي مكتبة جديدة):
 *  - فهرس في الذاكرة لكل ملفات المشروع (آلاف الملفات، أحجام ميغابايتات: مقبول على الهاتف).
 *  - تقطيع **بحدود دلالية**: دالة/كلاس/Composable/عنوان Markdown وحدة تقطيع، لا قطع أعمى كل 1600 حرف.
 *  - تمثيل كل مقطع: رموز مطبَّعة (عربية + إنجليزي) مع جذع خفيف من [ArabicLexicon].
 *  - ثلاث إشارات تُدمج: مطابقة الرموز (تشابه جيب التمام على التكرار)، اسم الملف/المسار، والقرب من
 *    «رمز مفرد» في السؤال (مثل `fileSearch` أو `McpToolIndex`). الدمج بـRRF بدل جمع أوزان عشوائية.
 *  - التضمينات (embeddings) **ليست مطلوبة** لهذه الخطوة: على مستودع بهذا الحجم يتفوّق البحث
 *    المعجمي الجيد على تضمين 1.5B في الدقة/الزمن. تُضاف لاحقاً كإشارة رابعة اختيارية عبر llama-server.
 *
 * الاستخدام:
 *  val idx = HybridIndex.build(files)         // files: List<IndexedFile(path, text)>
 *  idx.search("أين يُستخدم hostOf؟")          // List<Hit(path, startLine, endLine, snippet)>
 *  idx.render(hits)                           // كتلة موجزة للمطالبة، ≤ maxChars
 *
 * حدود مقصودة: لا يحلّل AST ولا يتبع مراجع الكود عبر الملفات؛ يطابق نصاً ورموزاً فقط.
 */
internal object HybridIndex {

    /** مقطع واحد من ملف: سطر البداية/النهاية (1-based) ونصّه المطبَّع. */
    internal data class Chunk(
        val path: String,
        val startLine: Int,
        val endLine: Int,
        val text: String,
        val tokens: Map<String, Int>,
        val header: String = ""
    )

    /** نتيجة بحث. */
    internal data class Hit(val chunk: Chunk, val score: Double) {
        val location: String get() = "${chunk.path}:${chunk.startLine}"
    }

    internal data class IndexedFile(val path: String, val text: String)

    private const val MAX_CHUNK_LINES = 45
    private const val MIN_CHUNK_LINES = 4
    private const val DEFAULT_TOP = 6
    private const val MAX_FILE_BYTES = 400_000       // ملفات مولّدة/ضخمة تُتجاهل: لا قيمة للمقاطع
    private const val RRF_K = 60.0                   // ثابت دمج الرُتب المعياري

    /** حدود تبدأ عندها وحدة دلالية جديدة في Kotlin/Java/TS/Python/Markdown. */
    private val BOUNDARY = Regex(
        "^(\\s{0,4}(?:@Composable|@Test|internal|private|public|protected|suspend|override|inline|data|sealed|abstract|open|enum|object|class|interface|fun|val|var|def|function|export|async|const)\\b" +
            "|#{1,3}\\s|/{2,3}\\s|/\\*|\\*)"
    )

    // ---------------------------------------------------------------- build

    /** يبني فهرساً من ملفات معطاة. الملفات الأكبر من [MAX_FILE_BYTES] تُتجاهل بهدوء. */
    fun build(files: List<IndexedFile>): List<Chunk> {
        val out = ArrayList<Chunk>(files.size * 4)
        for (f in files) {
            if (f.text.length > MAX_FILE_BYTES || f.text.isBlank()) continue
            out += chunk(f)
        }
        return out
    }

    /** تقطيع ملف واحد إلى مقاطع دلالية. مفصولة عن [build] لتُختبر وحدها. */
    internal fun chunk(file: IndexedFile): List<Chunk> {
        val lines = file.text.split('\n')
        val bounds = mutableListOf(0)
        for (i in 1 until lines.size) {
            if (BOUNDARY.containsMatchIn(lines[i]) && i - bounds.last() >= MIN_CHUNK_LINES) bounds += i
        }
        // سقف الطول: قسّم أي كتلة أطول من MAX_CHUNK_LINES.
        val finalBounds = mutableListOf<Int>()
        for ((k, start) in bounds.withIndex()) {
            val end = if (k + 1 < bounds.size) bounds[k + 1] else lines.size
            var s = start
            while (s < end) {
                finalBounds += s
                s += MAX_CHUNK_LINES
            }
        }
        finalBounds += lines.size
        val chunks = ArrayList<Chunk>(finalBounds.size)
        for (k in 0 until finalBounds.size - 1) {
            val a = finalBounds[k]
            val b = finalBounds[k + 1]
            if (b <= a) continue
            val text = lines.subList(a, b).joinToString("\n")
            if (text.isBlank()) continue
            // عنوان المقطع: أول سطر يحمل تعريفاً (class/fun/def) أو أول سطر غير فارغ.
            val header = lines.subList(a, b).firstOrNull { BOUNDARY.containsMatchIn(it) }
                ?.trim()?.take(120) ?: lines[a].trim().take(120)
            chunks += Chunk(
                path = file.path,
                startLine = a + 1,
                endLine = b,
                text = text,
                tokens = termFreq(text),
                header = header
            )
        }
        return chunks
    }

    /** تكرار الرموز داخل مقطع (بعد التطبيع والجذع) — أساس إشارة التشابه. */
    internal fun termFreq(text: String): Map<String, Int> {
        val m = HashMap<String, Int>()
        for (t in ArabicLexicon.tokens(text)) m[t] = (m[t] ?: 0) + 1
        return m
    }

    // ---------------------------------------------------------------- search

    /**
     * بحث هجين: رموز + مسار + رمز مفرد. يعيد أفضل [top] نتيجة بترتيب تنازلي.
     * لا يرمي استثناءات على مدخلات فارغة — يعيد قائمة فارغة.
     */
    fun search(chunks: List<Chunk>, query: String, top: Int = DEFAULT_TOP): List<Hit> {
        val qTokens = ArabicLexicon.tokens(query)
        val qPathWords = ArabicLexicon.tokens(query, stem = false).filter { it.length >= 3 }
        if (qTokens.isEmpty() && qPathWords.isEmpty()) return emptyList()

        // إشارة 3: رمز واحد واضح في السؤال (CamelCase أو snake_case) — وزن أعلى لأنه الأخصّ.
        val exactSymbol = SymbolRef.inQuery(query)
        val df = docFrequency(chunks)  // عدد المقاطع الحاوية لكل رمز: يُدخل IDF

        val scored = ArrayList<Hit>(chunks.size)
        for (c in chunks) {
            var lexical = 0.0
            for (t in qTokens) {
                val tf = c.tokens[t] ?: continue
                val idf = kotlin.math.ln(1.0 + chunks.size.toDouble() / (1.0 + (df[t] ?: 0)))
                lexical += (1.0 + kotlin.math.ln(tf.toDouble())) * idf
            }
            val norm = 1.0 + kotlin.math.ln(1.0 + c.tokens.size)
            // تغطية السؤال: المقطع الذي يحوي معظم رموز السؤال أهم من مقطع طويل يكرر رمزاً واحداً.
            // بلا هذا العامل تفوز الملفات الضخمة (التعليمات/الشيفرة المولّدة) دائماً.
            val coverage = if (qTokens.isEmpty()) 0.0 else
                qTokens.count { c.tokens.containsKey(it) }.toDouble() / qTokens.size
            val lexScore = (lexical / norm) * (0.4 + 0.6 * coverage)

            val pathScore = qPathWords.sumOf { w ->
                if (c.path.lowercase().contains(w)) 1.0 else 0.0
            }
            val symScore = if (exactSymbol != null && c.text.contains(exactSymbol)) 2.0 else 0.0
            val headerScore = if (exactSymbol != null && c.header.contains(exactSymbol)) 1.0 else 0.0

            val total = lexScore + pathScore + symScore + headerScore
            if (total > 0.0) scored += Hit(c, total)
        }
        scored.sortWith(compareByDescending<Hit> { it.score }.thenBy { it.chunk.path }.thenBy { it.chunk.startLine })
        return if (top >= scored.size) scored else scored.subList(0, top).toList()
    }

    private fun docFrequency(chunks: List<Chunk>): Map<String, Int> {
        val df = HashMap<String, Int>()
        for (c in chunks) for (t in c.tokens.keys) df[t] = (df[t] ?: 0) + 1
        return df
    }

    /**
     * دمج نتائج عدة إشارات بثابت RRF — للاستخدام لاحقاً عند إضافة بحث اسمي أو تضمينات،
     * بدل جمع أوزان غير معايرة. المدخلات: قوائم مرتّبة من المعرّف إلى الرتبة.
     */
    fun rrf(rankLists: List<List<String>>, k: Double = RRF_K): List<Pair<String, Double>> {
        val acc = LinkedHashMap<String, Double>()
        for (r in rankLists) for ((i, id) in r.withIndex()) acc[id] = (acc[id] ?: 0.0) + 1.0 / (k + i + 1)
        return acc.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    // ---------------------------------------------------------------- render

    /**
     * كتلة موجزة للمطالبة: كل نتيجة برأس `path:start-end` + حتى [maxLines] سطراً + بادئة أرقام أسطر
     * ليعرف النموذج أين يقتبس. تحترم ميزانية [maxChars] وتُنهي بـ«…» بدل قصّ منتصف سطر.
     */
    fun render(hits: List<Hit>, maxChars: Int = 3_000, maxLines: Int = 14): String {
        if (hits.isEmpty()) return ""
        val sb = StringBuilder()
        for ((i, h) in hits.withIndex()) {
            val block = StringBuilder()
            block.append("[${i + 1}] ${h.chunk.path}:${h.chunk.startLine}-${h.chunk.endLine}\n")
            val lines = h.chunk.text.lines()
            var used = 0
            for ((n, line) in lines.withIndex()) {
                if (n >= maxLines) { block.append("…\n"); break }
                val numbered = (h.chunk.startLine + n).toString().padStart(5) + "| " + line.take(160) + "\n"
                if (used + numbered.length > 1_400) { block.append("…\n"); break }
                block.append(numbered)
                used += numbered.length
            }
            if (sb.length + block.length > maxChars) {
                if (sb.isEmpty()) sb.append(block.take(maxChars))
                else sb.append("…\n")
                break
            }
            sb.append(block)
        }
        return sb.toString().trimEnd()
    }
}

/**
 * استخراج «رمز» من سؤال حر: CamelCase / snake_case / اسم دالة عربي مكتوب لاتينياً.
 * السبب: السؤال «أين يُستخدم hostOf؟» يحمل رمزاً واحداً عالي القيمة؛ مطابقته تفوز على أي تشابه عام.
 */
internal object SymbolRef {
    private val CAMEL = Regex("[A-Za-z_][A-Za-z0-9_]{2,}")
    private val BACKTICK = Regex("`([^`]{2,60})`")

    fun inQuery(query: String): String? {
        BACKTICK.find(query)?.groupValues?.get(1)?.trim()?.let { if (it.length >= 3) return it }
        // CamelCase مع حرف كبير في الوسط أو شرطة سفلية = رمز حقيقي، لا كلمة عامة.
        return CAMEL.findAll(query)
            .map { it.value }
            .filter { w -> w.any { it.isUpperCase() && w.indexOf(it) > 0 } || w.contains('_') || w.length >= 8 }
            .maxByOrNull { it.length }
    }
}
