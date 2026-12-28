package com.lion.ai.media

import android.content.SharedPreferences
import com.lion.ai.agent.TextNorm
import com.lion.ai.core.TimeBox
import org.json.JSONObject
import java.io.File

/**
 * LION-MEDIA-BRAIN: «افهم ثم نفّذ» لوضع الوسائط.
 * 1) الأمر الواضح يُفهم محلياً فوراً (سرعة). 2) غير الواضح يُصنّفه المزود (دقة).
 * 3) إن تعذّر المزود تعمل قواعد محلية. التنفيذ: تشغيل أو بث مفحوص أو سؤال توضيحي؛
 *    وما عداه (تعديل، ترجمة، دمج، سؤال) يكمل في المسار العادي بأدواته.
 */
object MediaBrain {

    enum class Intent { PLAY, LIVE, FILE, CLARIFY, CHAT }

    data class Plan(val intent: Intent, val query: String = "", val ask: String = "")

    const val SYSTEM = "أنت مصنّف طلبات في تطبيق وسائط. اقرأ الرسالة كاملة (والسابقة للسياق) وحدّد قصد المستخدم. " +
        "أعد JSON فقط: {\"intent\":\"play|live|file|clarify|chat\",\"query\":\"\",\"ask\":\"\"}. " +
        "play: يريد الاستماع أو المشاهدة الآن؛ query هو المطلوب فقط (اسم الأغنية/الفنان/الفيلم ونوعه) بلا أفعال الطلب. " +
        "live: يريد بثاً مباشراً أو قناة؛ query اسم القناة أو الحدث. " +
        "file: تعديل أو قص أو دمج أو ترجمة أو تحويل ملف. " +
        "clarify: يريد تشغيلاً ولم يذكر ماذا؛ ask سؤال واحد قصير. " +
        "chat: سؤال أو كلام أو كلمات أغنية أو أي شيء آخر. عند الشك اختر chat."

