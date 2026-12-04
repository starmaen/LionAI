package com.lion.ai.knowledge

import android.content.Context
import com.lion.ai.data.ContextHolder
import com.lion.ai.tools.FileTools
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * فهرس مشروع lion-1 الحيّ: يزحف مساحة عمل التطبيق، يبني [HybridIndex] ويحقن أفضل المقاطع في
 * تعليمات النموذج المحلي — فيقتبس من الكود بدل أن يخمّن.
 *
 * المشكلة (قياساً على حالة المستودع):
 *  `file_search` تُعيد أسطراً متفرقة، و`file_read` تُعيد صفحة حتى 60 ألف حرف. النموذج المحلي
 *  1.5B بسياق 4096 رمز يستهلك ميزانيته في أسطر لا تخصّ السؤال، ثم يجيب من الذاكرة — وهذا أصل
 *  الإجابات الواثقة الخاطئة عن التطبيق نفسه.
 *
 * التصميم:
 *  - زحف كسول بميزانية ملفات/بايتات (لا يوقف الواجهة): الملفات النصية فقط، وتجاهل build/.git/…،
 *    وإعادة بناء تزايدي عندما يتغيّر mtime أو الحجم.
 *  - `contextFor(question)`: يُستدعى من مسار المحرّك المحلي فقط، بميزانية أحرف صغيرة (افتراضياً
 *    2200 حرف ≈ 700 رمز) وعتبة صلة، ولا يرمي استثناءات أبداً (تعليمات لا تعمل أفضل من تعليمات
 *    تُفشل الطلب).
 *  - لا اتصال شبكي ولا قاعدة بيانات: كل شيء في الذاكرة، ويُبنى مرة واحدة لكل بصمة ملفات.
 *
 * غير مشمول بقصد: التضمينات (embeddings) — الإشارة المعجمية على مستودع بهذا الحجم تكفي،
 * والتضمين يحتاج نموذجاً إضافياً (~35MB) وزمناً؛ يُضاف لاحقاً كإشارة رابعة في [HybridIndex.rrf].
 */
internal object ProjectIndex {

    private const val MAX_FILES = 600
    private const val MAX_BYTES = 3_000_000L      // 3MB إجمالي نص: كافٍ لمشروع متوسط
    private const val MAX_FILE_BYTES = 250_000L
    private const val CONTEXT_CHARS = 2_200

    private val SKIP_DIRS = setOf(
        "build", ".gradle", ".git", "node_modules", ".idea", "dist", "out", "tmp", "cache",
        "__pycache__", ".arena", "models"          // models: ملفات GGUF ضخمة ليست نصاً مفيداً
    )
    private val TEXT_EXT = setOf(
        "kt", "kts", "java", "xml", "json", "md", "txt", "gradle", "properties", "yml", "yaml",
        "py", "js", "ts", "tsx", "jsx", "sh", "toml", "cfg", "ini", "sql", "html", "css"
    )

    /** نتيجة بناء واحدة؛ المقاطع للبحث، والبصمة لمعرفة إن كان الزحف التالي ضرورياً. */
    private data class Built(val chunks: List<HybridIndex.Chunk>, val stamp: Long, val files: Int)

    private val cache = ConcurrentHashMap<String, Built>()

    // ---------------------------------------------------------------- public

    /**
     * كتلة مقاطع مقتطفة للسؤال، أو "" إن لم يوجد شيء ذو صلة.
     * لا تُستدعى إلا للمسار المحلي: هي تفاصيل داخلية للمشروع.
     */
    fun contextFor(question: String, maxChars: Int = CONTEXT_CHARS): String {
        val context: Context = ContextHolder.peek() ?: return ""
        if (question.isBlank()) return ""
        return try {
            val built = ensure(context)
            if (built.chunks.isEmpty()) return ""
            val hits = HybridIndex.search(built.chunks, question, top = 5)
            if (hits.isEmpty()) return ""
            // عتبة صلة: أوضع نتيجة ضعيفة تُضلّل النموذج أكثر من غيابها.
            if (hits.first().score < 0.35) return ""
            val body = HybridIndex.render(hits, maxChars = maxChars)
            if (body.isBlank()) return ""
            "\n\nمقتطفات من مساحة العمل (اقتبس منها واذكر path:line، ولا تخترع ما ليس فيها):\n$body"
        } catch (_: Throwable) {
            ""
        }
    }

