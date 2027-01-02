package com.lion.ai.tools

import com.lion.ai.agent.TextNorm
import com.lion.ai.core.TimeBox
import com.lion.ai.data.FileDelivery
import com.lion.ai.media.MediaBrowser
import com.lion.ai.media.MediaKit
import com.lion.ai.media.MediaLibrary
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaOps
import com.lion.ai.media.MediaProbe
import com.lion.ai.media.MediaRunner
import com.lion.ai.media.MediaStore
import org.json.JSONObject

/**
 * أدوات الوسائط التي يراها كل مزود (API قوي، نموذج محلي ضعيف، صفحة ويب).
 *
 * المبدأ: أداة واحدة لكل نيّة بديهية (اعرض/ابحث/نزّل/حوّل/استخرج/معلومات/مكتبة) + موجّه واحد
 * [media_do] يقبل أسماء بديهية ويعيد توزيعها على نفس الدوال التنفيذية، فلا يفقد مزود ضعيف
 * قدرة لأن اسم الأداة طويل أو غير محفوظ.
 *
 * كل نتيجة تُصاغ بالعربية وتُرفق بعلامة [[MEDIA:..]] ليفتح التطبيق شاشة التلفزيون مباشرة.
 */
internal suspend fun AiTools.aiRunMedia(ctx: ToolContext, name: String, args: JSONObject): String? = when (name) {
    "media_capabilities" -> mediaCapabilities(ctx)
    "media_library" -> mediaLibrary(ctx, args)
    "media_present" -> mediaPresent(ctx, args)
    "media_search" -> mediaSearch(ctx, args)
    "media_probe" -> mediaProbe(ctx, args)
    "media_info" -> mediaInfo(ctx, args)
    "media_fetch" -> mediaFetch(ctx, args)
    "media_download" -> mediaDownload(ctx, args)
    "media_convert" -> mediaConvert(ctx, args)
    "media_extract_audio" -> mediaExtractAudio(ctx, args)
    "image_video" -> MediaDirect.tool(ctx, args)
    "media_do" -> mediaDo(ctx, args)
    "media_translate" -> MediaTranslate.run(ctx, args)
    "media_summarize" -> MediaInsights.summarize(ctx, args)
    "media_shorts" -> MediaInsights.shorts(ctx, args)
    "media_batch" -> mediaBatch(ctx, args)
    "arabic_text" -> ArabicText.run(ctx, args)
    "media_sites" -> MediaSites.run(ctx, args)
    "video_edit" -> MediaStudio.videoEdit(ctx, args)
    "audio_edit" -> MediaStudio.audioEdit(ctx, args)
    else -> null
}

// ===== القدرات والمكتبة =====

private fun mediaCapabilities(ctx: ToolContext): String = buildString {
    val tools = AiTools.knownToolNames()
    val status = runCatching { MediaRunner.status(ctx.context) }.getOrDefault(emptyList())
    val library = runCatching { MediaStore.library(ctx.context) }.getOrDefault(emptyList())
    append("🎬 قدرات الوسائط على هذا الجهاز\n")
    append(MediaKit.promptTable(tools).trim().removePrefix("🎬 عمليات الوسائط المتاحة (media_do يقبل أي معرّف منها حقل op):").trim())
    append("\n\nالأدوات الخارجية:\n")
    status.forEach { (tool, ready, use) ->
        append("· $tool: ${if (ready) "✅ جاهزة" else "⬇️ تُثبَّت تلقائياً عند أول طلب"} — $use\n")
    }
    if (status.isEmpty()) append("· لم أستطع قراءة حالة الأدوات الآن (تُثبَّت عند أول استعمال).\n")
    append("\nمساحة العمل: media/ · العناصر المحفوظة: ${library.size}\n")
    append("الصيغة الموحّدة للعرض: [[MEDIA:رابط]] أو media_present، والمكتبة: media_library.")
    if (!ctx.allowWrite) append("\n⚠️ الكتابة غير مسموحة في هذه الجلسة: العرض والفحص يعملان، والتنزيل/التحويل سيُرفض.")
}.trim()

private fun mediaLibrary(ctx: ToolContext, args: JSONObject): String {
    val query = args.optString("query").trim()
    val kindArg = args.optString("kind").trim().lowercase()
    val limit = (args.optInt("limit", 20)).coerceIn(1, 60)
    val entries = runCatching { MediaStore.syncFromDisk(ctx.context) }.getOrDefault(emptyList())
    val kind = MediaLibrary.Kind.values().firstOrNull { it.id == kindArg }
    val filtered = MediaLibrary.smartSearch(MediaLibrary.ofKind(entries, kind), query).take(limit)
    return MediaLibrary.render(filtered).take(6000)
}

// ===== العرض =====

