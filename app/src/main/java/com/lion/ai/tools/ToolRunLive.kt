package com.lion.ai.tools

import com.lion.ai.media.MediaLinks
import com.lion.ai.media.StreamEngine
import com.lion.ai.media.StreamKit
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * LION-LIVE-TOOLS — أدوات البث المباشر والقنوات: «شغّل مباراة»، «قنوات رياضية»، «قائمة IPTV».
 *
 * ── لماذا أدوات جديدة بدل تمرير صفحة للمشغّل ──
 * المسار القديم: يبحث الوكيل عن رابط صفحة → يُسلِّم الصفحة للمشغّل → المشغّل يحاول الاستخراج
 * بقاعدة regex واحدة → يفشل (403/iframe/سكربت مشفَّر) → تُعرض «واجهة» أو صفحة إعلانات.
 * الآن: الوكيل يستدعي [live_play] فيحلّ التطبيق البث **قبل** العرض: يستخرج بكل طبقات التعمية،
 * يؤكد أن الرابط HLS/DASH فعلاً (لا صفحة خطأ 200)، ويُعيد علامة `[[MEDIA:..]]` للرابط الحقيقي
 * مع تشخيص صريح عند الفشل بدل شاشة سوداء.
 *
 * ── IPTV بلا اشتراك ──
 * [iptv_search] يبحث في قوائم M3U العامة (iptv-org: العربية/الرياضة/الأخبار/الأفلام/سوريا)
 * ويُعيد كل قناة مع علامة تشغيل جاهزة. لا مفتاح ولا حساب ولا «سيرفر IPTV» خارجي:
 * الملفات نصية عامة تُحمَّل مرة وتُخزَّن محلياً، والقناة تُؤكَّد عند أول طلب فقط.
 */
internal suspend fun AiTools.aiRunLive(ctx: ToolContext, name: String, args: JSONObject): String? = when (name) {
    "live_play" -> livePlay(ctx, args)
    "iptv_search" -> iptvSearch(ctx, args)
    "iptv_playlist" -> iptvPlaylist(ctx, args)
    else -> null
}

/** يجلب الصفحة، يستخرج البث الحقيقي، ويؤكده ثم يعيد علامة التشغيل. */
private suspend fun livePlay(ctx: ToolContext, args: JSONObject): String {
    val raw = args.optString("url").ifBlank { args.optString("page") }.trim()
    if (raw.isEmpty()) throw IllegalArgumentException("أرسل رابط الصفحة/القناة في المعامل url.")
    val title = args.optString("title").trim()
    val budget = (args.optInt("budget_ms", 25_000)).coerceIn(5_000, 60_000)

    val resolved = StreamEngine.resolve(raw, budget.toLong())
    if (!resolved.ok) {
        val altQuery = title.ifBlank { runCatching { java.net.URI(raw).host.orEmpty().removePrefix("www.") }.getOrDefault("") }
        val alt: List<StreamKit.Channel> = if (altQuery.isBlank()) emptyList() else
            runCatching { StreamEngine.Iptv.search(FileTools.root(ctx.context), altQuery, 5) }.getOrDefault(emptyList())
        // فشل صريح: لا نعرض صفحة عشوائية ولا ندّعي نجاحاً. نعيد الرابط للمتصفح مع السبب.
        return buildString {
            appendLine("⚠️ لم أجد رابط بث مؤكداً في هذه الصفحة.")
            appendLine(resolved.diag.ifBlank { "الصفحة لم تُجلب (شبكة/حجب) أو لا تحتوي مشغّلاً." })
            if (alt.isNotEmpty()) {
                appendLine("بدائل قانونية من قوائم IPTV العامة:")
                alt.take(5).forEach { c -> appendLine("• ${c.name}: " + MediaLinks.marker(c.url)) }
            }
            appendLine("يمكن فتح الصفحة كما هي في المتصفح الداخلي (احتياط):")
            append(MediaLinks.marker(raw))
        }
    }
    return buildString {
        appendLine("🔴 بث مباشر مؤكد — ${resolved.how}")
        if (title.isNotBlank()) appendLine("العنوان: $title")
        appendLine("الرابط المؤكد: ${resolved.streamUrl.take(160)}")
        append(MediaLinks.marker(resolved.streamUrl))
        append("\n(شاشة التلفزيون: تشغيل حيّ HLS/DASH داخل التطبيق بلا إعلانات الصفحة)")
    }
}

