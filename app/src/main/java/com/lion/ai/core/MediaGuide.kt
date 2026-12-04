package com.lion.ai.core

/**
 * تعليمات عرض الوسائط للمزودين: بدونها لا يعرف المزود الصيغة التي يرسمها التطبيق صورةً أو فيديو،
 * فيكتب رابطاً مجرداً أو يعتذر عن «عدم القدرة على عرض الصور».
 */
object MediaGuide {
    const val TEXT =
        "\n\nعرض الوسائط للمستخدم: لعرض صورة اكتب ![وصف قصير](رابط مباشر https://...) في سطر مستقل؛ " +
            "ولفيديو اكتب [[VIDEO:رابط mp4 أو webm مباشر]]؛ ولملف أو وسيط محفوظ في مساحة العمل اكتب [[FILE:المسار]]. " +
            "استعمل روابط حقيقية وصلتك فقط من الأدوات أو المقتطفات (علامة 🖼 أو أداة web_images)، ولا تخترع رابطاً " +
            "ولا تكتب رابطاً مجرداً بدل الصيغة. إن لم تجد صورة للخبر فقل ذلك بوضوح. " +
            "الصور التي يرفقها المستخدم تصلك مباشرة أو كنص محلَّل؛ لا تقل إنك لا ترى الصور قبل أن تجرب image_read (والفيديو video_read)."

    private val MEDIA_WORDS = Regex("(صور|صوره|فيديو|مقطع|لقطه|image|photo|picture|video|screenshot)", RegexOption.IGNORE_CASE)

    /** هل يتعلق الطلب بوسائط؟ (لإلحاق الدليل بطلبات صفحات الويب فقط عند الحاجة). */
    fun mentionsMedia(prompt: String): Boolean = MEDIA_WORDS.containsMatchIn(prompt)

    private val BARE = Regex(
        "(?m)^[ \\t]*(https?://\\S+?\\.(?:png|jpe?g|gif|webp|mp4|webm)(?:\\?\\S*)?)[ \\t]*$",
        RegexOption.IGNORE_CASE
    )

    /** رابط صورة/فيديو مجرد في سطر وحده يُحوَّل إلى صيغة العرض، فيظهر مرئياً حتى لو نسي المزود الصيغة. */
    fun normalizeBareMedia(text: String): String = BARE.replace(text) { "![](" + it.groupValues[1] + ")" }
}