private fun mediaPresent(ctx: ToolContext, args: JSONObject): String {
    val raw = args.optString("url").ifBlank { args.optString("path") }.trim()
    if (raw.isEmpty()) throw IllegalArgumentException("أرسل رابطاً أو مساراً في المعامل url.")
    val title = args.optString("title").trim()

    // مسار داخل مساحة العمل؟ اعرضه كملف محلي (يُشغَّل من القرص بلا شبكة).
    if (raw.startsWith("/") || raw.startsWith("media/") || raw.startsWith("uploads/") ||
        (!raw.contains("://") && MediaLinks.extensionOf(raw).isNotBlank() && MediaLibrary.isMediaPath(raw))
    ) {
        val file = runCatching { AiTools.resolveWorkspace(ctx, raw) }.getOrNull()
        if (file != null && file.isFile) {
            val relative = runCatching { FileTools.relative(ctx.context, file) }.getOrDefault(raw)
            val info = runCatching { MediaRunner.info(ctx.context, relative) }.getOrDefault(emptyMap())
            runCatching {
                MediaStore.record(ctx.context, relative, MediaLibrary.Source.IMPORTED, note = title, details = MediaOps.describeProbe(info))
            }
            val kind = MediaLibrary.Kind.of(file.extension)
            return buildString {
                append("▶️ ${kind.icon} ${file.name} — ${MediaLibrary.humanSize(file.length())}")
                val described = MediaOps.describeProbe(info)
                if (described.isNotBlank()) append("\n$described")
                append("\n").append(MediaLinks.marker(relative))
                append("\n(شاشة التلفزيون: تكبير لملء الشاشة، تقديم، سرعة، حفظ/مشاركة)")
            }
        }
    }

    val ref = MediaLinks.classify(raw)
    if (ref == null) {
        // نص ليس رابطاً: أعد بحثاً حياً داخل المتصفح الداخلي.
        return MediaBrowser.searchMarkdown(raw, runCatching { MediaBrowser.search(raw, 6) }.getOrDefault(emptyList()))
    }
    if (ref.needsEmbed) {
        val id = MediaLinks.youtubeId(raw)
        val list = MediaLinks.playlistId(raw)
        val info = if (id.isNotBlank()) runCatching { MediaBrowser.youTubeInfo(id) }.getOrDefault(MediaBrowser.YouTubeInfo(id, "")) else null
        return buildString {
            append("▶️ يوتيوب: ").append(title.ifBlank { info?.titleOrId ?: "فيديو" })
            if (info != null && info.author.isNotBlank()) append(" — ${info.author}")
            if (ref.startSec > 0) append("\nيبدأ من ${MediaLinks.clock(ref.startSec.toLong())}")
            if (list.isNotBlank() && id.isBlank()) append("\nقائمة تشغيل: $list")
            append("\n").append(MediaLinks.marker(raw))
            append("\n(يعمل داخل شاشة التلفزيون بلا مغادرة التطبيق)")
        }
    }
    // صفحة ويب (صفحة بث مباراة/قناة/حدث): تُفتح في شاشة التلفزيون ويستخرج التطبيق البث الحقيقي
    // منها تلقائياً (HLS/DASH) ويشغّله حيّاً — لا media_download ولا متصفح أمام المستخدم.
    if (ref.kind == MediaLinks.Kind.PAGE) {
        return buildString {
            append("🔴 صفحة بث/عرض: ").append(title.ifBlank { raw.substringAfterLast('/').ifBlank { raw } })
            append("\n").append(MediaLinks.marker(raw))
            append("\n(تُفتح في شاشة التلفزيون ويستخرج التطبيق رابط البث الحقيقي منها ويشغّله حيّاً؛ " +
                "عند فشل الاستخراج تُفتح الصفحة في متصفح داخلي تلقائياً)")
        }
    }
    // رابط مباشر: افحصه أولاً حتى لا يُفتح مشغّل فارغ.
    val probe = runCatching { MediaProbe.check(raw) }.getOrDefault(MediaProbe.Result(raw, MediaProbe.Status.UNKNOWN))
    return buildString {
        append("▶️ ").append(title.ifBlank { raw.substringAfterLast('/').substringBefore('?').ifBlank { "وسيط" } })
        append("\n").append(probe.summary())
        append("\n").append(MediaLinks.marker(raw))
        if (!probe.ok) append("\nإن لم يعمل التشغيل المباشر فاستعمل media_download ثم شغّل الملف المحلي.")
    }
}

// ===== البحث =====

/** ميزانية مواقع المستخدم داخل media_search (LION-TIMEBOX): ما تأخر عنها يُترك ولا يعلّق الجواب. */
private const val MEDIA_SITES_BUDGET_MS = 5_000L

/** السقف الكلي لانتظار يوتيوب (واجهة youtubei سريعة عادةً: 1–3 ثوانٍ). */
private const val MEDIA_YT_BUDGET_MS = 14_000L

/** yt-dlp احتياط فقط ويُستعمل إن كان مثبّتاً أصلاً — لا تثبيت تلقائي داخل البحث. */
private const val MEDIA_YTDLP_BUDGET_MS = 25_000L

