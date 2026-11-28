package com.lion.ai.web

import android.content.Context
import com.lion.ai.tools.LocalRag
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject

/** مصدر توثيق رسمي: فهرس يُفحص للعثور على الصفحات، ونطاقات مسموحة لا تُتجاوز. */
internal data class DocSourceSpec(
    val label: String,
    val index: String,
    val hosts: Set<String>,
    val keywords: Set<String>
)

/** مقطع مستخرج من صفحة توثيق أو صفحة بحث. */
internal data class DocExcerpt(val title: String, val url: String, val excerpt: String)

/**
 * وصول مباشر للتوثيق الرسمي وسجلات الحزم، دون الاعتماد على مقتطفات محرك البحث:
 *  - docs_lookup: يحدد المصدر الرسمي من الموضوع، يفحص فهرسه، يختار الصفحات الأنسب، ويستخرج المقاطع بـ LocalRag.
 *  - package_info: آخر إصدار مستقر من npm وPyPI وMaven Central.
 *  - web_research: بحث عام ثم قراءة أفضل الصفحات كاملة بالتوازي.
 * الصفحات تُجلب عبر WebTools (فيه حجب العناوين الداخلية)، ويُخزَّن نص التوثيق 7 أيام في كاش التطبيق.
 */
object DocsLookup {
    internal val SOURCES: List<DocSourceSpec> = listOf(
        DocSourceSpec(
            "Android Developers", "https://developer.android.com/docs",
            setOf("developer.android.com"),
            setOf("android", "compose", "gradle", "adb", "apk", "manifest", "jetpack")
        ),
        DocSourceSpec(
            "Kotlin", "https://kotlinlang.org/docs/home.html",
            setOf("kotlinlang.org"),
            setOf("kotlin", "coroutine", "coroutines", "flow")
        ),
        DocSourceSpec(
            "Gradle", "https://docs.gradle.org/current/userguide/userguide.html",
            setOf("docs.gradle.org"),
            setOf("gradle", "kts")
        ),
        DocSourceSpec(
            "MDN Web Docs", "https://developer.mozilla.org/en-US/docs/Web",
            setOf("developer.mozilla.org"),
            setOf("javascript", "html", "css", "dom", "fetch")
        ),
        DocSourceSpec(
            "Python", "https://docs.python.org/3/",
            setOf("docs.python.org"),
            setOf("python", "pip")
        ),
        DocSourceSpec(
            "Node.js", "https://nodejs.org/docs/latest/api/",
            setOf("nodejs.org"),
            setOf("node", "nodejs", "npm")
        ),
        DocSourceSpec(
            "React", "https://react.dev/learn",
            setOf("react.dev"),
            setOf("react")
        ),
        DocSourceSpec(
            "GitHub Docs", "https://docs.github.com/en",
            setOf("docs.github.com"),
            setOf("github", "actions", "workflow")
        )
    )

    private val ALLOWED_HOSTS: Set<String> = SOURCES.flatMap { it.hosts }.toSet()
    private const val CACHE_TTL_MS = 7L * 24 * 3600 * 1000
    private const val MAX_ARTICLES = 4
    private const val LINKS_PER_SOURCE = 3

    private val NPM_NAME = Regex("^(@[a-z0-9][a-z0-9._~-]*/)?[a-z0-9][a-z0-9._~-]*$")
    private val PYPI_NAME = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$")
    private val MAVEN_COORD = Regex("^[A-Za-z0-9._-]+:[A-Za-z0-9._-]+$")

    /** يعيد نص التوثيق المستخرج، أو رسالة واضحة إذا تعذّر. */
    fun lookup(context: Context, query: String, url: String, maxChars: Int): String {
        val topic = query.trim()
        if (topic.isBlank()) return "❌ اكتب موضوع البحث في التوثيق."
        val budget = maxChars.coerceIn(1_000, 20_000)
        val explicit = url.trim()
        if (explicit.isNotBlank()) {
            if (!isAllowedDocUrl(explicit)) {
                return "⛔ الرابط ليس من مصادر التوثيق المعتمدة (${docHost(explicit).ifBlank { explicit }})."
            }
            val article = articleText(context, explicit) ?: return "❌ تعذّر جلب الصفحة: $explicit"
            return render(listOf(DocExcerpt(article.first, explicit, LocalRag.select(article.second, topic, budget))))
        }
        val sources = matchSources(topic)
        if (sources.isEmpty()) {
            return "لم أجد مصدراً رسمياً مطابقاً للموضوع. استخدم web_research للبحث العام، " +
                "أو مرّر رابط توثيق معتمداً في حقل url."
        }
        val articles = mutableListOf<DocExcerpt>()
        for (source in sources) {
            val index = runCatching { WebTools.fetch(source.index, withLinks = true) }.getOrNull() ?: continue
            for (link in pickLinks(index.links, topic, source.hosts, LINKS_PER_SOURCE)) {
                val article = articleText(context, link) ?: continue
                articles += DocExcerpt(
                    article.first.ifBlank { link },
                    link,
                    LocalRag.select(article.second, topic, budget / 2)
                )
                if (articles.size >= MAX_ARTICLES) break
            }
            if (articles.size >= MAX_ARTICLES) break
        }
        if (articles.isEmpty()) {
            return "تعذّر العثور على صفحات مطابقة في ${sources.joinToString { it.label }}. " +
                "جرّب مصطلحات إنجليزية، أو مرّر رابط صفحة محددة في حقل url."
        }
        return render(articles)
    }

