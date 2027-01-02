package com.lion.ai.media

import com.lion.ai.agent.TextNorm

/** أوامر ميديا صريحة ينفّذها التطبيق بنفسه (بلا ffmpeg وبلا انتظار المزود). منطق نقي. */
object MediaAct {
    enum class Kind { EXTRACT_AUDIO, MAKE_VIDEO, TEXT_IMAGE }

    private val NOT_A_REQUEST = Regex("(?<![\\p{L}])(?:كيف|كود|برمج|برنامج|ابحث|how|code)(?![\\p{L}])")
    private val EXTRACT = Regex("(?:استخرج|استخراج|افصل|فصل|خذ|اخرج|extract).{0,20}(?:صوت|الصوت|اغنيه|الاغنيه|audio|mp3)")
    private val FETCH = Regex("(?:نزل|حمل|تنزيل|تحميل|download).{0,20}(?:صوت|الصوت|اغنيه|الاغنيه|موسيقي|audio|mp3|song)")
    private val COMBINE = Regex("(?:دمج|ركب|اصنع|انشاء|انشئ|اعمل)")
    private val CONTINUE = Regex("^(?:(?:تابع|نفذ|اكمل|استمر|كمل)(?:\\s*و?\\s*)?)+(?:التنفيذ|المهمه|الان)?\\s*[.!]*$")
    private val MERGE = Regex("(?:ادمج|دمج|اضف|ركب|تركيب|حط|merge|add).{0,40}(?:صوت|الصوت|اغنيه|الاغنيه|موسيقي|audio|music)")
    private val MAKE = Regex("(?:انشاء|انشئ|انشي|اصنع|صناعه|اعمل|حول|تحويل|سوي|ولد|make|create).{0,30}(?:فيديو|video)")
    private val PICTURE = Regex("(?:صوره|الصوره|صور|الصور|غلاف|image|photo|picture)")
    private val QUOTED = Regex("[\"“«]([^\"”»]{1,300})[\"”»]")
    private val AFTER = Regex("(?:مكتوب عليها|مكتوب فيها|عليها كتابة|عليها كتابه|عليها عبارة|عليها عباره|اكتب عليها|أكتب عليها|اكتب عليه|بعبارة|بعباره)\\s*[:：]?\\s*(.{1,300})")
    private val SECONDS = Regex("(\\d{1,3})\\s*(?:ثانيه|ثواني|ث(?![\\p{L}])|sec)")

    fun kind(text: String): Kind? {
        val t = TextNorm.forMatch(text)
        if (NOT_A_REQUEST.containsMatchIn(t)) return null
        // رابط بلا أمر استخراج/دمج يبقى للمزود.
        // مهمة مركبة «استخرج الأغنية وادمجها بفيديو»: الناتج النهائي فيديو لا صوت.
        if (t.contains("فيديو") && COMBINE.containsMatchIn(t) &&
            (EXTRACT.containsMatchIn(t) || FETCH.containsMatchIn(t) || MERGE.containsMatchIn(t) || t.contains("اغني"))
        ) return Kind.MAKE_VIDEO
        return when {
            FETCH.containsMatchIn(t) -> Kind.EXTRACT_AUDIO
            EXTRACT.containsMatchIn(t) -> Kind.EXTRACT_AUDIO
            MERGE.containsMatchIn(t) && PICTURE.containsMatchIn(t) -> Kind.MAKE_VIDEO
            // «فيديو» من صورة أو منها؛ فيديو مشهدي من وصف نصي يبقى للمزود/صفحة التوليد.
            MAKE.containsMatchIn(t) && (PICTURE.containsMatchIn(t) || t.contains("منها") || SECONDS.containsMatchIn(t)) ->
                Kind.MAKE_VIDEO
            overlayText(text) != null -> Kind.TEXT_IMAGE
            else -> null
        }
    }

    /** «تابع ونفذ» يعيد تنفيذ آخر أمر ميديا كتبه المستخدم بدل ترك المزود يعِد من جديد. */
    fun resume(text: String, earlierRequests: List<String>): String =
        if (!CONTINUE.matches(TextNorm.forMatch(text).trim())) text
        else earlierRequests.lastOrNull { kind(it) != null } ?: text

    /** النص المطلوب كتابته على صورة، أو null. */
    fun overlayText(text: String): String? {
        val t = TextNorm.forMatch(text)
        val wantsWriting = PICTURE.containsMatchIn(t) || t.contains("عليها")
        if (!wantsWriting) return null
        val quoted = QUOTED.find(text)?.groupValues?.get(1)
        if (quoted != null && Regex("(?:اكتب|كتابه|مكتوب|عباره|نص)").containsMatchIn(t)) return quoted.trim()
        return AFTER.find(text)?.groupValues?.get(1)?.trim()?.trim('"', '«', '»', '“', '”')?.takeIf { it.isNotBlank() }
    }

    fun seconds(text: String): Int =
        SECONDS.find(TextNorm.forMatch(text))?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 300) ?: 0

    private val REF = Regex("!\\[[^\\]]*\\]\\(([^()\\s]+)\\)|\\[\\[(?:FILE|VIDEO|AUDIO):([^\\]|]+)")

    /** أحدث مرجع وسيط في المحادثة بأحد الامتدادات. [messages] من الأقدم للأحدث. */
    fun latest(messages: List<String>, extensions: Set<String>): String? =
        messages.asReversed().firstNotNullOfOrNull { text ->
            REF.findAll(text).map { (it.groups[1] ?: it.groups[2])!!.value.trim() }.toList()
                .lastOrNull { MediaPaths.extensionOf(it) in extensions }
        }

    val IMAGES = setOf("jpg", "jpeg", "png", "webp")
}