private suspend fun mediaSearch(ctx: ToolContext, args: JSONObject): String {
    val query = args.optString("query").trim().ifBlank { args.optString("q").trim() }
    if (query.isEmpty()) throw IllegalArgumentException("المعامل query مطلوب (اسم الأغنية/الفيلم/الفيديو).")
    val limit = (args.optInt("limit", 8)).coerceIn(1, 15)

    // منصة مسماة في الاستعلام ⇒ نتائجها وحدها.
    com.lion.ai.media.PlatformSearch.named(query)?.let { platform ->
        val topic = com.lion.ai.media.PlatformSearch.platformQuery(query).ifBlank { query }
        val found = TimeBox.await(
            TimeBox.start(emptyList<com.lion.ai.media.MediaAutoBlock.Pick>()) {
                com.lion.ai.media.PlatformSearch.search(platform, topic, false, limit)
            },
            MEDIA_YT_BUDGET_MS, emptyList()
        )
        if (found.isEmpty()) {
            return "لم تُستخرج نتائج من ${platform.label}. صفحة البحث: " +
                com.lion.ai.media.PlatformSearch.searchPage(platform, topic)
        }
        return found.joinToString("\n", "🔎 نتائج ${platform.label}:\n") { it.title + "\n" + MediaLinks.marker(it.url) }
    }

    // يوتيوب (واجهة youtubei بلا مفتاح: سريع ومضمون) ومواقع المستخدم يعملان معاً لا تباعاً.
    //
    // سبب الإصلاح (LION-TIMEBOX): كانت مواقع المستخدم تُسأل أولاً تسلسلاً بلا مهلة، ثم yt-dlp
    // عبر MediaRunner.run(..., YTDLP, 480) الذي يحاول «تثبيت» الأداة تلقائياً (دقائق، وفي كل طلب)
    // قبل أن يصل أي شيء إلى المسار السريع — فيتأخر الجواب دقائق أو لا يصل، ولا يُعرض أي يوتيوب.
    val ytJob = TimeBox.start(emptyList<MediaBrowser.SearchHit>()) { MediaBrowser.search(query, limit) }
    val siteJob = TimeBox.start(emptyList<com.lion.ai.web.WebSource>()) {
        com.lion.ai.web.SiteRegistry.sources(
            ctx.prefs, query,
            limitPerSite = 2, maxSites = 4, budgetMs = MEDIA_SITES_BUDGET_MS - 500L,
            categories = com.lion.ai.web.SearchRouter.mediaCategories(query)
        )
    }
    val end = System.currentTimeMillis() + MEDIA_YT_BUDGET_MS

    // مواقع المستخدم المفعّلة أولاً في العرض (LION-SITE-MEDIA-FIRST)، كل نتيجة بعلامة [[MEDIA:..]].
    val siteBlock = formatSiteMediaHits(
        query,
        TimeBox.await(siteJob, MEDIA_SITES_BUDGET_MS, emptyList()).distinctBy { it.url }
    )

    var hits = TimeBox.await(ytJob, TimeBox.remaining(end), emptyList())
        .map { SearchHit(it.id, it.url, it.title, it.channel, 0) }
    var source = "بحث يوتيوب مباشر"

    // احتياط: yt-dlp إن كان مثبّتاً أصلاً، بمهلة قصيرة.
    if (hits.isEmpty()) {
        val viaTool = TimeBox.await(
            TimeBox.start(emptyList<SearchHit>()) { searchViaYtDlp(ctx, query, limit) },
            MEDIA_YTDLP_BUDGET_MS,
            emptyList()
        )
        if (viaTool.isNotEmpty()) {
            hits = viaTool
            source = "yt-dlp"
        }
    }
    // IPTV بلا اشتراك (LION-LIVE): حين يطلب المستخدم قناة/بثاً رياضياً أو تلفزيونياً ولا توجد
    // نتائج من مواقع المستخدم، تُجرَّب قوائم M3U العامة (iptv-org) قبل الاعتذار — «يوتيوب وحده يعمل»
    // كان لأن لا مصدر بث حقيقي غير يوتيوب كان مربوطاً بهذا المسار.
    val liveHint = TextNorm.forMatch(query)
    val wantsLive = com.lion.ai.web.SearchRouter.plan(query).live ||
        Regex("(قناه|قناة|channels?|iptv|بث مباشر|مباشر|live)").containsMatchIn(liveHint)
    if (wantsLive) {
        val iptv = runCatching {
            com.lion.ai.media.StreamEngine.Iptv.search(FileTools.root(ctx.context), query, 4)
        }.getOrDefault(emptyList())
        if (iptv.isNotEmpty()) {
            val block = buildString {
                appendLine("📺 قنوات IPTV عامة مطابقة (بلا اشتراك) — روابط مباشرة جاهزة:")
                iptv.forEach { c ->
                    appendLine("• ${c.name}" + if (c.group.isNotBlank()) " — ${c.group}" else "")
                    appendLine("  " + MediaLinks.marker(c.url))
                }
                appendLine("استخدم live_play على رابط أي قناة لتأكيده واستخراج بديل إن لزم.")
            }
            if (hits.isEmpty()) return siteBlock + block
            return siteBlock + formatHits(query, hits.take(limit), source = source) + "\n\n" + block
        }
    }
    if (hits.isNotEmpty()) return siteBlock + formatHits(query, hits.take(limit), source = source)

    // الملاذ الأخير: بطاقة بحث حيّة تُفتح في المتصفح الداخلي.
    if (siteBlock.isNotBlank()) {
        return siteBlock + "لم أجد نتائج يوتيوب الآن؛ افتح البحث الحيّ:\n" + MediaBrowser.searchPage(query)
    }
    return buildString {
        append("🔎 لم أستطع جلب نتائج مؤكدة الآن (شبكة أو أدوات غير جاهزة).\n")
        append("افتح البحث الحيّ من هنا واختر النتيجة التي تريدها:\n")
        append(MediaBrowser.searchPage(query))
    }
}

/** بحث يوتيوب عبر yt-dlp — فقط إن كان مثبّتاً (لا تثبيت تلقائي هنا) وبمهلة قصيرة. */
private fun searchViaYtDlp(ctx: ToolContext, query: String, limit: Int): List<SearchHit> {
    if (!MediaRunner.has(ctx.context, MediaRunner.YTDLP)) return emptyList()
    val command = "yt-dlp --flat-playlist --no-warnings --dump-single-json " +
        MediaOps.quote("ytsearch$limit:$query")
    val result = MediaRunner.run(ctx.context, command, "", 20)
    return if (result.ok) parseSearchEntries(result.output) else emptyList()
}

/**
 * صياغة نتائج مواقع المستخدم في البحث عن الوسائط: عنوان + رابط + علامة [[MEDIA:..]] لكل نتيجة.
 * نقية وقابلة للاختبار بلا شبكة — الشبكة كلها داخل SiteRegistry.sources.
 */
