package com.lion.ai.core

/**
 * تعليمات عرض الوسائط للمزودين: بدونها لا يعرف المزود الصيغة التي يرسمها التطبيق صورةً أو فيديو،
 * فيكتب رابطاً مجرداً أو يعتذر عن «عدم القدرة على عرض الصور».
 */
object MediaGuide {
    const val TEXT =
        "\n\nعرض الوسائط للمستخدم: لعرض صورة اكتب ![وصف قصير](رابط مباشر https://...) في سطر مستقل؛ " +
            "ولفيديو اكتب [[VIDEO:رابط mp4 أو webm مباشر]]؛ ولصوت/أغنية اكتب [[AUDIO:رابط mp3]] أو ![](الرابط)؛ " +
            "ولملف أو وسيط محفوظ في مساحة العمل اكتب [[FILE:المسار]]. " +
            "استعمل روابط حقيقية وصلتك فقط من الأدوات أو المقتطفات (علامة 🖼 أو أداة web_images)، ولا تخترع رابطاً " +
            "ولا تكتب رابطاً مجرداً بدل الصيغة. إن لم تجد صورة للخبر فقل ذلك بوضوح. " +
            "الصور التي يرفقها المستخدم تصلك مباشرة أو كنص محلَّل؛ لا تقل إنك لا ترى الصور قبل أن تجرب image_read (والفيديو video_read). " +
            com.lion.ai.media.MediaLinks.PROMPT_RULE

    /** قاعدة الوكيل: الصور والفيديو بلا خطة ولا فحص مساحة عمل ولا file_read. */
    const val AGENT_RULE =
        "\n- الوسائط: لطلب قراءة أو وصف أو تحليل صورة/فيديو استدعِ image_read (أو video_read) مباشرة بالمسار ثم أجب في الرد نفسه؛ " +
            "لا تضع خطة ولا تفحص مساحة العمل ولا تستعمل file_read على الصور والفيديو. للتعديل: image_edit وvideo_edit وaudio_edit، وللألوان والانتقالات والكروما والترجمة video_fx، وللتوليد image_generate، وللتوليد والتعديل بالذكاء الاصطناعي ودمج الصور ونقل الأسلوب: image_ai، " +
            "ولجلب صورة خبر: web_images. " +
            "لأغنية/فيلم/مقطع: media_search ثم media_present (أو اكتب [[MEDIA:الرابط]]) لفتح شاشة التلفزيون؛ " +
            "ولتنزيل أغنية من يوتيوب: media_fetch what=audio، ولتحويل/ضغط/قص فيديو: media_convert، ولاستخراج الصوت منه: media_extract_audio، " +
            "وكل تنزيل يُنسخ تلقائياً إلى ذاكرة الهاتف (Download/LionAI)، ولنقل ملف موجود في المكتبة إليها: media_do بـ op=save_to_device وpath، " +
            "وللترجمة والدبلجة: media_translate، وللتلخيص والفصول: media_summarize، وللمقاطع القصيرة: media_shorts، ولتنزيل دفعة/قائمة تشغيل: media_batch، " +
            "ولكتابة نص عربي بخط مرفق للمخطوطات والشعارات والبوستات: arabic_text (list=true يعرض الخطوط)، " +
            "ولإضافة مصادر وسائط مجانية إلى قاعدة المواقع: media_sites action=add، وأي عملية أخرى: media_do. لا تعتذر عن تشغيل وسيط."

    private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif")
    private val VIDEO_EXT = setOf("mp4", "m4v", "mov", "webm", "mkv", "3gp")

    /** "image" أو "video" أو null حسب امتداد المسار. */
    fun kindOf(path: String): String? {
        val ext = path.substringBefore('?').substringAfterLast('.', "").lowercase()
        return when (ext) {
            in IMAGE_EXT -> "image"
            in VIDEO_EXT -> "video"
            else -> null
        }
    }

    private val ACTION = Regex(
        "(?<![\\p{L}])(?:و|ف)?(?:عدّل|عدل|قص|قصّ|اقتص|دوّر|دور(?=ها|ه)|صغّر|صغر|كبّر|كبر|حوّل|حول(?=ها|ه)|ضع|أضف|اضف|احفظ|ارفع|ادفع|ابنِ|نفّذ|نفذ|" +
            "أصلح|اصلح|ثبّت|ثبت|لوّن|أزل|ازل|احذف|امسح|اجعل|crop|resize|rotate|edit|convert|add|fix|build|push|save|trim|cut|remove|compress|flip|grayscale)" +
            "(?:ها|هم|ه|ني)?(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /** هل يطلب المستخدم عملاً (تعديل/تنفيذ) لا مجرد قراءة أو وصف أو شرح للوسائط المرفقة؟ */
    fun wantsAction(prompt: String): Boolean = ACTION.containsMatchIn(prompt)

    private val MEDIA_WORDS = Regex(
        "(صور|صوره|فيديو|مقطع|لقطه|اغنيه|أغنية|اغنية|انشوده|موسيقى|صوت|فيلم|مسلسل|حلقه|مسرحيه|" +
            "image|photo|picture|video|screenshot|song|music|audio|film|movie|clip|youtube|mp3|mp4)",
        RegexOption.IGNORE_CASE
    )

    /** هل يتعلق الطلب بوسائط؟ (لإلحاق الدليل بطلبات صفحات الويب فقط عند الحاجة). */
    fun mentionsMedia(prompt: String): Boolean = MEDIA_WORDS.containsMatchIn(prompt)

    private val BARE = Regex(
        "(?m)^[ \\t]*(https?://\\S+?\\.(?:png|jpe?g|gif|webp|avif|heic|heif|mp4|webm|m4v|mov|mkv|m3u8|mpd|ts)(?:\\?\\S*)?)[ \\t]*$",
        RegexOption.IGNORE_CASE
    )

    /** روابط صوت مجردة (أغنية يعيد المزود رابطها بلا صيغة عرض): تتحول إلى علامة التلفزيون [[MEDIA:]]. */
    private val BARE_AUDIO = Regex(
        "(?m)^[ \\t]*(https?://\\S+?\\.(?:mp3|m4a|aac|ogg|oga|opus|wav|flac|weba|amr|aiff?)(?:\\?\\S*)?)[ \\t]*$",
        RegexOption.IGNORE_CASE
    )

    /**
     * رابط وسائط مجرد في سطر وحده يُحوَّل إلى صيغة العرض، فيظهر مرئياً حتى لو نسي المزود الصيغة.
     * الصوت أولاً إلى [[MEDIA:]] (يفتح مشغّلاً حقيقياً بتحكم كامل)، ثم الصور/الفيديو إلى ![]().
     */
    fun normalizeBareMedia(text: String): String {
        val linkified = MediaLinkify.apply(text)
        val withAudio = BARE_AUDIO.replace(linkified) { com.lion.ai.media.MediaLinks.marker(it.groupValues[1]) }
        return BARE.replace(withAudio) { "![](" + it.groupValues[1] + ")" }
    }
}
