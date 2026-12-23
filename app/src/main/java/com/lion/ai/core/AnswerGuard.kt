package com.lion.ai.core
import java.util.Calendar
import com.lion.ai.agent.TaskKind
import com.lion.ai.agent.TextNorm
import com.lion.ai.providers.LlmClient

/**
 * ضوابط جودة الردود: ترفض الجداول غير المطلوبة، والتكرار، والتواريخ المستقبلية،
 * والردود التي لا تشبه لغة السؤال. كما تنظّف Markdown قبل عرضه في الفقاعة.
 */
object AnswerGuard {
    private val TABLE_SEPARATOR = Regex(
        "^\\s*\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)+\\|?\\s*$",
        RegexOption.MULTILINE
    )
    private val PLACEHOLDER = Regex(
        "\\[(مختصر|اسم|سنة|سنه|ملخص|year)]|TBD|N/A",
        RegexOption.IGNORE_CASE
    )
    private val YEAR = Regex("\\b(1[0-9]{3}|20[0-9]{2})\\b")
    private val ELLIPSIS = Regex("\\.{3,}|…")
    private val TABLE_CELL_SEPARATOR = Regex(":?-{3,}:?")
    private val UNCERTAIN = Regex("لست متأكد|لا أعرف|لا اعرف|لا أملك|لا املك|لا أمتلك|لا امتلك")

    /** ادّعاء تنفيذ فعل مكتمل (رفع/تعديل/دمج/إنشاء PR) — لا يُقبل دون أداة استُدعيت فعلاً. */
    private val COMPLETED_ACTION = Regex(
        "(تم (الرفع|الدفع|رفع|دفع|التعديل|تعديل|الإصلاح|الاصلاح|إصلاح|اصلاح|الدمج|دمج|الإنشاء|الانشاء|إنشاء|انشاء|التحديث|تحديث|" +
            "إنشاء فرع|انشاء فرع|فتح طلب سحب)|" +
            "رفعت|دفعت|عدّلت|عدلت|أصلحت|اصلحت|أنشأت|انشأت|أنشئت|دمجت|حدّثت|حدثت|فتحت (طلب سحب|PR|pull request)|" +
            "نجح (البناء|الاختبار|الـ?ci)|البناء ناجح|الاختبارات ناجحة|" +
            "I (pushed|committed|opened|created|merged|updated|fixed|deployed)|" +
            "successfully (pushed|created|opened|merged|committed|built|deployed))",
        RegexOption.IGNORE_CASE
    )

    /** هل يدّعي الرد أنه نفّذ مهمة تطوير (رفع/تعديل/PR)؟ يُستخدم لكشف الادعاء بلا أدوات. */
    fun claimsCompletedAction(reply: String): Boolean = COMPLETED_ACTION.containsMatchIn(reply)
    private val FUTURE_CONTEXT = Regex("رؤية|خطة|مستقبل|متوقع|سيتم|سيكون|سيناريو|خطه|انتخابات|أولمبياد")

    fun isLowQuality(reply: String, kind: TaskKind, query: String = ""): Boolean {
        val t = reply.trim()
        if (t.isBlank()) return true
        if (LlmClient.isErrorReply(t)) return true
        if (t.contains('\uFFFD')) return true

        val allowsTable = query.contains("جدول") || query.contains("table", ignoreCase = true)
        if (!allowsTable && (kind == TaskKind.FACTUAL || kind == TaskKind.LONG_DOC)) {
            if (t.count { it == '|' } >= 4) return true
            if (TABLE_SEPARATOR.containsMatchIn(t)) return true
        }
        val strict = kind == TaskKind.FACTUAL || kind == TaskKind.LONG_DOC
        if (strict && PLACEHOLDER.containsMatchIn(t)) return true

        if (strict) {
            val lines = t.lines().map { it.trim() }.filter { it.length >= 8 }
            if (lines.size >= 3 && lines.groupingBy { it }.eachCount().values.any { it >= 3 }) return true
        }
        if (strict || kind == TaskKind.GENERAL || kind == TaskKind.DEV) {
            if (looksLikeGibberish(t)) return true
            if (hasLoop(t)) return true
        }

        if (UNCERTAIN.containsMatchIn(t)) return false

        if (strict) {
            if (!FUTURE_CONTEXT.containsMatchIn(t)) {
                val maxYear = Calendar.getInstance().get(Calendar.YEAR) + 2
                if (YEAR.findAll(t).any { it.value.toInt() > maxYear }) return true
            }
            if (query.any { it in '\u0600'..'\u06FF' } && t.none { it in '\u0600'..'\u06FF' }) return true
            if (ELLIPSIS.findAll(t).count() >= 2) return true
        }
        return false
    }

    /** نص مليء بالرموز أو بلا حروف كافية: غالباً هلوسة أو رد مبتور. */
    private fun looksLikeGibberish(t: String): Boolean {
        if (t.count { it == '|' } >= 4) return false
        val visible = t.filterNot { it.isWhitespace() }
        if (visible.length < 25) return false
        val letters = visible.count { it.isLetter() }
        if (letters * 2 < visible.length) return true
        val symbols = visible.count {
            !it.isLetterOrDigit() && it !in "،؛:!?.,()[]{}«»\"'%-/|•—…" &&
                it !in '\u064B'..'\u065F'
        }
        return symbols * 4 > visible.length
    }