internal fun formatSiteMediaHits(query: String, sources: List<com.lion.ai.web.WebSource>): String {
    if (sources.isEmpty()) return ""
    return buildString {
        append("📡 من مواقعك المضافة أولاً («").append(query).append("»):\n")
        sources.take(8).forEach { s ->
            append("• ").append(s.title.ifBlank { "نتيجة" }).append('\n')
                .append("  ").append(s.url).append('\n')
            if (s.snippet.isNotBlank()) append("  ").append(s.snippet.take(160)).append('\n')
            append("  ").append(MediaLinks.marker(s.url)).append('\n')
        }
        append("الصفحة تُفتح في شاشة التلفزيون، وإن كانت صفحة بث يستخرج التطبيق البث الحقيقي منها ويشغّله.\n\n")
    }
}

private data class SearchHit(val id: String, val url: String, val title: String, val channel: String, val seconds: Long)

private fun formatHits(query: String, hits: List<SearchHit>, source: String): String = buildString {
    append("🔎 نتائج «$query» ($source):\n")
    hits.forEachIndexed { index, hit ->
        append("${index + 1}. ${hit.title}")
        if (hit.channel.isNotBlank()) append(" — ${hit.channel}")
        if (hit.seconds > 0) append(" · ${MediaLinks.clock(hit.seconds)}")
        append("\n   ").append(MediaLinks.marker(hit.url)).append("\n")
    }
    append("لتشغيل الأغنية كملف صوت: media_fetch بالمعامل what=audio، وللفيديو: what=video.")
}

/** يقرأ مخرجات `yt-dlp --dump-single-json ytsearchN:` (JSON واحد بكل النتائج). */
private fun parseSearchEntries(output: String): List<SearchHit> {
    val json = output.trim().let { if (it.startsWith("{")) it else it.substringAfter('{', "").let { rest -> if (rest.isBlank()) "" else "{$rest" } }
    if (json.isBlank()) return emptyList()
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
    val entries = root.optJSONArray("entries") ?: return emptyList()
    val hits = mutableListOf<SearchHit>()
    for (i in 0 until entries.length()) {
        val item = entries.optJSONObject(i) ?: continue
        val id = item.optString("id").ifBlank { MediaLinks.youtubeId(item.optString("url")) }
        val url = item.optString("url").ifBlank { if (id.isNotBlank()) MediaLinks.watchUrl(id) else "" }
        if (url.isBlank()) continue
        hits += SearchHit(
            id = id,
            url = if (url.startsWith("http")) url else "https://www.youtube.com/watch?v=$url",
            title = item.optString("title").ifBlank { item.optString("fulltitle") }.ifBlank { "فيديو يوتيوب" },
            channel = item.optString("uploader").ifBlank { item.optString("channel") },
            seconds = item.optDouble("duration", 0.0).toLong()
        )
    }
    return hits
}

// ===== الفحص والمعلومات =====

private fun mediaProbe(ctx: ToolContext, args: JSONObject): String {
    val raw = args.optString("url").ifBlank { args.optString("path") }.trim()
    if (raw.isEmpty()) throw IllegalArgumentException("المعامل url مطلوب.")
    if (!raw.contains("://")) {
        val file = runCatching { AiTools.resolveWorkspace(ctx, raw) }.getOrNull()
            ?: throw IllegalArgumentException("ملف غير موجود: $raw")
        val probe = MediaProbe.checkFile(file, raw)
        return probe.summary() + "\nالمسار: " + runCatching { FileTools.relative(ctx.context, file) }.getOrDefault(raw)
    }
    val ref = MediaLinks.classify(raw)
    if (ref?.needsEmbed == true) {
        val id = MediaLinks.youtubeId(raw)
        val info = runCatching { MediaBrowser.youTubeInfo(id) }.getOrDefault(MediaBrowser.YouTubeInfo(id, ""))
        return buildString {
            append("✅ رابط يوتيوب صالح")
            if (info.title.isNotBlank()) append(" — ${info.title}")
            if (info.author.isNotBlank()) append(" · ${info.author}")
            append("\nيُعرض في إطار يوتيوب داخل شاشة التلفزيون (youtube-nocookie).")
            if (MediaLinks.playlistId(raw).isNotBlank()) append(" · قائمة: ${MediaLinks.playlistId(raw)}")
        }
    }
    return MediaProbe.check(raw).summary()
}

private fun mediaInfo(ctx: ToolContext, args: JSONObject): String {
    val raw = args.optString("path").ifBlank { args.optString("url") }.trim()
    if (raw.isEmpty()) throw IllegalArgumentException("المعامل path مطلوب.")
    if (raw.startsWith("http://") || raw.startsWith("https://")) {
        return mediaProbe(ctx, JSONObject().put("url", raw))
    }
    val file = runCatching { AiTools.resolveWorkspace(ctx, raw) }.getOrNull()
        ?: throw IllegalArgumentException("ملف غير موجود: $raw")
    val relative = runCatching { FileTools.relative(ctx.context, file) }.getOrDefault(raw)
    val probe = runCatching { MediaRunner.info(ctx.context, relative) }.getOrDefault(emptyMap())
    val described = MediaOps.describeProbe(probe)
    return buildString {
        append("${MediaLibrary.Kind.of(file.extension).icon} ${file.name}\n")
        append("الحجم: ${MediaLibrary.humanSize(file.length())}\n")
        append("النوع: ${MediaProbe.mimeFor(file.name)}\n")
        if (described.isNotBlank()) append("التفاصيل: $described\n") else append("(تفاصيل الترميز تحتاج ffprobe — تُثبَّت تلقائياً؛ المعلومات الأساسية أعلاه دقيقة.)\n")
        append("المسار: $relative\n")
        append("للعرض: ").append(MediaLinks.marker(relative))
    }
}

// ===== التنزيل =====

/**
 * نسخ ملف من مساحة عمل التطبيق (الخاصة) إلى ذاكرة الهاتف العامة Download/LionAI ليظهر في تطبيق الملفات والمعرض.
 * يُنفَّذ تلقائياً بعد كل تنزيل ما لم يُمرَّر save_to_device=false.
 */
