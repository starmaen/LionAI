package com.lion.ai.web

import com.lion.ai.agent.TextNorm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * LION-FIXTURES: جدول مباريات اليوم من LiveScore (واجهة عامة بلا مفتاح ولا حساب).
 *
 * سبب الملف: سؤال «ما جدول مباريات دوري أبطال أوروبا اليوم؟» كان يصل للنموذج بعناوين صفحات
 * بحث فقط بلا أي بيانات مباريات، فيرد «سأبحث…» أو يخمّن. هنا نعطي النموذج جدولاً فعلياً:
 * البطولة المذكورة في السؤال، وتاريخ اليوم/الغد/الأمس بتوقيت الجهاز، وأسماء الفرق ومواعيد
 * الانطلاق (أو نتيجة «لا توجد مباريات» صريحة). التحليل دوال نقية قابلة للاختبار بلا شبكة.
 */
object MatchSchedule {
    private const val ENDPOINT = "https://prod-public-api.livescore.com/v1/api/app/date/soccer"
    private const val FALLBACK_PAGE = "https://www.livescore.com/en/football/"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/124.0 Mobile Safari/537.36 LionAI/1.7"
    private const val CONNECT_MS = 4_000
    private const val READ_MS = 6_000
    private const val MAX_FIXTURES = 24

    internal data class Fixture(
        val home: String,
        val away: String,
        val time: String,
        val score: String,
        val finished: Boolean
    )

    internal data class Comp(
        val key: String,
        val label: String,
        val url: String,
        val wordRe: Regex,
        val stageRe: Regex,
        val excludeRe: Regex
    )

    private fun comp(
        key: String, label: String, url: String, words: String, stage: String, exclude: String
    ) = Comp(key, label, url, Regex(words, RegexOption.IGNORE_CASE), Regex(stage, RegexOption.IGNORE_CASE),
        Regex(exclude, RegexOption.IGNORE_CASE))

    /** البطولات المعروفة: الكلمات التي يذكرها المستخدم ← نمط اسم البطولة/الدولة في LiveScore. */
    private val COMPETITIONS = listOf(
        comp(
            "champions", "دوري أبطال أوروبا", "https://www.livescore.com/en/football/champions-league/",
            "دوري ابطال اوروبا|ابطال اوروبا|دوري الابطال|champions league|\\bucl\\b",
            "champions league", "youth|u19|u20|u21|women|asia|afc|futsal|beach"
        ),
        comp(
            "europa", "الدوري الأوروبي", "https://www.livescore.com/en/football/europa-league/",
            "الدوري الاوروبي|دوري اوروبا|يوروبا ليغ|يوربا ليغ|europa league",
            "europa league", "youth|u19|u21|women|conference"
        ),
        comp(
            "conference", "دوري المؤتمر الأوروبي", "https://www.livescore.com/en/football/conference-league/",
            "دوري المؤتمر|دوري الكونفرنس|كونفرنس ليغ|conference league",
            "conference league", "youth|u19|u21|women"
        ),
        comp(
            "premier", "الدوري الإنجليزي", "https://www.livescore.com/en/football/england/premier-league/",
            "الدوري الانجليزي|البريميرليغ|البريميرليج|الدوري الممتاز الانجليزي|premier league",
            "premier league.*england|england.*premier league", "women|u18|u21|u23|cup"
        ),
        comp(
            "laliga", "الدوري الإسباني", "https://www.livescore.com/en/football/spain/laliga/",
            "الدوري الاسباني|الليغا|لاليغا|لا ليغا|la liga",
            "laliga.*spain|spain.*laliga|laliga.*espana",
            "women|u19|u21|copa|segunda|laliga 2"
        ),
        comp(
            "seriea", "الدوري الإيطالي", "https://www.livescore.com/en/football/italy/serie-a/",
            "الدوري الايطالي|سيري ا|سيرييه ا|serie a",
            "serie a.*italy|italy.*serie a", "women|primavera|u19|u20|u23|coppa|serie a 2"
        ),
        comp(
            "bundesliga", "الدوري الألماني", "https://www.livescore.com/en/football/germany/bundesliga/",
            "الدوري الالماني|البوندسليغا|بوندسليغا|bundesliga",
            "bundesliga.*germany|germany.*bundesliga", "women|u19|u21|u23|2\\. bundesliga|relegation"
        ),
        comp(
            "ligue1", "الدوري الفرنسي", "https://www.livescore.com/en/football/france/ligue-1/",
            "الدوري الفرنسي|ليغ 1|ليغ1|ligue 1",
            "ligue 1.*france|france.*ligue 1", "women|u19|u21|u23|ligue 2"
        ),
        comp(
            "saudi", "الدوري السعودي", "https://www.livescore.com/en/football/saudi-arabia/",
            "الدوري السعودي|دوري روشن|روشن|saudi pro league|saudi premier league",
            "saudi.*(pro|premier) league", "women|u19|u21|u23|youth|first division"
        ),
        comp(
            "egypt", "الدوري المصري", "https://www.livescore.com/en/football/egypt/",
            "الدوري المصري|الدوري الممتاز المصري|egyptian premier league",
            "premier league.*egypt|egypt.*premier league", "women|u19|u21|u23|youth"
        )
    )

