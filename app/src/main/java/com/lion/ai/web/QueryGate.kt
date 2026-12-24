package com.lion.ai.web

import com.lion.ai.agent.TextNorm
import java.net.URLDecoder
import java.util.Locale

/**
 * LION-RELEVANCE: بوابة صلة مشتركة للمسارات العام والميديا والمطوّر.
 *
 * الجذور التي عالجها هذا الملف (قراءة الكود الفعلي):
 * 1. كلمات البحث/الأخبار/الحداثة كانت تُطابَق **داخل** الكلمات: «تاخرت» تحوي «اخر» فتُعدّ طلب
 *    حداثة، و«اخبرني» تحوي «خبر» فتُعدّ طلب أخبار، و«الانترنت» تحوي «الان»، و«رقمه» تحوي «قمه»،
 *    و«ذهبت» تحوي «ذهب». فيُبحث عن كلام عادي ويُحقن في سؤال المستخدم ما لا علاقة له به.
 * 2. لا فلتر صلة بين السؤال والنتائج: أي نتيجة من أي محرك تُمرَّر للمزود كمرجع، فيبني جواباً
 *    تائهاً على نتائج غير متصلة (مثل ملفات شخصية أو مقالات لا علاقة لها).
 * 3. أسئلة عن المساعد نفسه («لماذا تأخرت») وتحيات تُعامَل كأسئلة معرفة.
 *
 * كل الدوال نقية بلا شبكة وقابلة للاختبار. النصوص تُطابَق بعد [TextNorm.forMatch].
 */
internal object QueryGate {
    private const val CLITIC = "(?:وال|بال|كال|فال|لل|ال|و|ف|ب|ل|ك)?"

    /** كلمة عربية كاملة (تقبل سوابق ال/و/ب/ل/ف/ك) ولا تطابق داخل كلمة أخرى. */
    fun whole(words: String): String = "(?<![\\p{L}])$CLITIC(?:$words)(?![\\p{L}])"

    /** جذر عربي يقبل أي امتداد بعده (سياس ← سياسة/سياسي) لكنه لا يطابق في وسط كلمة. */
    fun lead(words: String): String = "(?<![\\p{L}])$CLITIC(?:$words)"

    /** كلمة لاتينية كاملة (مع s اختيارية للجمع). */
    fun latin(words: String): String = "(?<![a-z0-9])(?:$words)s?(?![a-z0-9])"

    // ───────────── أسئلة عن المساعد نفسه وتحيات: لا بحث ويب ─────────────

    private val EXPLICIT_SEARCH = Regex(
        whole("ابحث|بحث عن|دور على|تحقق من|تاكد من") + "|" + latin("search|google|look up|verify")
    )

    private val ASSISTANT_PERF = Regex(
        lead("تاخر|جوابك|ردك|ردودك|اجابتك|اجاباتك") + "|" +
            whole("لم تجب|لا تجيب|ما اجبت|لا ترد|لم ترد|لا تفهم|لم تفهم|ما فهمت|لا تستجيب|لم تستجب")
    )

    /** موضوع خارجي حقيقي يجعل «تأخر…» سؤال معرفة لا شكوى من المساعد. */
    private val EXTERNAL_SUBJECT = Regex(
        lead("طائر|طيار|قطار|رحله|رحلات|شحن|توصيل|طلبي|حافل|بريد|راتب|مباراه|موسم|نتائج") + "|" +
            latin("flight|train|delivery|shipment|order|bus")
    )

    private val ABOUT_ASSISTANT = Regex(
        whole("من انت|من انتي|ما اسمك|كيف حالك|شلونك|كيفك|ماذا تستطيع") + "|" +
            latin("who are you|what is your name|how are you|what can you do")
    )

    private val SOCIAL = Regex(
        whole("شكرا|شكرا لك|مرحبا|اهلا|هلا|سلام|السلام عليكم|صباح الخير|مساء الخير|تمام|حسنا|اوكي|يعطيك العافيه") + "|" +
            latin("ok|okay|thanks|thank you|hello|hi|hey")
    )

    /** رسالة عن المساعد/المحادثة نفسها أو تحية: لا حاجة لأي بحث ويب (يُجاب مباشرة وفوراً). */
    fun isMeta(text: String): Boolean {
        val n = TextNorm.forMatch(text)
        if (n.isEmpty() || n.length > 120) return false
        if (EXPLICIT_SEARCH.containsMatchIn(n)) return false
        if (n.length <= 30 && SOCIAL.containsMatchIn(n) && contentTokens(n).isEmpty()) return true
        if (ABOUT_ASSISTANT.containsMatchIn(n)) return true
        return ASSISTANT_PERF.containsMatchIn(n) && !EXTERNAL_SUBJECT.containsMatchIn(n)
    }

    // ───────────── فلتر صلة النتائج بالسؤال ─────────────

    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")
    private val PREFIXES = listOf("وال", "بال", "كال", "فال", "لل", "ال")
    private val SUFFIXES = listOf("ات", "ون", "ين", "ها", "ه", "ي")