    /** آخر إصدار مستقر لحزمة من npm أو pypi أو maven (بصيغة groupId:artifactId). */
    fun packageInfo(ecosystem: String, name: String): String {
        val pkg = name.trim()
        return runCatching {
            when (ecosystem.trim().lowercase(Locale.ROOT)) {
                "npm" -> {
                    require(NPM_NAME.matches(pkg)) { "اسم npm غير صالح: $pkg" }
                    npmInfo(pkg)
                }
                "pypi", "pip" -> {
                    require(PYPI_NAME.matches(pkg)) { "اسم PyPI غير صالح: $pkg" }
                    pypiInfo(pkg)
                }
                "maven" -> {
                    require(MAVEN_COORD.matches(pkg)) { "الإحداثي يجب أن يكون groupId:artifactId" }
                    mavenInfo(pkg)
                }
                else -> "⛔ السجل غير مدعوم: $ecosystem (المدعوم: npm، pypi، maven)"
            }
        }.getOrElse { "❌ ${it.message ?: "تعذّر الاستعلام"}" }
    }

    /** بحث عام ثم قراءة أفضل الصفحات كاملة بالتوازي. */
    suspend fun research(query: String, pages: Int, maxChars: Int): String {
        val topic = query.trim()
        if (topic.isBlank()) return "❌ اكتب موضوع البحث."
        val results = WebGrounding.search(topic).take(pages.coerceIn(1, 5))
        if (results.isEmpty()) return "لا نتائج."
        val budget = maxChars.coerceIn(800, 8_000)
        val fetched = coroutineScope {
            results.map { hit ->
                async<DocExcerpt?>(Dispatchers.IO) {
                    val page = runCatching { WebTools.fetch(hit.url, withLinks = false) }.getOrNull()
                        ?: return@async null
                    DocExcerpt(
                        page.title.ifBlank { hit.title },
                        page.finalUrl,
                        LocalRag.select(page.text, topic, budget)
                    )
                }
            }.awaitAll().filterNotNull()
        }
        return buildString {
            append("🔎 بحث معمّق: ").append(results.size).append(" نتيجة، قُرئت ")
            append(fetched.size).append(" صفحة كاملة\n")
            results.forEachIndexed { index, hit ->
                append("\n[").append(index + 1).append("] ").append(hit.title).append('\n')
                append("الرابط: ").append(hit.url).append('\n')
                append("المقتطف: ").append(hit.snippet).append('\n')
            }
            if (fetched.isNotEmpty()) {
                append("\n--- مقاطع من الصفحات المقروءة ---\n")
                fetched.forEach { article ->
                    append("\n▸ ").append(article.title).append(" (").append(article.url).append(")\n")
                    append(article.excerpt).append('\n')
                }
            }
        }.trim()
    }

    internal fun matchSources(topic: String): List<DocSourceSpec> {
        val text = topic.lowercase(Locale.ROOT)
        return SOURCES.filter { source ->
            source.keywords.any { keyword -> Regex("\\b" + Regex.escape(keyword) + "\\b").containsMatchIn(text) }
        }.take(2)
    }

