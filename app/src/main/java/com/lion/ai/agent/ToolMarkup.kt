package com.lion.ai.agent
/**
 * بروتوكول الأدوات ([[TOOL]]، [[ASK]]، نتائج الأدوات…) تفصيل داخلي: لا يُعرض للمستخدم أبداً،
 * بل يظهر نشاط الأدوات الفعلي في «مسار التنفيذ» (قراءة ملف، كتابة، انتظار…).
 * يعالج أيضاً الصيغ المعطوبة التي ترسلها النماذج الضعيفة (إغلاق بـ [[TOOL]] بدل [[/TOOL]]، أو بلا إغلاق).
 */
object ToolMarkup {
    private val CLOSED = Regex("\\[\\[TOOL\\]\\].*?\\[\\[/?TOOL\\]\\]", RegexOption.DOT_MATCHES_ALL)
    private val TOOL_CALL_TAG = Regex("<tool_call>.*?</tool_call>", RegexOption.DOT_MATCHES_ALL)
    private val FENCED_EMPTY = Regex("```[a-zA-Z0-9_-]*\\s*```")
    private val DSML_BLOCK = Regex(
        "<[^<>a-zA-Z/]*DSML[^<>a-zA-Z]*(?:(?:function|tool)_)?calls\\b[^>]*>.*?</[^<>a-zA-Z/]*DSML[^<>a-zA-Z]*(?:(?:function|tool)_)?calls\\s*>",
        RegexOption.DOT_MATCHES_ALL
    )
    private val DSML_INVOKE_BLOCK = Regex(
        "<[^<>a-zA-Z/]*DSML[^<>a-zA-Z]*invoke\\b[^>]*>.*?</[^<>a-zA-Z/]*DSML[^<>a-zA-Z]*invoke\\s*>",
        RegexOption.DOT_MATCHES_ALL
    )
    private val DSML_STRAY = Regex("</?[^<>a-zA-Z/]*DSML[^<>]*>")
    private val STRAY = Regex("\\[\\[/?TOOL\\]\\]")

    /** أول JSON متوازن يبدأ عند أول `{` أو `[` بعد [from]، أو null. */
    fun balancedJson(text: String, from: Int): String? {
        var i = from
        while (i < text.length && text[i] != '{' && text[i] != '[') {
            if (!text[i].isWhitespace() && text[i] != '`') return null
            i++
        }
        if (i >= text.length) return null
        val open = text[i]
        val close = if (open == '{') '}' else ']'
        var depth = 0
        var inStr = false
        var esc = false
        var j = i
        while (j < text.length) {
            val c = text[j]
            if (inStr) {
                if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
            } else when (c) {
                '"' -> inStr = true
                open -> depth++
                close -> { depth--; if (depth == 0) return text.substring(i, j + 1) }
            }
            j++
        }
        return null
    }

    /** نص خالٍ من كل أثر لكتل الأدوات (مغلقة أو معطوبة أو غير مغلقة). */
    fun strip(text: String): String {
        if (!text.contains("[[") && !text.contains("DSML") && !text.contains("<tool_call>")) return text
        var out = text
            .replace(DSML_BLOCK, "")
            .replace(DSML_INVOKE_BLOCK, "")
            .replace(DSML_STRAY, "")
            .replace(TOOL_CALL_TAG, "")
            .replace(CLOSED, "")
        // كتلة بلا إغلاق: نزيل [[TOOL]] مع JSON المتوازن الذي يليها.
        var guard = 0
        while (guard++ < 20) {
            val idx = out.indexOf("[[TOOL]]")
            if (idx < 0) break
            val json = balancedJson(out, idx + "[[TOOL]]".length)
            val end = if (json != null) out.indexOf(json, idx) + json.length else out.length
            out = out.removeRange(idx, end.coerceAtLeast(idx + "[[TOOL]]".length))
        }
        return out.replace(STRAY, "").replace(FENCED_EMPTY, "").replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    // محاولة استدعاء فعلية = الوسم متبوعاً ببداية JSON له مفتاح (`{"name":` أو `{name:`).
    // ذكر الوسم في شرح («[[TOOL]]» وحده أو «[[TOOL]]{...}[[/TOOL]]») ليس محاولة ولا يستوجب تنبيه إصلاح.
    private val TOOL_ATTEMPT = Regex("\\[\\[TOOL\\]\\][\\s`]*(?:json)?\\s*[\\{\\[]\\s*(?:\\{\\s*)?[\"']?[A-Za-z_]+[\"']?\\s*:")
    private val TAG_ATTEMPT = Regex("<tool_call[^>]*>\\s*[\\{\\[]")

    /** هل الرد يحمل محاولة استدعاء أداة (سليمة أو معطوبة) لا مجرد ذكر لاسم الوسم؟ */
    fun looksLikeAttempt(text: String): Boolean =
        TOOL_ATTEMPT.containsMatchIn(text) || TAG_ATTEMPT.containsMatchIn(text) ||
            (text.contains("DSML") && text.contains("invoke"))

    /** هل في النص أثر لبروتوكول الأدوات؟ */
    fun hasMarkup(text: String): Boolean =
        text.contains("[[TOOL]]") || text.contains("[[/TOOL]]") || text.contains("DSML") || text.contains("<tool_call>")
}
