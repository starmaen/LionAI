package com.lion.ai.media

/**
 * جدول قدرات الوسائط: كل عملية ممكنة، والأداة التي تنفّذها فعلاً على هذا الجهاز.
 *
 * لماذا: المزود الضعيف لا يعرف ما يستطيع طلبه، فيعتذر. هذا الجدول يُحقن في تعليماته ويُعرض
 * عبر media_capabilities، وكل سطر فيه مضمون لأنه يُبنى من سجل الأدوات الفعلي (known).
 */
object MediaKit {

    enum class Asset(val id: String, val label: String) {
        IMAGE("image", "صور"),
        VIDEO("video", "فيديو"),
        AUDIO("audio", "صوت"),
        YOUTUBE("youtube", "يوتيوب"),
        ANY("any", "أي وسيط")
    }

    enum class Op(val id: String, val label: String, val asset: Asset, val tools: List<String>) {
        PRESENT("present", "عرض في شاشة التلفزيون", Asset.ANY, listOf("media_present")),
        SEARCH("search_youtube", "البحث عن رابط يوتيوب", Asset.YOUTUBE, listOf("media_search")),
        FETCH_YOUTUBE("fetch_youtube", "معلومات يوتيوب بلا تنزيل", Asset.YOUTUBE, listOf("media_fetch")),
        DOWNLOAD_VIDEO("download_video", "تنزيل فيديو (يوتيوب أو رابط)", Asset.VIDEO, listOf("media_fetch", "media_download")),
        DOWNLOAD_AUDIO("download_audio", "تنزيل أغنية/صوت", Asset.AUDIO, listOf("media_fetch", "media_download")),
        EXTRACT_AUDIO("extract_audio", "استخراج الصوت من فيديو محفوظ", Asset.AUDIO, listOf("media_extract_audio")),
        CONVERT_VIDEO("convert_video", "تحويل/ضغط/تصغير فيديو", Asset.VIDEO, listOf("media_convert")),
        CONVERT_AUDIO("convert_audio", "تحويل صيغة صوت", Asset.AUDIO, listOf("media_convert")),
        TRIM("trim", "قص مقطع من فيديو", Asset.VIDEO, listOf("media_convert")),
        INFO("info", "معلومات وفحص أي وسيط", Asset.ANY, listOf("media_info", "media_probe")),
        LIBRARY("library", "استعراض المكتبة", Asset.ANY, listOf("media_library")),
        CAPABILITIES("capabilities", "ما يمكن فعله الآن", Asset.ANY, listOf("media_capabilities")),
        GENERATE_IMAGE("generate_image", "توليد صورة", Asset.IMAGE, listOf("image_generate")),
        EDIT_IMAGE("edit_image", "تعديل صورة", Asset.IMAGE, listOf("image_edit")),
        EDIT_VIDEO("edit_video", "مونتاج وتعديل فيديو (دمج، موسيقى، نص، سرعة، علامة مائية، GIF، إطار)", Asset.VIDEO, listOf("video_edit")),
        VIDEO_FX("video_fx", "مؤثرات سينمائية: ألوان وLUT وكروما وانتقالات وترجمة وتثبيت وخفض الموسيقى", Asset.VIDEO, listOf("video_fx")),
        EDIT_AUDIO("edit_audio", "تعديل الصوت (قص، دمج، مزج، مستوى، تلاشي، تسريع، عكس، تنقية)", Asset.AUDIO, listOf("audio_edit")),
        TEXT_ART("text_art", "كتابة نص عربي بخط مرفق للمخطوطات والشعارات والبوستات", Asset.IMAGE, listOf("arabic_text")),
        MEDIA_SOURCES("media_sources", "إضافة مصادر وسائط مجانية إلى قاعدة المواقع", Asset.ANY, listOf("media_sites")),
        READ_IMAGE("read_image", "قراءة/وصف صورة", Asset.IMAGE, listOf("image_read")),
        READ_VIDEO("read_video", "قراءة/تحليل فيديو", Asset.VIDEO, listOf("video_read")),
        ROUTE("do", "الموجّه الموحّد: نفّذ أي عملية بالاسم", Asset.ANY, listOf("media_do"));

        val assetLabel: String get() = asset.label
    }

    fun opsFor(asset: Asset): List<Op> = Op.values().filter { it.asset == asset }

    fun op(id: String): Op? = Op.values().firstOrNull { it.id == id.trim().lowercase() }

    fun availableTools(op: Op, known: Set<String>): List<String> = op.tools.filter { it in known }

    fun toolFor(op: Op, known: Set<String>): String? = availableTools(op, known).firstOrNull()

    fun isMediaTool(name: String): Boolean = Op.values().any { name in it.tools }

    fun allToolNames(): Set<String> = Op.values().flatMap { it.tools }.toSet()

    /**
     * جدول قصير لتعليمات المزودين. لا يذكر إلا الأدوات المسجّلة فعلاً على هذا البناء.
     */
    fun promptTable(known: Set<String>): String {
        val lines = Op.values().mapNotNull { op ->
            val tool = toolFor(op, known) ?: return@mapNotNull null
            "· ${op.id}: ${op.label} → $tool"
        }
        if (lines.isEmpty()) return ""
        return "\n🎬 عمليات الوسائط المتاحة (media_do يقبل أي معرّف منها حقل op):\n" + lines.joinToString("\n")
    }

    fun describe(op: Op, known: Set<String>): String {
        val tools = availableTools(op, known)
        return if (tools.isEmpty()) {
            "«${op.label}» غير متاح على هذا البناء (لا أداة منفّذة)."
        } else {
            "«${op.label}» (${op.id}) عبر ${tools.joinToString(" أو ")}"
        }
    }

    /** تلميح بديل عند فشل أداة: نفس العملية بأداة أخرى مسجّلة. */
    fun fallbackHint(failedTool: String, known: Set<String>): String {
        // نختار العملية التي فيها أكبر عدد بدائل حقيقية، لأن بعض العمليات مسندة لأداة واحدة.
        val best = Op.values()
            .filter { failedTool in it.tools }
            .map { op -> op to availableTools(op, known).filterNot { it == failedTool } }
            .maxByOrNull { it.second.size }
            ?: return ""
        val others = best.second
        return if (others.isEmpty()) "" else "بديل متاح لنفس العملية: ${others.joinToString(" / ")}"
    }
}