    /** عدد المقاطع المفهرسة الآن — للتشخيص في شاشة المطوّر. */
    fun size(): Int = runCatching {
        val ctx = ContextHolder.peek() ?: return 0
        ensure(ctx).chunks.size
    }.getOrDefault(0)

    /** يُسقط الفهرس (بعد نسخ مستودع أو تعديل كبير) فيُعاد بناؤه في الطلب التالي. */
    fun invalidate() = cache.clear()

    /** مسار الأداة `code_search`: بحث مباشر يعيد path:line ومقاطع، بلا حقن في التعليمات. */
    fun search(question: String, top: Int = 8, maxChars: Int = 4_000): String {
        val context: Context = ContextHolder.peek() ?: return "لا سياق تطبيق: تعذّر فهرسة مساحة العمل."
        return try {
            val built = ensure(context)
            if (built.chunks.isEmpty()) {
                return "لا ملفات نصية مفهرسة (${built.files} ملفاً مفحوصاً). تحقّق من وجود ملفات في مساحة العمل."
            }
            val hits = HybridIndex.search(built.chunks, question, top = top)
            if (hits.isEmpty()) return "لم أجد مقاطع مطابقة لـ«$question» في ${built.chunks.size} مقطعاً من ${built.files} ملفاً."
            "نتائج ${hits.size} من ${built.files} ملفاً (${built.chunks.size} مقطعاً):\n" +
                HybridIndex.render(hits, maxChars = maxChars)
        } catch (e: Throwable) {
            "تعذّر البحث: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    // ---------------------------------------------------------------- crawl

    private fun ensure(context: Context): Built {
        val root = runCatching { FileTools.root(context) }.getOrElse { return Built(emptyList(), 0, 0) }
        val files = collect(root)
        val stamp = files.sumOf { it.length() } xor (files.size.toLong() shl 32)
        val key = root.path
        cache[key]?.let { if (it.stamp == stamp) return it }
        val indexed = ArrayList<HybridIndex.IndexedFile>(files.size)
        var budget = MAX_BYTES
        for (f in files) {
            if (budget <= 0) break
            val text = runCatching { f.readText() }.getOrNull() ?: continue
            budget -= text.length
            indexed += HybridIndex.IndexedFile(relative(root, f), text)
        }
        val built = Built(HybridIndex.build(indexed), stamp, files.size)
        cache[key] = built
        return built
    }

    /** ملفات نصية تحت الجذر، بحد أقصى [MAX_FILES]، بترتيب حتمي (المسار) ليكون التقييم قابلاً للتكرار. */
    private fun collect(root: File): List<File> {
        val out = ArrayList<File>()
        val stack = ArrayDeque<File>()
        stack.addLast(root)
        while (stack.isNotEmpty() && out.size < MAX_FILES) {
            val dir = stack.removeLast()
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (f in children.sortedBy { it.name }) {
                if (f.isDirectory) {
                    if (f.name in SKIP_DIRS || f.name.startsWith(".")) continue
                    stack.addLast(f)
                } else if (isText(f)) {
                    out += f
                    if (out.size >= MAX_FILES) break
                }
            }
        }
        return out.sortedBy { it.path }
    }

    private fun isText(f: File): Boolean {
        val ext = f.extension.lowercase()
        if (ext !in TEXT_EXT) return false
        val len = runCatching { f.length() }.getOrDefault(0L)
        return len in 1..MAX_FILE_BYTES
    }

    private fun relative(root: File, f: File): String =
        runCatching { f.absolutePath.removePrefix(root.absolutePath).trimStart(File.separatorChar) }
            .getOrDefault(f.name)
}