private fun savedToDeviceLine(ctx: ToolContext, file: java.io.File, args: JSONObject): String {
    if (!args.optBoolean("save_to_device", true)) return ""
    val saved = runCatching { FileDelivery.saveFile(ctx.context, file) }.getOrNull()
    return if (saved != null) {
        "\n📲 حُفظ على ذاكرة الهاتف: $saved (تطبيق الملفات ← Download ← LionAI)"
    } else {
        "\n⚠️ نُزّل داخل التطبيق لكن تعذّر نسخه لذاكرة الهاتف؛ استعمل «⬇️ تنزيل» من مكتبة الوسائط أو media_do op=save_to_device."
    }
}

/** media_do op=save_to_device: ملف في المكتبة/مساحة العمل ← ذاكرة الهاتف؛ ورابط ← تنزيل ثم حفظ. */
private fun mediaSaveToDevice(ctx: ToolContext, args: JSONObject, target: String): String {
    if (target.isEmpty()) throw IllegalArgumentException("حدّد path (ملف في المكتبة) أو url (رابط).")
    if (target.startsWith("http://") || target.startsWith("https://")) {
        return mediaDownload(ctx, JSONObject(args.toString()).put("url", target).put("save_to_device", true))
    }
    if (!ctx.allowWrite) return "⚠️ الحفظ على الهاتف يحتاج السماح بالكتابة. فعّل «السماح بالكتابة» ثم أعد المحاولة."
    val file = runCatching { AiTools.resolveWorkspace(ctx, target) }.getOrNull()?.takeIf { it.isFile }
        ?: return "❌ لا يوجد ملف بهذا المسار: $target. اعرض مكتبة الوسائط بـ media_library للحصول على المسار الصحيح."
    val line = savedToDeviceLine(ctx, file, JSONObject().put("save_to_device", true)).trim()
    return "${file.name} (${MediaLibrary.humanSize(file.length())})\n$line"
}

private fun mediaDownload(ctx: ToolContext, args: JSONObject): String {
    val raw = args.optString("url").trim()
    if (raw.isEmpty()) throw IllegalArgumentException("المعامل url مطلوب.")
    if (!ctx.allowWrite) return "⚠️ التنزيل يحتاج السماح بالكتابة. فعّل «السماح بالكتابة» ثم أعد المحاولة."
    val nameArg = args.optString("name").trim()

    if (MediaLinks.classify(raw)?.needsEmbed == true) {
        // يوتيوب: مسار yt-dlp نفسه.
        return fetchYouTube(ctx, raw, if (args.optBoolean("audio_only", false)) "audio" else "video", args)
    }

    val file = runCatching { MediaRunner.download(ctx.context, raw, nameArg) }.getOrNull()
        ?: return "❌ فشل تنزيل الرابط. تحقّق من صحته أو جرّب media_probe أولاً.\n$raw"
    val relative = MediaRunner.relative(ctx.context, file)
    MediaStore.record(
        ctx.context, relative, MediaLibrary.Source.DOWNLOADED, originUrl = raw,
        note = nameArg, details = MediaLibrary.humanSize(file.length())
    )
    return buildString {
        append("✅ نُزّل: ${file.name} (${MediaLibrary.humanSize(file.length())})\n")
        append("في المكتبة: $relative")
        append(savedToDeviceLine(ctx, file, args)).append("\n")
        append("للعرض الآن: ").append(MediaLinks.marker(relative)).append("\n")
        append("وللتحويل/الضغط: media_convert بالمسار $relative")
    }
}

/** تنزيل/معلومات يوتيوب + حفظ في المكتبة. */
private fun mediaFetch(ctx: ToolContext, args: JSONObject): String {
    val raw = args.optString("url").ifBlank { args.optString("query") }.trim()
    if (raw.isEmpty()) throw IllegalArgumentException("المعامل url مطلوب (أو query للبحث ثم التنزيل).")
    val what = args.optString("what", "info").trim().lowercase()

    // اسم بدل رابط: ابحث واختر الأول.
    if (MediaLinks.classify(raw)?.needsEmbed != true) {
        if (raw.startsWith("http")) {
            if (what == "info") return mediaProbe(ctx, JSONObject().put("url", raw))
            return mediaDownload(ctx, args)
        }
        // المسار السريع أولاً (youtubei بلا مفتاح)، وyt-dlp احتياط إن كان مثبّتاً (LION-TIMEBOX).
        val first = MediaBrowser.search(raw, 1).firstOrNull()?.let { SearchHit(it.id, it.url, it.title, it.channel, 0) }
            ?: searchViaYtDlp(ctx, raw, 1).firstOrNull()
            ?: return "لم أجد «$raw». جرّب media_search لترى النتائج واختر رابطاً."
        return if (what == "info") {
            "▶️ ${first.title}\n${first.url}\n" + MediaLinks.marker(first.url) +
                "\n(للتنزيل: media_fetch بالمعامل what=audio أو video على الرابط نفسه)"
        } else {
            fetchYouTube(ctx, first.url, what, args)
        }
    }
    return fetchYouTube(ctx, raw, what, args)
}