    private val FILE_WORK = Regex(
        "(?<![\\p{L}])(?:و|ف)?(?:ال)?(?:عدل|عدلي|تعديل|تعدل|قص|اقص|قطع|دمج|ادمج|اضافه|اضف|حول|تحويل|اضغط|ضغط|" +
            "ترجم|ترجمه|مونتاج|فلتر|edit|trim|cut|merge|convert|translate)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )
    private val ASKING = Regex("(?<![\\p{L}])(?:كيف|لماذا|ليش|ما هو|ما هي|شرح|اشرح|كلمات|how|why|lyrics)(?![\\p{L}])")
    private val LIVE_WORDS = Regex("(?<![\\p{L}])(?:ال)?(?:بث|مباشر|قناه|قنوات|live)(?![\\p{L}])")
    private val WANT = Regex(
        "(?<![\\p{L}])(?:اريد|اريظ|بدي|ابغي|ابغى|عايز|اسمعني|سمعني|استمع|شغل|شغلي|اعرض|عرض|شاهد|اشاهد|هات|play)(?![\\p{L}])"
    )
    private val MEDIA_NOUN = Regex(
        "(?<![\\p{L}])(?:ال)?(?:اغنيه|اغاني|غنيه|موسيقي|موسيقى|فيلم|افلام|مسلسل|مقطع|فيديو|حلقه|مباراه|song|music|video|movie)(?![\\p{L}])"
    )
    private val WANT_FILLER = Regex(
        "(?<![\\p{L}])(?:أريد|اريد|أريظ|اريظ|بدي|أن|ان|أستمع|استمع|إلى|الى|أسمعني|اسمعني|سمعني|شغل|شغّل|شغلي|اعرض|عرض|لي|هات|شاهد|أشاهد|ممكن|لو سمحت|من فضلك|play)(?![\\p{L}])"
    )

    /** ما يُفهم بيقين بلا مزود؛ null يعني أن الأمر يحتاج فهماً. */
    fun obvious(text: String): Plan? {
        val norm = TextNorm.forMatch(text.trim())
        if (FILE_WORK.containsMatchIn(norm) && !ASKING.containsMatchIn(norm)) return Plan(Intent.FILE)
        if (!MediaAutoBlock.isPlainPlayCommand(text)) return null
        return if (LIVE_WORDS.containsMatchIn(norm)) Plan(Intent.LIVE, topic(text)) else Plan(Intent.PLAY, topic(text))
    }

    /** احتياط حين لا يتوفر مزود يصنّف. */
    fun fallback(text: String): Plan {
        val norm = TextNorm.forMatch(text.trim())
        if (ASKING.containsMatchIn(norm) || !WANT.containsMatchIn(norm)) return Plan(Intent.CHAT)
        if (LIVE_WORDS.containsMatchIn(norm)) return Plan(Intent.LIVE, topic(text))
        return if (MEDIA_NOUN.containsMatchIn(norm)) Plan(Intent.PLAY, topic(text)) else Plan(Intent.CHAT)
    }

    fun topic(text: String): String =
        text.replace(WANT_FILLER, " ").replace(Regex("\\s+"), " ").trim().ifBlank { text.trim() }

    /** يقرأ رد المصنّف؛ null إن لم يكن JSON صالحاً. */
    fun parse(reply: String): Plan? {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val o = runCatching { JSONObject(reply.substring(start, end + 1)) }.getOrNull() ?: return null
        val intent = Intent.values().firstOrNull { it.name.equals(o.optString("intent"), true) } ?: return null
        val query = o.optString("query").trim().take(120)
        val ask = o.optString("ask").trim().take(200)
        return when {
            (intent == Intent.PLAY || intent == Intent.LIVE) && query.isEmpty() -> null
            intent == Intent.CLARIFY && ask.isEmpty() -> null
            else -> Plan(intent, query, ask)
        }
    }

    fun announce(plan: Plan): String =
        if (plan.intent == Intent.LIVE) "📺 سأبحث عن بث «${plan.query}» وأفحصه قبل عرضه…"
        else "🎵 سأبحث عن «${plan.query}» وأعرضها لك…"

    /** نتائج المواقع تبقى فقط إن شاركت الطلب كلمة؛ يوتيوب مرتب أصلاً حسب الاستعلام. */
    fun relevant(picks: List<MediaAutoBlock.Pick>, query: String): List<MediaAutoBlock.Pick> {
        val words = TextNorm.forMatch(query).split(' ').filter { it.length > 2 }
        return picks.filter { p -> p.fromYouTube || words.isEmpty() || words.any { it in TextNorm.forMatch(p.title) } }
    }

    suspend fun play(
        context: android.content.Context, prefs: SharedPreferences, prompt: String, plan: Plan,
        root: File, previous: String
    ): String {
        // الموقع أو المنصة المسمّاة تبقى في نص المستخدم؛ غير ذلك نبحث بالموضوع المفهوم وحده.
        val keepOriginal = MediaAutoBlock.asksYouTube(prompt) || PlatformSearch.isPlatformRequest(prompt) ||
            MediaAutoBlock.isPlainPlayCommand(prompt)
        val request = if (keepOriginal) prompt else "شغل " + plan.query
        val built = MediaAutoBlock.buildFull(prefs, request, root = root, previous = previous)
        if (built.reply.isNotBlank()) return built.reply
        var picks = relevant(built.picks, plan.query)
        // يوتيوب لم يصل ضمن ميزانية البناء المشتركة: ابحث فيه وحده بمهلة أطول، ثم عبر yt-dlp.
        if (picks.none { it.fromYouTube } && !PlatformSearch.isPlatformRequest(prompt)) {
            val hits = youTube(context, plan.query)
            picks = hits.map { MediaAutoBlock.Pick(it.title, it.url, true) } + picks
        }
        if (picks.isEmpty()) {
            val why = MediaBrowser.lastError.ifBlank { "لا رد خلال المهلة" }
            return "تعذّر الوصول إلى بحث يوتيوب الآن (السبب: $why). المشكلة في الاتصال لا في اسم الأغنية.\n" +
                "ابحث مباشرة: " + MediaLinks.youTubeSearchUrl(plan.query)
        }
        return "▶️ هذه نتائج «${plan.query}»:\n" + MediaAutoBlock.directReply(request, picks).substringAfter('\n')
    }

    private suspend fun youTube(context: android.content.Context, query: String): List<MediaBrowser.SearchHit> {
        val direct = TimeBox.await(
            TimeBox.start(emptyList<MediaBrowser.SearchHit>()) { MediaBrowser.search(query, 5) }, 25_000L, emptyList()
        )
        if (direct.isNotEmpty() || !MediaRunner.has(context, "yt-dlp")) return direct
        val command = "yt-dlp --flat-playlist --no-warnings --print '%(id)s\t%(title)s' " +
            MediaOps.quote("ytsearch5:$query")
        return MediaBrowser.parseYtDlpSearch(MediaRunner.run(context, command, "yt-dlp", 40).output)
    }

    /** لا يعرض إلا قنوات ردّت فعلاً. null إن لم توجد قناة بهذا الاسم (يكمل المزود بأدواته). */
    suspend fun live(plan: Plan, root: File): String? {
        val name = plan.query.replace(Regex("(?<![\\p{L}])(?:ال)?(?:بث|مباشر|قناة|قناه|live)(?![\\p{L}])"), " ").trim()
        if (name.isEmpty()) return null
        val found = TimeBox.await(
            TimeBox.start(emptyList<StreamKit.Channel>()) { StreamEngine.Iptv.search(root, name, 8) },
            8_000L, emptyList()
        )
        if (found.isEmpty()) return null
        val end = System.currentTimeMillis() + 7_000L
        val jobs = found.map { c ->
            c to TimeBox.start(false) {
                val r = MediaProbe.check(c.url)
                r.ok && (r.isVideo || r.isStream || r.isAudio)
            }
        }
        val alive = jobs.filter { TimeBox.await(it.second, TimeBox.remaining(end), false) }.map { it.first }.take(3)
        if (alive.isEmpty()) {
            return "وجدت ${found.size} قناة باسم «$name» في القوائم المجانية، لكن لا واحدة منها ردّت الآن، " +
                "فلن أعرض روابط معطلة. جرّب اسم قناة آخر."
        }
        return "📺 بث «$name» (فُحص الآن):" + alive.joinToString("") { "\n\n${it.name}\n${MediaLinks.marker(it.url)}" }
    }
}