    /**
     * LION-SEARCH-PROMISE: رد مجرد وعد بالبحث بلا جواب («سأبحث عن…»، «دعني أبحث…»، "I'll search…").
     * يظهر حين يعتقد المزود أن لديه أداة بحث، فينهي الرد بجملة وعد ولا يبحث ولا يجيب.
     */
    private val SEARCH_PROMISE = Regex(
        "^(?:حسنا|تمام|حاضر|بالتاكيد|بالطبع|تفضل|طيب|ok|okay|sure|alright)?[\\s،,.:!-]*" +
            "(?:سابحث|سوف ابحث|ساقوم بالبحث|ساقوم بذلك|ساتحقق|سوف اتحقق|ساذهب للبحث|" +
            "دعني ابحث|دعونا نبحث|لنبحث|جاري البحث|ابحث الان|ابدا البحث|سابدا البحث|سابدا بالبحث|" +
            "i'?ll (?:search|look|check|find|fetch)|i will (?:search|look|check|find|fetch)|" +
            "let me (?:search|look|check|find|fetch)|searching (?:the web|for)|looking (?:that |it )?up)"
    )

    fun looksLikeSearchPromise(reply: String): Boolean {
        val norm = TextNorm.forMatch(reply)
        if (norm.isEmpty() || norm.length > 200 || norm.contains("[1]") || norm.contains("```")) return false
        // جواب فيه تفاصيل بعد الوعد («سأبحث… : إليك الجدول») ليس وعداً مجرداً؛ نكتفي بالجملة القصيرة.
        if (norm.contains(":") || norm.contains("\n") || norm.split(' ').size > 10) return false
        return SEARCH_PROMISE.containsMatchIn(norm)
    }

    /** تُلحق بطلب إعادة السؤال حين يرد المزود بوعد بحث بدل الجواب. */
    const val SEARCH_NOW_NOTE =
        "[تعليمات إلزامية: لا تكتب «سأبحث» ولا تعد بالبحث؛ البحث أُجري فعلاً والمصادر أعلاه نتيجته. " +
            "أجب الآن مباشرة بالعربية من المقتطفات المحقونة، وإن لم تكفِ فاذكر عناوين ما وجدته وروابطه وقل بصراحة " +
            "إن التفاصيل المطلوبة غير متاحة، بدل الوعد بالبحث.]"

    /** تكرار نفس أربع كلمات ثلاث مرات = حلقة نماذج شائعة. */
    private fun hasLoop(t: String): Boolean {
        val words = TextNorm.forMatch(t).split(Regex("\\s+")).filter { it.length > 2 }
        if (words.size < 12) return false
        val counts = HashMap<String, Int>()
        val n = 4
        for (i in 0..words.size - n) {
            val key = words.subList(i, i + n).joinToString(" ")
            val count = (counts[key] ?: 0) + 1
            if (count >= 3) return true
            counts[key] = count
        }
        return false
    }

    /** يحوّل جداول Markdown إلى نقاط، ويزيل علامات التنسيق التي لا يعرضها التطبيق. */
    fun sanitizeForDisplay(input: String): String {
        val out = mutableListOf<String>()
        var inTable = false
        for (raw in input.lines()) {
            val line = raw.trim()
            // صف جدول حقيقي يبدأ بـ | فقط؛ سطر أمر يحوي أنابيب (grep ... | head) ليس جدولاً ولا يُحذف.
            if (line.startsWith("|") && line.count { it == '|' } >= 2) {
                val cells = line.trim('|').split('|').map { it.trim() }
                if (cells.all { TABLE_CELL_SEPARATOR.matches(it) }) continue
                if (!inTable) {
                    inTable = true
                    continue
                }
                val parts = cells.filter { it.isNotBlank() }
                if (parts.isNotEmpty()) out.add("• " + parts.joinToString(" — "))
                continue
            }
            inTable = false
            out.add(raw)
        }
        return out.joinToString("\n")
            .replace(Regex("\\*\\*(.*?)\\*\\*")) { it.groupValues[1] }
            .replace(Regex("__(.*?)__")) { it.groupValues[1] }
            .replace(Regex("`([^`]*)`")) { it.groupValues[1] }
            .replace(Regex("\\[([^]]+)]\\(([^)]+)\\)")) {
                it.groupValues[1] + " (" + it.groupValues[2] + ")"
            }
            .replace(Regex("^#{1,6}\\s*", RegexOption.MULTILINE), "")
            .replace(Regex("^>\\s?", RegexOption.MULTILINE), "")
            .replace(Regex("^\\s*[-*]\\s+", RegexOption.MULTILINE), "• ")
            .replace(Regex("^\\s*[-*_]{3,}\\s*$", RegexOption.MULTILINE), "")
            .replace(Regex("~~(.*?)~~"), "$1")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }
}