private fun fetchYouTube(ctx: ToolContext, url: String, what: String, args: JSONObject): String {
    val id = MediaLinks.youtubeId(url)
    if (what == "info" || what == "meta") {
        val info = if (id.isNotBlank()) runCatching { MediaBrowser.youTubeInfo(id) }.getOrDefault(MediaBrowser.YouTubeInfo(id, "")) else MediaBrowser.YouTubeInfo("", "")
        return buildString {
            append("▶️ ${info.titleOrId}")
            if (info.author.isNotBlank()) append(" — ${info.author}")
            append("\n$url\n").append(MediaLinks.marker(url))
            append("\n(للتنزيل: what=audio للأغنية mp3 أو what=video للفيديو mp4)")
        }
    }
    if (!ctx.allowWrite) return "⚠️ التنزيل يحتاج السماح بالكتابة."
    val audioOnly = what == "audio" || what == "song" || what == "mp3"
    val format = args.optString("format").trim()
    val files = runCatching { MediaRunner.fetchManyWithYtDlp(ctx.context, url, audioOnly, format) }
        .getOrDefault(emptyList())
    if (files.isEmpty()) {
        return buildString {
            append("❌ تعذّر تنزيل «$url» عبر yt-dlp.\n")
            val why = MediaRunner.lastYtDlpOutput.trim()
            if (why.isNotBlank()) append("سبب الأداة: ").append(why.takeLast(700)).append("\n")
            append("إن كان السبب خطأ شبكة أو تحديث يوتيوب فأعد المحاولة؛ ولتشغيل الفيديو مباشرة في شاشة التلفزيون: media_present.\n")
            append(MediaLinks.marker(url))
        }.trim()
    }
    val sb = StringBuilder()
    if (audioOnly) sb.append("🎵 نُزّل الصوت: ") else sb.append("🎞️ نُزّل الفيديو: ")
    if (files.size > 1) sb.append("${files.size} ملفات\n") else sb.append(files.first().name).append("\n")
    files.forEach { file ->
        val relative = MediaRunner.relative(ctx.context, file)
        val info = runCatching { MediaRunner.info(ctx.context, relative) }.getOrDefault(emptyMap())
        MediaStore.record(
            ctx.context, relative, MediaLibrary.Source.DOWNLOADED,
            originUrl = url, note = if (id.isNotBlank()) "يوتيوب $id" else "", details = MediaOps.describeProbe(info)
        )
        sb.append("· ").append(file.name).append(" (").append(MediaLibrary.humanSize(file.length())).append(")\n")
        val described = MediaOps.describeProbe(info)
        if (described.isNotBlank()) sb.append("  ").append(described).append("\n")
        sb.append("  المكتبة: ").append(relative)
        sb.append(savedToDeviceLine(ctx, file, args)).append("\n")
        sb.append("  للتشغيل: ").append(MediaLinks.marker(relative)).append("\n")
    }
    return sb.toString().trim()
}

// ===== التحويل والاستخراج =====

private fun mediaConvert(ctx: ToolContext, args: JSONObject): String {
    val raw = args.optString("path").ifBlank { args.optString("url") }.trim()
    if (raw.isEmpty()) throw IllegalArgumentException("المعامل path مطلوب (ملف داخل مساحة العمل).")
    if (!ctx.allowWrite) return "⚠️ التحويل يحتاج السماح بالكتابة."
    val format = args.optString("format").trim().ifBlank { "mp4" }
    val maxSide = args.optInt("max_side", 0).coerceIn(0, 4320)
    val bitrate = args.optString("bitrate").trim()
    val startMs = args.optLong("start_ms", 0L).coerceAtLeast(0)
    val endMs = args.optLong("end_ms", 0L).coerceAtLeast(0)
    val mute = args.optBoolean("mute", false)

    if (raw.startsWith("http://") || raw.startsWith("https://")) {
        return "النزيل أولاً إلى مساحة العمل ثم التحويل:\n" + mediaDownload(ctx, args)
    }
    val input = runCatching { AiTools.resolveWorkspace(ctx, raw) }.getOrNull()
        ?: return "❌ الملف غير موجود: $raw"
    if (!input.isFile) return "❌ ليس ملفاً: $raw"

    val ext = MediaOps.extensionFor(format, "mp4")
    val base = input.nameWithoutExtension + if (startMs > 0 || endMs > 0) "-trim" else "-$ext"
    val output = MediaRunner.uniqueOutput(ctx.context, base, ext)
    val command = if (MediaOps.isAudioFormat(ext) && MediaOps.isAudioFormat(input.extension)) {
        MediaOps.extractAudioCommandClean(input.absolutePath, output.absolutePath, ext, MediaOps.normalizeBitrate(bitrate))
    } else {
        MediaOps.convertCommand(
            input.absolutePath, output.absolutePath, ext,
            maxSide = maxSide, bitrate = bitrate, startMs = startMs, endMs = endMs, mute = mute
        )
    }
    val result = MediaRunner.run(ctx.context, command, MediaRunner.FFMPEG, 900)
    if (!result.ok || !MediaRunner.verifyOutput(output)) {
        return buildString {
            append("❌ فشل التحويل.\n")
            append(result.output.takeLast(1200)).append("\n")
            if (MediaOps.looksMissingTool(result.output, "ffmpeg")) append(MediaOps.missingToolHint("ffmpeg"))
            append("toolchain_install {\"package\":\"ffmpeg\"}")
        }
    }
    val relative = MediaRunner.relative(ctx.context, output)
    MediaStore.record(
        ctx.context, relative, MediaLibrary.Source.EDITED, originUrl = raw,
        note = "تحويل إلى $ext" +
            (if (maxSide > 0) " · أقصى ضلع $maxSide" else "") +
            (if (mute) " · بلا صوت" else ""),
        details = MediaLibrary.humanSize(output.length())
    )
    return buildString {
        append("✅ حُوّل إلى $ext: ${output.name} (").append(MediaLibrary.humanSize(output.length())).append(")\n")
        append("الأصل لم يتغيّر: $raw\n")
        append("النتيجة في المكتبة: $relative\n")
        append("للتشغيل: ").append(MediaLinks.marker(relative))
    }
}

