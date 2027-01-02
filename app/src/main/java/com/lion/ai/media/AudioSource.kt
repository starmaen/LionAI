package com.lion.ai.media

/** من أين يأتي الصوت المطلوب: رابط في الطلب أو اسم أغنية. منطق نقي. */
object AudioSource {
    private val URL_IN_TEXT = Regex("https?://[^\\s\"'<>«»]+")
    private val AFTER = Regex("(?:اغنية|أغنية|اغنيه|أغنيه|انشودة|أنشودة|موسيقى|موسيقا|صوت|song|music)\\s+(.{2,160})")
    private val TAIL = Regex(
        "\\s+(?:(?:و\\s*)?(?:ادمج|أدمج|دمج|اصنع|ركب|حط)\\S*|(?:مع|الى|إلى|على|فوق|ل)\\s*(?:ال)?(?:صورة|صوره|فيديو)|" +
            "(?:للصورة|للصوره|بالصورة|بالصوره)|من\\s+(?:ال)?(?:يوتيوب|ساوند\\s?كلاود|youtube|soundcloud)|" +
            "(?:لمدة|لمده|مدة|مده)\\s|\\d+\\s*(?:ثاني|ثواني)).*$"
    )
    private val GENERIC = Regex(
        "^(?:(?:من|في)\\s+)?(?:هذا\\s+|هذه\\s+)?(?:ال)?(?:فيديو|ملف|صورة|صوره|مقطع|مرفق|رابط|محادثة|صوت)?" +
            "(?:\\s*(?:هذا|هذه|المرفق|المرسل|الأخير|الاخير|السابق|الذي\\s.*))?$"
    )

    fun url(text: String): String? = URL_IN_TEXT.find(text)?.value?.trimEnd('.', '،', ',', ')')

    fun query(text: String): String? {
        val clean = URL_IN_TEXT.replace(text, " ").trim()
        val rest = AFTER.find(clean)?.groupValues?.get(1) ?: return null
        val name = TAIL.replace(" $rest", "").trim().trim('"', '«', '»', '“', '”', '.', '؟', '!', ':')
            .removePrefix("من ").trim()
        return name.takeIf { it.length >= 2 && !GENERIC.matches(it) }
    }
}
