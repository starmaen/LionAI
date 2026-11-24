package com.lion.ai.tools

import java.io.File
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * محرك بحث الملفات (نقي، بلا Android) خلف أداة file_search.
 *
 * أسباب إعادة بنائه: كان بحثاً نصياً حرفياً فقط؛ يمشي في build/ و.git/node_modules فيستنزف سقف 5000 ملف قبل بلوغ المصدر،
 * ولا يفرّق بين «لا نتائج» و«توقف الفحص قبل اكتماله»، ولا يدعم regex أو بدائل أو تصفية بامتداد أو سياقاً حول السطر.
 */
object FileSearch {
    data class Options(
        val regex: Boolean = false,
        val wholeWord: Boolean = false,
        val caseSensitive: Boolean = false,
        val glob: String = "",
        val context: Int = 0,
        val filesOnly: Boolean = false,
        val maxResults: Int = 50
    )

    data class Hit(val path: String, val line: Int, val text: String, val isContext: Boolean = false, val separator: Boolean = false)

    data class Report(
        val hits: List<Hit>,
        val matches: Int,
        val files: Int,
        val scanned: Int,
        val limitHit: Boolean,
        val fileCapHit: Boolean
    )

    val SKIP_DIRS = setOf(".git", "build", ".gradle", ".idea", "node_modules", "out", ".and-code")
    const val MAX_FILES = 8000
    private const val MAX_FILE_BYTES = 512_000L

    fun globToRegex(glob: String): Regex? {
        val parts = glob.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val alternatives = parts.joinToString("|") { g ->
            val sb = StringBuilder()
            var i = 0
            while (i < g.length) {
                when (val c = g[i]) {
                    '*' -> if (i + 1 < g.length && g[i + 1] == '*') { sb.append(".*"); i++ } else sb.append("[^/]*")
                    '?' -> sb.append("[^/]")
                    else -> sb.append(Regex.escape(c.toString()))
                }
                i++
            }
            "(?:$sb)"
        }
        return Regex("^(?:$alternatives)$", RegexOption.IGNORE_CASE)
    }

    /** يبني النمط: regex صريح، أو بدائل «A|B» (كل جزء نص حرفي)، أو نص حرفي؛ مع كلمة كاملة وحساسية الحالة اختيارياً. */
    fun buildPattern(query: String, o: Options): Pattern {
        val core = when {
            o.regex -> query
            query.contains('|') && query.split('|').size > 1 && query.split('|').all { it.isNotBlank() } ->
                query.split('|').joinToString("|") { Pattern.quote(it.trim()) }
            else -> Pattern.quote(query)
        }
        val wrapped = if (o.wholeWord) "(?<![\\p{L}\\p{N}_])(?:$core)(?![\\p{L}\\p{N}_])" else core
        val flags = if (o.caseSensitive) 0 else Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        return try {
            Pattern.compile(wrapped, flags)
        } catch (e: PatternSyntaxException) {
            throw IllegalArgumentException("تعبير regex غير صالح: ${e.description}. صحّحه أو احذف regex=true لبحث نصي حرفي.")
        }
    }

