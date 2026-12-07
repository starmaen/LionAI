package com.lion.ai.knowledge

import com.lion.ai.web.DocsLookup
import com.lion.ai.web.WebGrounding
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * «الباحث» في Lion-1: يسأل قاعدة المعرفة المحلية أولاً؛ فإن لم تغطِّ السؤال يبحث حياً (توثيق رسمي،
 * Stack Overflow، GitHub، ويكيبيديا، MCP) بمهلة قصيرة، يخزّن ما وجد، ثم يعيد كتلة مصادر مرقّمة
 * تُحقن في تعليمات النموذج ليستند إليها ويشير لرقمها بدل التخمين.
 */
internal object LionResearch {
    private const val LIVE_TIMEOUT_MS = 6_000L
    private const val MAX_CHARS = 1_800
    private const val PER_HIT = 480

    @Volatile private var seeded = false

    /** يدرج فهرس محركات البحث ومواقع الأخبار (SourceCatalog) في القاعدة مرة لكل تشغيل؛ الإدراج مكرر-آمن. */
    internal fun seedReferences(kb: LionKb) {
        if (seeded) return
        seeded = true
        runCatching {
            com.lion.ai.web.SourceCatalog.knowledgeEntries().forEachIndexed { i, (title, text) ->
                kb.ingest("https://lion.local/ref/v${com.lion.ai.web.SourceCatalog.VERSION}/$i", title, text, "ref")
            }
        }
    }

    /** لا نحقن مقطعاً ضعيف الصلة: المقطع الهامشي يضلّل النموذج الصغير أكثر من غيابه. */
    internal fun relevant(h: KbHit): Boolean {
        val strict = h.row.kind == "exp" || h.row.kind == "lesson" || h.row.kind == "ref"
        return h.coverage >= (if (strict) 0.6 else 0.5)
    }

    fun block(question: String, allowLive: Boolean): String {
        val kb = LionKb.get() ?: return ""
        seedReferences(kb)
        if (allowLive) runCatching { packageFacts(question, kb) }
        var hits = runCatching { kb.search(question, 4) }.getOrDefault(emptyList())
        if (allowLive && !KbRank.confident(hits)) {
            val sources = runCatching {
                runBlocking { withTimeoutOrNull(LIVE_TIMEOUT_MS) { WebGrounding.search(question, deep = false) } }
            }.getOrNull().orEmpty()
            var added = 0
            for (s in sources.take(6)) {
                if (s.snippet.length >= 80 && s.url.startsWith("http")) {
                    added += runCatching { kb.ingest(s.url, s.title, s.title + ". " + s.snippet, if (s.origin == "mcp") "mcp" else "web") }.getOrDefault(0)
                }
            }
            if (added > 0 || hits.isEmpty()) hits = runCatching { kb.search(question, 4) }.getOrDefault(hits)
        }
        return render(hits.filter(::relevant))
    }

    private val PKG = Regex("(?i)\\b(npm|pip|pypi|maven)\\s+(?:install\\s+|i\\s+|add\\s+)?([@\\w./:-]{2,80})")

    /** آخر إصدار فعلي من السجل (npm/PyPI/Maven) عند ذكر حزمة: أصدق من ذاكرة النموذج وتتقادم، فتُستبدل كل مرة. */
    private fun packageFacts(question: String, kb: LionKb): Int {
        val m = PKG.find(question) ?: return 0
        val eco = m.groupValues[1].lowercase().let { if (it == "pip") "pypi" else it }
        val name = m.groupValues[2].trimEnd('.', ',', ':', '،')
        val info = DocsLookup.packageInfo(eco, name)
        if (info.length < 20 || info.startsWith("⛔") || info.startsWith("❌")) return 0
        val url = "https://lion.local/pkg/$eco/$name"
        kb.forget(url)
        return kb.ingest(url, "حزمة $name ($eco)", info, "pkg")
    }

    internal fun render(hits: List<KbHit>, maxChars: Int = MAX_CHARS): String {
        if (hits.isEmpty()) return ""
        val sb = StringBuilder(
            "\n\nمصادر من قاعدة معرفتي (استند إليها وأشر لرقم المصدر مثل [1]؛ وإن لم تكفِ فقل ذلك صراحة ولا تخترع):\n"
        )
        hits.forEachIndexed { i, h ->
            val label = h.row.host.ifBlank { "مصدر" }
            val line = "[${i + 1}] ${h.row.title.take(80)} — $label\n${h.row.text.take(PER_HIT).replace("\n", " ")}\n"
            if (sb.length + line.length > maxChars) return sb.toString()
            sb.append(line)
        }
        return sb.toString()
    }
}