private fun mediaExtractAudio(ctx: ToolContext, args: JSONObject): String {
    val raw = args.optString("path").ifBlank { args.optString("url") }.trim()
    if (raw.isEmpty()) throw IllegalArgumentException("المعامل path مطلوب (فيديو داخل مساحة العمل).")
    val format = MediaOps.extensionFor(args.optString("format").trim().ifBlank { "mp3" }, "mp3")
    if (MediaOps.isAudioFormat(raw.substringAfterLast('.', ""))) {
        return "الملف صوتي أصلاً: $raw\n" + MediaLinks.marker(raw)
    }
    // بلا ffmpeg: مرمّزات الجهاز تخرج m4a.
    if (format == "m4a" || !MediaRunner.has(ctx.context, MediaRunner.FFMPEG)) {
        return MediaDirect.extractAudio(ctx, raw)
    }
    return mediaConvert(
        ctx,
        JSONObject()
            .put("path", raw)
            .put("format", format)
            .put("bitrate", MediaOps.normalizeBitrate(args.optString("bitrate").trim()))
    )
}

// ===== الموجّه الموحّد =====

/**
 * media_do: يقبل أسماء بديهية (play/download/song/search/info/compress…) ويعيد التوزيع على نفس
 * الدوال أعلاه. هذا ما يجعل القدرات متساوية للمزود الضعيف الذي لا يحفظ أسماء طويلة.
 */
private suspend fun mediaDo(ctx: ToolContext, args: JSONObject): String {
    val opRaw = args.optString("op").ifBlank { args.optString("action") }.trim()
    if (opRaw.isEmpty()) {
        return buildString {
            append("حدّد op. المتاح:\n")
            append(MediaKit.Op.values().joinToString("\n") { "· ${it.id} — ${it.label}" })
            append("\n\u2028مثال: {\"op\":\"extract_audio\",\"path\":\"uploads/clip.mp4\"}")
        }
    }
    val target = args.optString("url").ifBlank { args.optString("path") }.ifBlank { args.optString("query") }.trim()
    val alias = opRaw.lowercase().replace('-', '_').replace(' ', '_')

    fun with(field: String, value: String): JSONObject = JSONObject(args.toString()).put(field, value)

    val op = MediaKit.op(alias)
    if (op != null) {
        return when (op) {
            MediaKit.Op.PRESENT -> mediaPresent(ctx, with("url", target))
            MediaKit.Op.SEARCH -> mediaSearch(ctx, with("query", target))
            MediaKit.Op.FETCH_YOUTUBE -> mediaFetch(ctx, with("url", target).put("what", "info"))
            MediaKit.Op.DOWNLOAD_VIDEO -> mediaFetch(ctx, with("url", target).put("what", "video"))
            MediaKit.Op.DOWNLOAD_AUDIO -> mediaFetch(ctx, with("url", target).put("what", "audio"))
            MediaKit.Op.EXTRACT_AUDIO -> mediaExtractAudio(ctx, with("path", target))
            MediaKit.Op.CONVERT_VIDEO, MediaKit.Op.CONVERT_AUDIO, MediaKit.Op.TRIM ->
                mediaConvert(ctx, with("path", target))
            MediaKit.Op.INFO -> if (target.startsWith("http")) mediaProbe(ctx, with("url", target)) else mediaInfo(ctx, with("path", target))
            MediaKit.Op.LIBRARY -> mediaLibrary(ctx, args)
            MediaKit.Op.CAPABILITIES -> mediaCapabilities(ctx)
            MediaKit.Op.GENERATE_IMAGE, MediaKit.Op.EDIT_IMAGE, MediaKit.Op.READ_IMAGE, MediaKit.Op.READ_VIDEO,
            MediaKit.Op.EDIT_VIDEO, MediaKit.Op.EDIT_AUDIO ->
                "هذه العملية أداة مستقلة: استعمل " + (MediaKit.toolFor(op, AiTools.knownToolNames()) ?: op.id) + " مباشرة (نفس المعاملات: path/prompt)."
            MediaKit.Op.TEXT_ART -> ArabicText.run(ctx, args)
            MediaKit.Op.MEDIA_SOURCES -> MediaSites.run(ctx, args)
            MediaKit.Op.ROUTE -> "استعمل معرّفاً محدّداً بدل do: مثلاً present أو download_audio."
        }
    }

    // أسماء بديهية إضافية (عربية وإنجليزية) تُوزَّع على نفس الدوال.
    return when (alias) {
        "play", "show", "watch", "open", "tv", "present", "اعرض", "شغل", "شغّل" -> mediaPresent(ctx, with("url", target))
        "search", "find", "بحث", "ابحث", "search_youtube" -> mediaSearch(ctx, with("query", target))
        "save_to_device", "to_phone", "export", "احفظ_في_الهاتف", "حفظ_في_الهاتف" -> mediaSaveToDevice(ctx, args, target)
        "download", "save", "نزل", "نزّل", "تحميل" ->
            if (target.startsWith("http")) mediaDownload(ctx, with("url", target)) else mediaSaveToDevice(ctx, args, target)
        "song", "music", "mp3", "audio", "اغنية", "أغنية", "صوت", "music_download" ->
            mediaFetch(ctx, with("url", target).put("what", "audio"))
        "video", "film", "movie", "فيديو", "فيلم" -> mediaFetch(ctx, with("url", target).put("what", "video"))
        "info", "meta", "معلومات", "بيانات" ->
            if (target.startsWith("http")) mediaProbe(ctx, with("url", target)) else mediaInfo(ctx, with("path", target))
        "compress", "reduce", "resize", "convert", "encode", "ضغط", "حول", "حوّل", "صغر" -> mediaConvert(ctx, with("path", target))
        "trim", "cut", "قص", "اقتطع" -> mediaConvert(ctx, with("path", target))
        "extract", "extract_audio", "audio_from_video", "استخرج", "استخراج" -> mediaExtractAudio(ctx, with("path", target))
        "edit_video", "video_edit", "montage", "مونتاج", "دمج_فيديو", "دمج_مقاطع" -> MediaStudio.videoEdit(ctx, args)
        "edit_audio", "audio_edit", "مزج", "مزج_الصوت", "دمج_صوت" -> MediaStudio.audioEdit(ctx, args)
        "list", "library", "مكتبة", "المكتبة" -> mediaLibrary(ctx, args)
        "capabilities", "help", "قدرات", "مساعدة" -> mediaCapabilities(ctx)
        else -> buildString {
            append("لم أعرف العملية «$opRaw». المتاح:\n")
            append(MediaKit.Op.values().joinToString("\n") { "· ${it.id} — ${it.label}" })
        }
    }
}