    fun run(base: File, start: File, relative: (File) -> String, query: String, o: Options): Report {
        if (query.isBlank()) throw IllegalArgumentException("نص البحث مطلوب")
        val pattern = buildPattern(query, o)
        val globRegex = globToRegex(o.glob)
        var capHit = false
        val files: List<File> = if (start.isFile) listOf(start) else {
            val out = ArrayList<File>()
            start.walkTopDown()
                .onEnter { it == start || (it.name !in SKIP_DIRS && !it.name.startsWith(".lion-")) }
                .filter { it.isFile && it.length() <= MAX_FILE_BYTES }
                .forEach { f ->
                    if (out.size < MAX_FILES) {
                        out.add(f)
                    } else {
                        capHit = true
                    }
                }
            out.sortedBy { relative(it) }
        }
        val hits = ArrayList<Hit>()
        val matchedFiles = LinkedHashSet<String>()
        var matches = 0
        var scanned = 0
        var limitHit = false
        for (file in files) {
            if (matches >= o.maxResults) { limitHit = true; break }
            val rel = relative(file)
            if (globRegex != null) {
                val target = if (o.glob.contains('/')) rel else file.name
                if (!globRegex.matches(target)) continue
            }
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: continue
            if (bytes.take(2048).any { it.toInt() == 0 }) continue
            val text = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull() ?: continue
            scanned++
            if (pattern.matcher(rel).find()) {
                matchedFiles.add(rel)
                if (!o.filesOnly) { hits.add(Hit(rel, 0, rel)); matches++ }
                if (matches >= o.maxResults) { limitHit = true; break }
            }
            val lines = text.lines()
            val matchIdx = ArrayList<Int>()
            for (i in lines.indices) {
                if (pattern.matcher(lines[i]).find()) {
                    matchIdx.add(i)
                    if (o.filesOnly) break
                    if (matches + matchIdx.size >= o.maxResults) break
                }
            }
            if (matchIdx.isEmpty()) continue
            matchedFiles.add(rel)
            if (o.filesOnly) { matches++; continue }
            val ctx = o.context.coerceIn(0, 5)
            if (ctx == 0) {
                matchIdx.forEach { hits.add(Hit(rel, it + 1, lines[it].trim().take(240))) }
            } else {
                val show = sortedSetOf<Int>()
                matchIdx.forEach { m -> for (k in (m - ctx).coerceAtLeast(0)..(m + ctx).coerceAtMost(lines.lastIndex)) show.add(k) }
                val isMatch = matchIdx.toHashSet()
                var prev = -2
                for (k in show) {
                    if (prev >= 0 && k > prev + 1) hits.add(Hit(rel, 0, "…", separator = true))
                    hits.add(Hit(rel, k + 1, lines[k].trim().take(240), isContext = k !in isMatch))
                    prev = k
                }
            }
            matches += matchIdx.size
            if (matches >= o.maxResults) limitHit = true
        }
        return Report(hits, if (o.filesOnly) matchedFiles.size else matches, matchedFiles.size, scanned, limitHit, capHit)
    }

    /** نص النتيجة للنموذج: رأس بالأعداد، النتائج، ثم تنبيه صريح إن اقتُطع البحث أو لم تُوجد نتائج (مع بدائل مقترحة). */
    fun format(query: String, o: Options, r: Report): String {
        val sb = StringBuilder()
        if (r.matches == 0) {
            sb.append("لا نتائج لـ «").append(query.take(80)).append("» (فُحص ").append(r.scanned).append(" ملفاً).")
            sb.append("\nجرّب: نصاً أقصر أو مرادفاً، regex=true لتعبير نمطي (مثل \"(class|object)\\s+Name\"), ")
            sb.append("أو «A|B» لبدائل، أو وسّع path/glob.")
            if (r.fileCapHit) sb.append("\n⚠️ توقف الفحص عند حد ${MAX_FILES} ملف قبل اكتمال المسار؛ حدّد path أضيق ثم أعد البحث.")
            return sb.toString()
        }
        val files = r.files
        sb.append(if (o.filesOnly) "$files ملفاً يطابق «${query.take(80)}»" else "${r.matches} نتيجة في $files ملف لـ «${query.take(80)}»").append(" (فُحص ${r.scanned} ملفاً):\n")
        if (o.filesOnly) {
            r.hits.map { it.path }.distinct().forEach { sb.append("• ").append(it).append('\n') }
        } else {
            r.hits.forEach { h ->
                when {
                    h.separator -> sb.append("  …\n")
                    h.line == 0 -> sb.append("• ").append(h.path).append(" (اسم الملف)\n")
                    h.isContext -> sb.append("  ").append(h.path).append('-').append(h.line).append("- ").append(h.text).append('\n')
                    else -> sb.append("• ").append(h.path).append(':').append(h.line).append(": ").append(h.text).append('\n')
                }
            }
        }
        if (r.limitHit) sb.append("\n⚠️ بلغ البحث حد النتائج؛ قد توجد نتائج أخرى. ضيّق path أو glob (مثل *.kt) أو اجعل الاستعلام أدق (whole_word=true أو regex).")
        if (r.fileCapHit) sb.append("\n⚠️ توقف الفحص عند حد ${MAX_FILES} ملف؛ حدّد path أضيق.")
        sb.append("\nللقراءة: file_read path=<الملف> start_line=<سطر-15> end_line=<سطر+40>.")
        return sb.toString().trimEnd()
    }
}