    private val STOP = setOf(
        "ما", "ماذا", "من", "متى", "كيف", "كم", "اين", "لماذا", "هل", "هي", "هو", "هذا", "هذه", "ذلك", "تلك",
        "عن", "في", "على", "الى", "الي", "مع", "او", "ثم", "لكن", "ان", "انا", "انت", "لي", "لك", "له", "لنا",
        "كان", "كانت", "يكون", "قد", "لا", "لم", "لن", "بعد", "قبل", "بين", "حول", "عند", "كل", "بعض", "اي",
        "ايضا", "فقط", "جدا", "اريد", "ابي", "ابغي", "اعطني", "اعطيني", "قل", "اخبرني", "حدثني", "اشرح",
        "ابحث", "بحث", "اخر", "احدث", "اهم", "اليوم", "الان", "حاليا", "اخبار", "خبر", "مرحبا", "اهلا",
        "شكرا", "سلام", "يا", "ممكن", "لو", "سمحت", "الذي", "التي", "هناك", "عليه", "به", "بها",
        "the", "a", "an", "of", "in", "on", "at", "to", "is", "are", "was", "were", "what", "who", "when",
        "where", "why", "how", "about", "me", "tell", "show", "give", "please", "latest", "news", "today",
        "now", "and", "or", "for", "with", "from", "that", "this", "it", "you", "your", "do", "does", "did",
        "can", "i"
    )

    private val SOCIAL_HOSTS = listOf(
        "linkedin.com/in/", "linkedin.com/pub/", "facebook.com", "instagram.com", "tiktok.com", "pinterest."
    )
    private val SOCIAL_MENTION = Regex(
        latin("linkedin|facebook|instagram|tiktok|pinterest") + "|" +
            lead("لينكد|فيسبوك|فيس بوك|انستقرام|انستغرام|تيك توك|بنتريست")
    )

    private fun isArabic(s: String): Boolean = s.any { it in '\u0600'..'\u06FF' }

    private fun stem(token: String): String {
        var s = token
        for (p in PREFIXES) {
            if (s.startsWith(p) && s.length - p.length >= 3) {
                s = s.substring(p.length)
                break
            }
        }
        for (suf in SUFFIXES) {
            if (s.endsWith(suf) && s.length - suf.length >= 3) {
                s = s.substring(0, s.length - suf.length)
                break
            }
        }
        return s
    }

    /** الكلمات الدالّة في السؤال (بلا أدوات استفهام وحشو) بجذور خفيفة للمطابقة المتسامحة. */
    internal fun contentTokens(text: String): List<String> =
        TextNorm.forMatch(text).split(SPLIT)
            .filter { it.isNotEmpty() }
            .filter { it !in STOP }
            .map { stem(it) }
            .filter { it !in STOP }
            .filter { s -> !s.all { c -> c.isDigit() } && (if (isArabic(s)) s.length >= 3 else s.length >= 2) }
            .distinct()

    private fun hayOf(s: WebSource): String {
        val url = runCatching { URLDecoder.decode(s.url, "UTF-8") }.getOrDefault(s.url)
        return TextNorm.forMatch(s.title + " " + s.snippet + " " + url)
    }

    private fun isNoise(url: String, queryNorm: String): Boolean {
        val u = url.lowercase(Locale.ROOT)
        return SOCIAL_HOSTS.any { u.contains(it) } && !SOCIAL_MENTION.containsMatchIn(queryNorm)
    }

    /**
     * يُبقي من [sources] ما له صلة فعلية بـ[query]: يحتاج ثلث الكلمات الدالّة على الأقل في عنوان
     * المصدر أو مقتطفه أو رابطه. مصادر MCP والأخبار معفاة (انتقاؤها مبني على الموضوع لا على الكلمات).
     *
     * LION-RELEVANCE-RECALL: إصلاحان لضيق النتائج:
     *  - حُذف شرط «المصدر عربي إن كان السؤال عربياً»: كان يُسقط أفضل المراجع الإنجليزية عن
     *    موضوع عربي (أسماء، تقارير دولية، ويكيبيديا الإنجليزية) فتضيق النتائج بلا سبب.
     *  - المطابقة تقبل الجذر/أول 4 أحرف (انتخابات ← انتخاب/الانتخابات)، فلا تُسقط نتيجة صحيحة
     *    لاختلاف صيغة الكلمة بين السؤال والعنوان. وما لا صلة له أصلاً (كلمات صفر) يبقى مرفوضاً.
     */
    fun filterRelevant(query: String, sources: List<WebSource>): List<WebSource> {
        if (sources.isEmpty()) return sources
        val tokens = contentTokens(query)
        val queryNorm = TextNorm.forMatch(query)
        val needed = (tokens.size + 2) / 3
        return sources.filter { s ->
            when {
                s.origin == "mcp" || s.origin == "news" -> true
                isNoise(s.url, queryNorm) -> false
                tokens.isEmpty() -> true
                else -> hits(s, tokens) >= needed
            }
        }
    }

    /** عدد الكلمات الدالة التي تظهر في المصدر (مطابقة مباشرة أو بجذر مشترك لأول 4 أحرف). */
    private fun hits(source: WebSource, tokens: List<String>): Int {
        val hay = hayOf(source)
        val words = hay.split(SPLIT).filter { it.isNotEmpty() }
        return tokens.count { token ->
            hay.contains(token) || (token.length >= 5 && words.any { w ->
                w.length >= 4 && (w.startsWith(token.take(4)) || token.startsWith(w.take(4)))
            })
        }
    }
}