    private val SCHEDULE_WORDS = Regex(
        "(?<![\\p{L}])(?:جدول|مواعيد|موعد|مباريات|مباراه|نتائج|نتيجه|برنامج المباريات|" +
            "fix|fixtures|schedule|matches|results)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /** «بكرة القدم» تعني كرة القدم لا الغد، فنستثنيها. */
    private val DAY_WORD = Regex(
        "(?<![\\p{L}])(?:اليوم|الان|الليله|غدا|ال?امس|ال?بارحه|بكرة(?!\\s*القدم))(?![\\p{L}])"
    )

    /** البطولة المذكورة في السؤال إن عُرفت. */
    internal fun competition(text: String): Comp? {
        val norm = TextNorm.forMatch(text)
        return COMPETITIONS.firstOrNull { it.wordRe.containsMatchIn(norm) }
    }

    /** هل السؤال طلب جدول/مواعيد مباريات (بطولة معروفة أو يوم محدد)؟ */
    fun isFixturesQuery(text: String): Boolean {
        val norm = TextNorm.forMatch(text)
        if (norm.length < 6 || !SCHEDULE_WORDS.containsMatchIn(norm)) return false
        return competition(text) != null || DAY_WORD.containsMatchIn(norm)
    }

    /** إزاحة اليوم المطلوب: غداً = 1، أمس = -1، وإلا اليوم = 0. */
    internal fun dayOffset(norm: String): Int = when {
        Regex("(?<![\\p{L}])(?:غدا|بكرة(?!\\s*القدم))(?![\\p{L}])").containsMatchIn(norm) -> 1
        Regex("(?<![\\p{L}])(?:ال?امس|ال?بارحه)(?![\\p{L}])").containsMatchIn(norm) -> -1
        else -> 0
    }

    internal fun dateStamp(offset: Int, nowMs: Long, tz: TimeZone = TimeZone.getDefault()): String {
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, offset)
        }
        return SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = tz }.format(cal.time)
    }

    internal fun dateLabel(offset: Int, date: String): String {
        val prefix = when (offset) {
            1 -> "غداً"
            -1 -> "أمس"
            else -> "اليوم"
        }
        val pretty = if (date.length == 8) "${date.substring(0, 4)}-${date.substring(4, 6)}-${date.substring(6)}" else date
        return "$prefix ($pretty)"
    }

    private fun kickoff(esd: String, tz: TimeZone): String {
        if (esd.length < 12) return ""
        return runCatching {
            val parse = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            val out = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = tz }
            out.format(parse.parse(esd) ?: Date())
        }.getOrDefault("")
    }

    /**
     * يحلل رد LiveScore إلى مباريات البطولة المطلوبة (أو كل المباريات إن لم تُذكر بطولة).
     * نقي بلا شبكة: يُختبر بنص JSON حقيقي محفوظ.
     */
    internal fun parse(
        json: String,
        comp: Comp?,
        tz: TimeZone = TimeZone.getDefault(),
        max: Int = MAX_FIXTURES
    ): List<Fixture> {
        if (json.isBlank()) return emptyList()
        val stages = runCatching { JSONObject(json).optJSONArray("Stages") }.getOrNull() ?: return emptyList()
        val out = ArrayList<Fixture>()
        for (i in 0 until stages.length()) {
            val stage = stages.optJSONObject(i) ?: continue
            val snm = stage.optString("Snm").trim()
            val cnm = stage.optString("Cnm").trim()
            val combined = "$snm $cnm"
            if (comp != null) {
                if (!comp.stageRe.containsMatchIn(combined) || comp.excludeRe.containsMatchIn(combined)) continue
            } else if (Regex("women|youth|u19|u20|u21|u23", RegexOption.IGNORE_CASE).containsMatchIn(combined)) {
                continue
            }
            val events = stage.optJSONArray("Events") ?: continue
            for (j in 0 until events.length()) {
                if (out.size >= max) return out
                val e = events.optJSONObject(j) ?: continue
                val home = e.optJSONArray("T1")?.optJSONObject(0)?.optString("Nm").orEmpty().trim()
                val away = e.optJSONArray("T2")?.optJSONObject(0)?.optString("Nm").orEmpty().trim()
                if (home.isBlank() || away.isBlank()) continue
                val eps = e.optString("Eps").trim().uppercase(Locale.ROOT)
                val finished = eps == "FT" || eps == "AET" || eps == "AP"
                val t1 = e.optString("Tr1").trim()
                val t2 = e.optString("Tr2").trim()
                val score = if (finished && t1.isNotBlank() && t2.isNotBlank()) "$t1–$t2" else ""
                out += Fixture(home, away, kickoff(e.optString("Esd").trim(), tz), score, finished)
            }
        }
        return out
    }

    /** نص المقتطف الذي يُحقن للنموذج: المباريات ومواعيدها، أو إقرار صريح بعدم وجود مباريات. */
    internal fun render(comp: Comp?, dateLabel: String, fixtures: List<Fixture>): String {
        val name = comp?.label ?: "كرة القدم"
        if (fixtures.isEmpty()) {
            return "لا توجد مباريات في $name بتاريخ $dateLabel (التوقيت المحلي لجهازك)."
        }
        return buildString {
            append("مباريات $name — $dateLabel (التوقيت المحلي لجهازك):")
            for (f in fixtures) {
                append('\n')
                if (f.finished && f.score.isNotBlank()) append("- ${f.home} ${f.score} ${f.away} — انتهت")
                else append("- ${f.home} ضد ${f.away}").append(if (f.time.isNotBlank()) " — ${f.time}" else "")
            }
        }
    }

    /** مصدر ويب واحد بجدول المباريات؛ فارغ إن لم يكن السؤال عن جدول أو فشل الجلب. */
    suspend fun sources(query: String, nowMs: Long = System.currentTimeMillis()): List<WebSource> {
        if (!isFixturesQuery(query)) return emptyList()
        val norm = TextNorm.forMatch(query)
        val comp = competition(query)
        val offset = dayOffset(norm)
        val date = dateStamp(offset, nowMs)
        val json = withContext(Dispatchers.IO) { runCatching { httpGet("$ENDPOINT/$date/0?MD=1") }.getOrDefault("") }
        if (json.isBlank()) return emptyList()
        val fixtures = runCatching { parse(json, comp) }.getOrDefault(emptyList())
        val label = dateLabel(offset, date)
        val title = (comp?.label ?: "كرة القدم") + " — جدول المباريات"
        val url = comp?.url ?: FALLBACK_PAGE
        return listOf(WebSource(title, url, render(comp, label, fixtures), origin = "fixtures"))
    }

    private fun httpGet(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_MS
            readTimeout = READ_MS
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Language", "ar,en;q=0.8")
        }
        return try {
            if (conn.responseCode !in 200..299) "" else conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
