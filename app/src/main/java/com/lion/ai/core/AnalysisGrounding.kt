package com.lion.ai.core
/**
 * ارتكاز الأدلة: التحليل الذي يذكر «ملف:سطر» لملف لم يُقرأ قط في المهمة ولم يظهر في نتائج الأدوات ولا في كلام المستخدم
 * هو مرجع مُتخيَّل غالباً. تكشفه الشيفرة نفسها (لا المزود) ليُنبَّه مرة واحدة للتحقق أو التراجع.
 */
internal object AnalysisGrounding {
    private const val EXT = "kt|kts|java|js|mjs|cjs|ts|tsx|jsx|py|rb|go|rs|c|cc|cpp|h|hpp|cs|php|swift|xml|json|yml|yaml|" +
        "toml|gradle|md|sh|sql|html|css|properties|ini|cfg"
    private val CITATION = Regex(
        "([A-Za-z0-9_./\\\\-]+\\.(?:$EXT))\\s*:\\s*(\\d{1,5})(?:\\s*[-–]\\s*\\d{1,5})?(?![A-Za-z0-9_])",
        RegexOption.IGNORE_CASE
    )

    private fun baseName(path: String): String = path.trim().replace('\\', '/').substringAfterLast('/').lowercase()

    /** المراجع «مسار:سطر» الفريدة بترتيب ورودها. */
    fun citations(text: String): List<String> =
        CITATION.findAll(text).map { it.groupValues[1] + ":" + it.groupValues[2] }.distinct().toList()

    /**
     * مراجع لملف قُرئ لكن سطرها خارج ما قُرئ منه أو خارج الملف كله ([coverage]: اسم الملف ← (آخر سطر قُرئ، الإجمالي)).
     */
    fun lineIssues(reply: String, coverage: Map<String, Pair<Int, Int>>): List<String> {
        if (coverage.isEmpty()) return emptyList()
        return citations(reply).mapNotNull { cite ->
            val line = cite.substringAfterLast(':').toIntOrNull() ?: return@mapNotNull null
            val (shown, total) = coverage[baseName(cite.substringBeforeLast(':'))] ?: return@mapNotNull null
            when {
                total > 0 && line > total -> "$cite (الملف فيه $total سطراً فقط)"
                line > shown -> "$cite (المقروء حتى السطر $shown فقط)"
                else -> null
            }
        }
    }

    /**
     * مراجع لملفات لم تُقرأ ([read])، ولا ظهر اسمها مع رقم سطر في [corpus] (نتائج بحث، أخطاء، أو كلام المستخدم).
     */
    fun ungrounded(reply: String, read: Collection<String>, corpus: String): List<String> {
        val readNames = read.map { baseName(it) }.toSet()
        val lowerCorpus = corpus.lowercase()
        return citations(reply).filter { cite ->
            val name = baseName(cite.substringBeforeLast(':'))
            name !in readNames && !Regex(Regex.escape(name) + "\\s*:\\s*\\d").containsMatchIn(lowerCorpus)
        }
    }
}