// ===== تنزيل دفعة واحدة من يوتيوب وتنظيمها =====

/**
 * media_batch: ينزّل عدة روابط (أو قائمة تشغيل يوتيوب) في طلب واحد إلى مجلد منظم
 * media/batch-... داخل المكتبة، ويسجل كل ملف ويبني قائمة تشغيل M3U للدفعة عند الطلب.
 */
private fun mediaBatch(ctx: ToolContext, args: JSONObject): String {
    if (!ctx.allowWrite) return "⚠️ التنزيل يحتاج السماح بالكتابة. فعّل «السماح بالكتابة» ثم أعد المحاولة."
    val urls = ArrayList<String>()
    args.optString("url").trim().takeIf { it.isNotEmpty() }?.let { urls.add(it) }
    args.optJSONArray("urls")?.let { arr ->
        for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { urls.add(it) }
    }
    val distinct = urls.distinct()
    require(distinct.isNotEmpty()) { "حدّد urls: قائمة روابط (أو url واحداً). يمكن أن يكون الرابط قائمة تشغيل يوتيوب." }
    val limit = args.optInt("limit", 10).coerceIn(1, 20)
    val what = args.optString("what", "audio").trim().lowercase()
    val audioOnly = what != "video" && what != "mp4" && what != "فيديو"
    val format = args.optString("format").trim()
    val folderArg = args.optString("folder").trim()
    val folder = MediaOps.safeName(
        folderArg.ifBlank {
            "batch-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        },
        "batch"
    )
    val subdir = "media/$folder"
    val allowPlaylist = args.optBoolean("playlist", true)
    val saveDevice = args.optBoolean("save_to_device", false)
    val withPlaylist = args.optBoolean("m3u", true)
    val lines = ArrayList<String>()
    val playlistLines = ArrayList<String>()
    var okCount = 0

    distinct.take(limit).forEach { raw ->
        if (okCount >= limit) return@forEach
        val isYouTube = MediaLinks.classify(raw)?.needsEmbed == true || raw.contains("youtube.com") || raw.contains("youtu.be")
        val files = if (isYouTube) {
            val playlistUrl = allowPlaylist && (raw.contains("list=") || raw.contains("/playlist") || raw.contains("/channel/") || raw.contains("/@"))
            runCatching {
                MediaRunner.fetchManyWithYtDlp(ctx.context, raw, audioOnly, format, subdir, playlistUrl, limit - okCount)
            }.getOrDefault(emptyList())
        } else {
            runCatching { MediaRunner.download(ctx.context, raw) }.getOrNull()?.let { listOf(it) }.orEmpty()
        }
        if (files.isEmpty()) {
            lines += "❌ تعذّر تنزيل: $raw"
            return@forEach
        }
        files.forEach { file ->
            val relative = MediaRunner.relative(ctx.context, file)
            MediaStore.record(
                ctx.context, relative, MediaLibrary.Source.DOWNLOADED, originUrl = raw,
                note = "دفعة: $folder", details = MediaLibrary.humanSize(file.length())
            )
            if (audioOnly) playlistLines += "#EXTINF:-1,${file.nameWithoutExtension}\n${file.absolutePath}"
            val dev = if (saveDevice) savedToDeviceLine(ctx, file, JSONObject().put("save_to_device", true)).trim() else ""
            lines += buildString {
                append("✅ ").append(file.name).append(" (").append(MediaLibrary.humanSize(file.length())).append(")\n")
                append("   المسار: ").append(relative).append("\n")
                append("   ").append(MediaLinks.marker(relative))
                if (dev.isNotBlank()) append("\n   ").append(dev)
            }
            okCount++
        }
    }

    val out = StringBuilder()
    out.append("📦 دفعة التنزيل: $okCount ملفاً في $subdir\n\n")
    out.append(lines.joinToString("\n\n"))
    if (okCount == 0) {
        out.append("\n\nتأكد من الروابط وأن yt-dlp مثبت، أو نزّل الروابط فرادى عبر media_fetch.")
        return out.toString().trim()
    }
    if (withPlaylist && playlistLines.isNotEmpty()) {
        val dir = java.io.File(FileTools.root(ctx.context), subdir).apply { mkdirs() }
        val m3u = java.io.File(dir, "playlist.m3u")
        m3u.writeText("#EXTM3U\n" + playlistLines.joinToString("\n") + "\n")
        val rel = MediaRunner.relative(ctx.context, m3u)
        MediaStore.record(ctx.context, rel, MediaLibrary.Source.EDITED, note = "قائمة تشغيل الدفعة: $folder")
        out.append("\n\n🎵 قائمة تشغيل الدفعة: $rel\n   ").append(MediaLinks.marker(rel))
    }
    out.append("\n\n📂 المكتبة: media_library مع query لوصف الدفعة أو نوعها.")
    return out.toString().trim()
}