/** بحث في قوائم القنوات العامة: يعيد كل قناة مع علامة تشغيل. */
private suspend fun iptvSearch(ctx: ToolContext, args: JSONObject): String {
    val query = args.optString("query").ifBlank { args.optString("q") }.trim()
    val category = args.optString("category").trim().lowercase()
    val limit = (args.optInt("limit", 8)).coerceIn(1, 20)
    val fresh = args.optBoolean("fresh", false)
    val verify = args.optBoolean("verify", false)
    val root = FileTools.root(ctx.context)
    val end = System.currentTimeMillis() + 25_000

    val channels = when {
        query.isNotBlank() -> StreamEngine.Iptv.search(root, query, limit, fresh)
        category in StreamEngine.Iptv.SOURCES ->
            StreamKit.findChannels(StreamEngine.Iptv.channels(root, category, fresh), "", limit * 3).ifEmpty {
                StreamEngine.Iptv.channels(root, category, fresh).take(limit * 3)
            }
        else -> emptyList()
    }
    if (channels.isEmpty()) {
        return buildString {
            appendLine("لم أجد قناة مطابقة في قوائم البث العامة الآن.")
            appendLine("الفئات المتاحة: " + StreamEngine.Iptv.SOURCES.keys.joinToString(", ") { k ->
                "$k (${StreamEngine.Iptv.LABELS[k] ?: k})"
            })
            append("أو افتح دليل القنوات للبحث اليدوي: ${StreamEngine.Iptv.webSearchUrl(query.ifBlank { "sports" })}")
        }
    }

    val picked = ArrayList<StreamKit.Channel>()
    var checked = 0
    for (c in channels) {
        if (picked.size >= limit) break
        if (System.currentTimeMillis() > end && picked.isNotEmpty()) break
        if (verify) {
            checked++
            val ok = withTimeoutOrNull(12_000) { StreamEngine.resolve(c.url, 10_000).ok } ?: false
            if (!ok) continue
        }
        picked += c
    }

    return buildString {
        appendLine("📺 قنوات وجدتها (${picked.size}${if (verify) " بعد تأكيد $checked" else ""}):")
        picked.forEachIndexed { i, c ->
            appendLine("${i + 1}. ${c.name}" + if (c.group.isNotBlank()) " — ${c.group}" else "")
            appendLine("   " + MediaLinks.marker(c.url))
        }
        appendLine(
            if (verify) "كل رابط أعلاه أُكِّد أنه يبث فعلاً الآن."
            else "الروابط من قوائم عامة حديثة؛ إن لم تعمل قناة فاستدعِ live_play على رابطها ليُجرَّب ويُستخرج البديل."
        )
    }
}

/** يبني ملف M3U من قنوات مختارة ويحفظه في مساحة العمل (يفتحه أي مشغّل خارجي). */
private suspend fun iptvPlaylist(ctx: ToolContext, args: JSONObject): String {
    if (!ctx.allowWrite) throw IllegalArgumentException("إنشاء ملف القائمة يحتاج «السماح بالكتابة» في الجلسة.")
    val query = args.optString("query").trim()
    val categories = args.optString("categories").split(',')
        .map { it.trim().lowercase() }
        .filter { it in StreamEngine.Iptv.SOURCES }
    val limit = (args.optInt("limit", 60)).coerceIn(1, 500)
    val name = args.optString("name").trim().ifBlank { "lion-playlist" }.replace(Regex("[^\\w\\-]+"), "-")
    val root = FileTools.root(ctx.context)

    val list = if (query.isNotBlank()) {
        StreamEngine.Iptv.search(root, query, limit)
    } else {
        val cats = categories.ifEmpty { listOf("arabic", "sports") }
        StreamEngine.Iptv.catalog(root, cats).take(limit)
    }
    if (list.isEmpty()) return "لم أجد قنوات لبناء القائمة (شبكة أو فئة فارغة)."

    val file = StreamEngine.Iptv.writePlaylist(root, "$name.m3u", list)
    val rel = runCatching { FileTools.relative(ctx.context, file) }.getOrDefault(file.name)
    return buildString {
        appendLine("✅ قائمة IPTV جاهزة: $rel (${list.size} قناة)")
        appendLine("تُفتح في أي مشغّل يدعم M3U/IPTV، أو شغّل قناة منها مباشرة هنا.")
        list.take(3).forEach { appendLine("• ${it.name}: " + MediaLinks.marker(it.url)) }
    }
}