    internal fun pickLinks(
        links: List<Pair<String, String>>,
        topic: String,
        hosts: Set<String>,
        max: Int
    ): List<String> {
        val words = keywordsOf(topic)
        if (words.isEmpty()) return emptyList()
        return links
            .filter { (_, url) -> url.startsWith("https://") && hostAllowed(url, hosts) }
            .map { (label, url) ->
                val haystack = (label + " " + url).lowercase(Locale.ROOT)
                url to words.count { haystack.contains(it) }
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinct()
            .take(max)
    }

    internal fun keywordsOf(text: String): List<String> =
        text.lowercase(Locale.ROOT).split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.distinct()

    internal fun isAllowedDocUrl(url: String): Boolean =
        url.startsWith("https://") && hostAllowed(url, ALLOWED_HOSTS)

    internal fun hostAllowed(url: String, hosts: Set<String>): Boolean {
        val host = docHost(url)
        return host.isNotBlank() && hosts.any { host == it || host.endsWith(".$it") }
    }

    internal fun docHost(url: String): String =
        runCatching { URI(url).host.orEmpty() }
            .getOrDefault("")
            .lowercase(Locale.ROOT)
            .removePrefix("www.")

    internal fun cacheKey(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { it.toInt().and(0xff).toString(16).padStart(2, '0') }

    internal fun parseNpm(root: JSONObject, pkg: String, url: String): String {
        val latest = root.optJSONObject("dist-tags")?.optString("latest").orEmpty()
        if (latest.isBlank()) return "⚠️ لا يوجد إصدار مستقر منشور لـ $pkg"
        val modified = root.optJSONObject("time")?.optString("modified").orEmpty()
        return formatInfo("npm", pkg, latest, root.optString("description"), modified, url)
    }

    internal fun parsePypi(root: JSONObject, pkg: String, url: String): String {
        val info = root.optJSONObject("info") ?: return "⚠️ استجابة PyPI غير متوقعة لـ $pkg"
        val version = info.optString("version")
        if (version.isBlank()) return "⚠️ لا يوجد إصدار منشور لـ $pkg"
        return formatInfo("PyPI", pkg, version, info.optString("summary"), "", url)
    }

    internal fun parseMavenVersion(xml: String): String? =
        Regex("<release>([^<]+)</release>").find(xml)?.groupValues?.get(1)?.trim()
            ?: Regex("<latest>([^<]+)</latest>").find(xml)?.groupValues?.get(1)?.trim()

    internal fun formatInfo(
        eco: String,
        name: String,
        version: String,
        summary: String,
        modified: String,
        url: String
    ): String = buildString {
        append("📦 ").append(name).append(" (").append(eco).append(")\n")
        append("آخر إصدار مستقر: ").append(version.ifBlank { "غير معروف" }).append('\n')
        if (modified.isNotBlank()) append("آخر تحديث: ").append(modified.take(10)).append('\n')
        if (summary.isNotBlank()) append("الوصف: ").append(summary.take(200)).append('\n')
        append("المصدر: ").append(url).append('\n')
        append("قبل تعديل الاعتماديات: راجع ملاحظات الإصدار وأعد البناء.")
    }

    private fun npmInfo(pkg: String): String {
        val url = "https://registry.npmjs.org/" + pkg.replace("/", "%2F")
        val body = WebTools.httpRequest(url, headers = mapOf("Accept" to "application/json"))
        return parseNpm(JSONObject(body), pkg, url)
    }

    private fun pypiInfo(pkg: String): String {
        val url = "https://pypi.org/pypi/$pkg/json"
        val body = WebTools.httpRequest(url, headers = mapOf("Accept" to "application/json"))
        return parsePypi(JSONObject(body), pkg, url)
    }

    private fun mavenInfo(coord: String): String {
        val (group, artifact) = coord.split(':', limit = 2)
        val url = "https://repo1.maven.org/maven2/" + group.replace('.', '/') + "/$artifact/maven-metadata.xml"
        val xml = WebTools.httpRequest(url, headers = mapOf("Accept" to "application/xml"))
        val version = parseMavenVersion(xml) ?: return "⚠️ لم أجد إصداراً في $url"
        return formatInfo("Maven", coord, version, "", "", url)
    }

    /** يعيد (العنوان، النص) من الكاش إن كان طازجاً، وإلا يجلب الصفحة ويخزّنها. */
    private fun articleText(context: Context, url: String): Pair<String, String>? {
        val dir = File(context.cacheDir, "docs").apply { mkdirs() }
        val file = File(dir, cacheKey(url) + ".txt")
        if (file.isFile && System.currentTimeMillis() - file.lastModified() < CACHE_TTL_MS) {
            val cached = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
            if (cached.contains('\n')) return cached.substringBefore('\n') to cached.substringAfter('\n')
        }
        val page = runCatching { WebTools.fetch(url, withLinks = false) }.getOrNull() ?: return null
        if (page.text.length < 200) return null
        val title = page.title.replace('\n', ' ').trim()
        runCatching { file.writeText(title + "\n" + page.text, Charsets.UTF_8) }
        return title to page.text
    }

    private fun render(articles: List<DocExcerpt>): String = buildString {
        append("📚 توثيق رسمي (").append(articles.size).append(" صفحة):\n")
        articles.forEachIndexed { index, article ->
            append("\n[").append(index + 1).append("] ").append(article.title).append('\n')
            append("الرابط: ").append(article.url).append('\n')
            append(article.excerpt.trim()).append('\n')
        }
        append("\nاعتمد على المقاطع أعلاه، واذكر الروابط عند الاستشهاد.")
    }
}
