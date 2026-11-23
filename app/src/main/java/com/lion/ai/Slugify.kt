package com.lion.ai

/**
 * تحويل النص إلى slug: حروف إنجليزية صغيرة، وأرقام وحروف عربية محفوظة،
 * وكل مسافة أو رمز يتحول إلى شرطة واحدة، بلا شرطةleading ولا trailing.
 *
 * لا يعتمد هذا الملف على Android إطلاقاً: Kotlin قياسي فقط (StringBuilder وChar)،
 * لذلك يعمل في اختبارات JVM العادية وفي أي بيئة أخرى.
 */
object Slugify {

    /**
     * أمثلة:
     * "Hello World" → "hello-world"
     * "  Lion   AI!! " → "lion-ai"
     * "متصفح الأسد 2" → "متصفح-الأسد-2"
     * "" → ""
     */
    fun toSlug(text: String): String {
        val builder = StringBuilder(text.length)
        var pendingSeparator = false
        for (char in text.lowercase()) {
            if (char.isLetterOrDigit()) {
                // الشرطة تفصل بين حرفين فقط: لا Leading dash ولا تكرار.
                if (pendingSeparator && builder.isNotEmpty()) builder.append('-')
                builder.append(char)
                pendingSeparator = false
            } else {
                pendingSeparator = true
            }
        }
        return builder.toString()
    }
}
