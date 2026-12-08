package com.lion.ai.media

import android.content.SharedPreferences
import com.lion.ai.web.SiteRegistry

/**
 * نتائج وسائط جاهزة للتشغيل تُجلب تلقائياً مع كل طلب فيلم/أغنية/بث، وتُحقن في طلب المزود
 * — لمزودات API ومزودات صفحات الويب والنماذج الضعيفة على حد سواء.
 *
 * سبب الملف («فشل بكل شيء… والبحث أصلًا معطّل»): نتائج الوسائط القابلة للتشغيل كانت تعتمد
 * كليًا على استدعاء المزود لأداة media_search بنفسه. المزود الضعيف أو صفحة الويب لا يستدعيها،
 * فيعتذر عن «عدم القدرة على التشغيل» رغم أن الفيلم موجود على مواقع المستخدم وعلى يوتيوب.
 * الآن يبحث التطبيق بنفسه (مواقع المستخدم أولًا ثم يوتيوب) ويُسلّم المزود نتائج بعلامة
 * [[MEDIA:رابط]] جاهزة للعرض، فتُفتح شاشة التلفزيون وتُشغَّل مباشرة.
 *
 * مستقل عن إعداد «البحث الموثّق» تمامًا (كروابط يوتيوب/أنغامي)، ويحكمه إعداده الخاص
 * «media_auto_search» (مفعّل افتراضيًا). البحث هنا محدود ومهلّل، فلا يبطئ الدردشة العادية.
 */
object MediaAutoBlock {

    const val PREF_ENABLED = "media_auto_search"

