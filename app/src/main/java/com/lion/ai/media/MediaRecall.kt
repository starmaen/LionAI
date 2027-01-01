package com.lion.ai.media

/** «اعرض الصورة»: يعيد التطبيق آخر وسيط سلّمه في المحادثة بنفسه، فلا يعتمد على ذاكرة المزود. */
object MediaRecall {
    private val ASK = Regex(
        "^(?:(?:طيب|لو سمحت|رجاء)\\s+)?(?:عرض|اعرض|أعرض|اعرضي|ارني|أرني|اظهر|أظهر|فرجيني|ورجيني|وين|أين|اين|show)" +
            "(?:\\s+(?:لي|me|the))*\\s+(?:(الصورة|الصوره|صورتي|image|picture)|(الفيديو|video))" +
            "(?:\\s+(?:الجديدة|الجديده|المولدة|المولّدة|الأخيرة|الاخيرة|لي|لو سمحت))*\\s*[.!؟?]*$",
        RegexOption.IGNORE_CASE
    )
    private val REF = Regex("!\\[[^\\]]*\\]\\(([^()\\s]+)\\)|\\[\\[(?:FILE|VIDEO):([^\\]|]+)")
    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif")

    /** [replies] ردود المساعد من الأقدم للأحدث. [exists] يتحقق أن المرجع ما زال قابلاً للعرض. */
    fun reply(request: String, replies: List<String>, exists: (String) -> Boolean): String? {
        val match = ASK.find(request.trim()) ?: return null
        val wantsVideo = match.groups[2] != null
        val ref = replies.asReversed().asSequence()
            .flatMap { text -> REF.findAll(text).map { (it.groups[1] ?: it.groups[2])!!.value.trim() }.toList().asReversed() }
            .firstOrNull { ref ->
                val ext = MediaPaths.extensionOf(ref)
                (if (wantsVideo) ext in MediaPaths.VIDEO_EXT else ext in IMAGE_EXT) && exists(ref)
            } ?: return null
        return if (wantsVideo) "[[VIDEO:$ref]]" else "![الصورة]($ref)"
    }
}