    /**
     * أفعال طلب تشغيل/مشاهدة/استماع/تنزيل — الطلب التعبيري ما بعدها لا يحتاج نتائج جاهزة.
     * الصيغ مكتوبة كما يُنظّمها TextNorm.forMatch (أ/إ→ا، ة→ه، ى→ي، بلا تشكيل):
     * «ابغى» تطبيعها «ابغي»، و«شغّل» تطبيعها «شغل» — لذا تتكرر الصيغتان قبل التطبيع وبعده.
     */
    private val PLAY_VERB = Regex(
        "(?<![\\p{L}])(?:و|ف)?(?:شغّل|شغل|شغّلي|شغلي|ابغى|أبغى|ابغي|دور|دوّر|دورلي|اجيب|أجيب|" +
            "اريد|أريد|عايز|عيز|بدي|ابحث لي|أبحث لي|" +
            "شاهد|أشاهد|اشاهد|استمع|اسمع|نزّل|نزل|حمّل|حمل|اعرض|أعرض|أرني|ارني|ورني|بيتا|" +
            "اديني|أديني|هاطيني|هاطين|جيب لي|أجيب لي|جيبلي|طلبت|طلب|أعطني|اعطني|هات|هاتلي|ممكن|احضر|أحضر|" +
            "ابحث عن|ابحث|" +
            "play|watch|listen|show|open)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /** كلمات الوسائط القابلة للتشغيل (فيلم/أغنية/بث…) — أضيق من MediaGuide.mentionsMedia: الصور ليست هنا. */
    private val PLAYABLE_WORD = Regex(
        "(?<![\\p{L}])(?:فيلم|افلام|أفلام|مسلسل|مسلسلات|حلقه|حلقة|اغنيه|أغنية|اغنية|اغاني|أغاني|انشوده|أنشودة|" +
            "موسيقى|موسيقي|كليب|مقطع|فيديو|تريلر|بث مباشر|بث|مباراه|مباراة|مباريات|قناه|قناة|قنوات|" +
            "احداث|أحداث|حدث|الاحداث|" +
            "movie|film|series|episode|song|music|video|clip|trailer|live|match|channel)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

        /**
     * بدايات السؤال المعرفي (من هو/ما هو/متى/لماذا…) — تمنع بناء كتلة الوسائط لسؤال عن فيلم
     * لا لطلب تشغيله. الصيغ بعد TextNorm.forMatch (أ/إ→ا، ة→ه، ى→ي).
     */
    private val QUESTION_START = Regex(
        "(?<![\\p{L}])(?:من هو|من هي|ما هو|ما هي|ماذا|لماذا|ليش|كيف|متي|متى|اين|أين|هل|كم|" +
            "who|what|why|how|when|where|is|are|does|did)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /** هل هذا الطلب يريد تشغيل وسائط فعلًا (فعل طلب + كلمة وسائط)؟ دالة نقية قابلة للاختبار. */
    fun shouldBuild(text: String): Boolean {
        val t = text.trim()
        if (t.length < 6 || t.length > 400 || t.contains("http") || t.contains("```")) return false
        val norm = com.lion.ai.agent.TextNorm.forMatch(t)
        if (PLAYABLE_WORD.containsMatchIn(norm) && PLAY_VERB.containsMatchIn(norm)) return true
        // LION-MEDIA-SHORT: طلب مختصر بلا فعل صريح («اغنية ام كلثوم»، «فيلم العائدون») كان لا يُبنى
        // فيعتذر المزود عن التشغيل. نبنيه ما دام ليس سؤالاً معرفياً.
        if (QUESTION_START.containsMatchIn(norm)) return false
        return PLAYABLE_WORD.containsMatchIn(norm) && t.length <= 60 &&
            !t.contains('?') && !t.contains('؟')
    }

    fun enabled(prefs: SharedPreferences): Boolean = prefs.getBoolean(PREF_ENABLED, true)

    /**
     * يجلب النتائج ويرسم الكتلة: مواقع المستخدم المفعّلة أولًا (حسب تصنيفها مع بقاء البقية
     * احتياطًا)، ثم يوتيوب عبر MediaBrowser. شبكة داخل الدالة؛ المستدعي يناديها من Dispatchers.IO.
     */
    suspend fun build(prefs: SharedPreferences, prompt: String, ytLimit: Int = 6): String {
        val query = com.lion.ai.web.WebGrounding.buildQuery(prompt)
        if (query.isBlank()) return ""

        val siteLines = StringBuilder()
        runCatching {
            SiteRegistry.sources(prefs, query, SiteRegistry.guessCategory(query), limitPerSite = 2, maxSites = 4)
        }.getOrDefault(emptyList()).take(6).forEach { s ->
            val label = s.title.ifBlank { s.url.substringAfterLast('/') }
            siteLines.append("• ").append(label.take(90)).append('\n')
                .append("  ").append(s.url).append('\n')
                .append("  ").append(MediaLinks.marker(s.url)).append('\n')
        }

        val ytLines = StringBuilder()
        runCatching { MediaBrowser.search(query, ytLimit) }.getOrDefault(emptyList()).take(ytLimit)
            .forEachIndexed { index, hit ->
                ytLines.append(index + 1).append(". ").append(hit.title.take(100))
                if (hit.channel.isNotBlank()) ytLines.append(" — ").append(hit.channel)
                ytLines.append('\n').append("   ").append(MediaLinks.marker(hit.url)).append('\n')
            }

        if (siteLines.isBlank() && ytLines.isBlank()) return ""
        return render(query, siteLines.toString(), ytLines.toString())
    }

    /** رسم الكتلة — دالة نقية قابلة للاختبار. */
    internal fun render(query: String, siteLines: String, ytLines: String): String = buildString {
        appendLine()
        appendLine("=== 🎬 نتائج وسائط جاهزة للتشغيل (طلب المستخدم: $query) ===")
        appendLine("هذه نتائج حقيقية جلبها التطبيق الآن من مواقع المستخدم المفعّلة ومن يوتيوب.")
        if (siteLines.isNotBlank()) {
            appendLine("من مواقع المستخدم (الأولوية الأولى والمميزة):")
            append(siteLines.trimEnd())
            appendLine()
        }
        if (ytLines.isNotBlank()) {
            appendLine("من يوتيوب:")
            append(ytLines.trimEnd())
            appendLine()
        }
        appendLine(
            "التوجيه الإلزامي: اختر النتيجة الأنسب والأكثر مطابقة لطلب المستخدم واكتبها بعلامة " +
                "[[MEDIA:الرابط]] في سطر مستقل — تُفتح فورًا في شاشة التلفزيون وتُشغَّل، " +
                "ولو كانت صفحة بث يستخرج التطبيق رابط البث الحقيقي منها ويشغّله حيًّا. " +
                "قدّم من 1 إلى 3 نتائج فقط، ولطلب فيلم/أغنية اكتب العنوان المطابق بالضبط لا رابطًا مجردًا. " +
                "لا تعتذر عن التشغيل ولا تقل إنك لا تستطيع؛ وإن لم تُطابق أي نتيجة الطلب فقل ذلك بوضوح واقترح صياغة أخرى."
        )
    }.trim()
}
