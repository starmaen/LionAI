package com.lion.ai.media

/**
 * مكتبة الوسائط: سجل ما نزّله/ولّده/حوّله المستخدم، مع نوعه ومصدره وعنوانه الأصلي.
 *
 * الفكرة: الوسائط المهمة في التطبيق كانت تعيش في مسار أو في الدردشة فقط. المكتبة تجعلها
 * قابلة للبحث والتصفية والتشغيل لاحقاً — وهي بلا أندرويد (نص/منطق فقط) لتُختبر على JVM.
 */
object MediaLibrary {

    enum class Source(val id: String, val label: String, val icon: String) {
        DOWNLOADED("downloaded", "منزَّل", "⬇️"),
        GENERATED("generated", "مولَّد", "✨"),
        EDITED("edited", "معدَّل", "✂️"),
        IMPORTED("imported", "مستورد", "📥"),
        RECORDED("recorded", "مسجَّل", "🎙️");

        companion object {
            fun of(id: String): Source = values().firstOrNull { it.id == id.trim() } ?: IMPORTED
        }
    }

    enum class Kind(val id: String, val label: String, val icon: String) {
        IMAGE("image", "صور", "🖼️"),
        VIDEO("video", "فيديو", "🎞️"),
        AUDIO("audio", "صوت", "🎵"),
        PDF("pdf", "PDF", "📄"),
        OTHER("other", "أخرى", "📦");

        companion object {
            fun ofId(id: String): Kind = values().firstOrNull { it.id == id.trim().lowercase() } ?: OTHER

            fun of(extension: String): Kind {
                val ext = extension.trim().lowercase().removePrefix(".")
                return when (ext) {
                    in MediaLinks.IMAGE_EXT -> IMAGE
                    in MediaLinks.VIDEO_EXT -> VIDEO
                    in MediaLinks.AUDIO_EXT -> AUDIO
                    "pdf" -> PDF
                    "" -> OTHER
                    else -> OTHER
                }
            }
        }
    }

    data class Entry(
        val path: String,
        val name: String,
        val kind: Kind,
        val source: Source,
        val bytes: Long = 0L,
        /** رابط المصدر (يوتيوب أو الرابط المنزَّل منه) ليعاد فتحه لاحقاً. */
        val originUrl: String = "",
        /** عنوان الفيديو أو وصف التعديل. */
        val note: String = "",
        /** مدة/أبعاد: "3:41 · 1920×1080". */
        val details: String = "",
        val createdAt: Long = 0L
    ) {
        val extension: String get() = name.substringAfterLast('.', "").lowercase()
        val kindOf: Kind get() = if (kind == Kind.OTHER) Kind.of(extension) else kind
    }

    fun entry(path: String, source: Source, bytes: Long = 0, originUrl: String = "", note: String = "", details: String = "", createdAt: Long = 0): Entry {
        val clean = path.trim().trimStart('/')
        val name = clean.substringAfterLast('/')
        val kind = Kind.of(name.substringAfterLast('.', ""))
        return Entry(
            path = clean,
            name = name.ifBlank { clean },
            kind = kind,
            source = source,
            bytes = bytes,
            originUrl = originUrl,
            note = note.take(160),
            details = details.take(80),
            createdAt = createdAt
        )
    }

    /** الأحدث أولاً، وبلا تكرار لنفس المسار. */
    fun add(entries: List<Entry>, entry: Entry): List<Entry> {
        val rest = entries.filterNot { it.path == entry.path }
        return (listOf(entry) + rest).take(500)
    }

    fun remove(entries: List<Entry>, path: String): List<Entry> = entries.filterNot { it.path == path }

    fun ofKind(entries: List<Entry>, kind: Kind?): List<Entry> =
        if (kind == null) entries else entries.filter { it.kindOf == kind }

    /** بحث بالاسم أو المصدر. النص الفارغ يرجع كل شيء. */
    fun search(entries: List<Entry>, query: String): List<Entry> {
        val q = query.trim()
        if (q.isEmpty()) return entries
        return entries.filter { entry ->
            entry.name.contains(q, ignoreCase = true) ||
                entry.originUrl.contains(q, ignoreCase = true) ||
                entry.note.contains(q, ignoreCase = true)
        }
    }

    // ===== البحث الذكي: تطبيع عربي + مرادفات + ترتيب حسب الصلة =====

    private val DIACRITICS = Regex("[\\u064B-\\u065F\\u0670\\u0640]")
    private val NON_WORD = Regex("[^\\p{L}\\p{Nd}]+")

    /** تطبيع نص للبحث: حروف صغيرة، بلا تشكيل، توحيد الألف/الياء/التاء المربوطة. نقي. */
    internal fun fold(text: String): String = text.lowercase()
        .replace(DIACRITICS, "")
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
        .replace('ى', 'ي').replace('ة', 'ه').replace('ؤ', 'و').replace('ئ', 'ي')
        .replace(NON_WORD, " ")
        .trim()

    private val SYNONYM_GROUPS: List<Set<String>> = listOf(
        setOf("اغنيه", "اغاني", "موسيقى", "موسيقي", "صوت", "صوتي", "song", "songs", "music", "audio", "mp3"),
        setOf("فيديو", "فيديوهات", "مقطع", "مقاطع", "فيلم", "افلام", "video", "videos", "movie", "clip", "mp4"),
        setOf("صوره", "صور", "image", "images", "photo", "picture", "png", "jpg"),
        setOf("مستند", "ملف", "pdf", "document"),
        setOf("يوتيوب", "youtube", "منزل", "تنزيل", "تحميل", "downloaded", "download"),
        setOf("مولد", "توليد", "generated", "generate", "ai"),
        setOf("معدل", "تعديل", "edited", "edit"),
        setOf("مترجم", "ترجمه", "translated", "translate")
    ).map { group -> group.map { fold(it) }.toSet() }.toList()

    /** كل صيغ الكلمة للبحث: الكلمة نفسها + بلا «ال» + مرادفاتها. */
    internal fun variants(token: String): Set<String> {
        val out = LinkedHashSet<String>()
        out.add(token)
        if (token.startsWith("ال") && token.length > 3) out.add(token.drop(2))
        val group = SYNONYM_GROUPS.firstOrNull { token in it } ?: return out
        out.addAll(group)
        return out
    }

    /**
     * بحث ذكي داخلي: يفهم الوصف والمرادفات واللغة العربية المبسطة (مثل «أغنية فيروز»
     * تطابق ملفاً ملاحظته «فيروز» ونوعه صوت)، ويرتّب النتائج حسب قوة التطابق.
     */
    fun smartSearch(entries: List<Entry>, query: String): List<Entry> {
        val q = query.trim()
        if (q.isEmpty()) return entries
        val tokens = fold(q).split(' ').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return entries
        val ranked = entries.mapIndexedNotNull { index, entry ->
            val name = fold(entry.name)
            val hay = fold(
                listOf(entry.name, entry.path, entry.note, entry.details, entry.originUrl,
                    entry.kind.label, entry.kind.id, entry.source.label, entry.source.id).joinToString(" ")
            )
            var score = 0
            var all = true
            for (raw in tokens) {
                var best = 0
                for (v in variants(raw)) {
                    if (v.isBlank()) continue
                    if (name.contains(v)) best = maxOf(best, 6)
                    else if (hay.contains(v)) best = maxOf(best, 3)
                }
                if (best == 0) { all = false; break }
                score += best
            }
            if (!all) null else Triple(entry, score, index)
        }
        return ranked.sortedWith(compareByDescending<Triple<Entry, Int, Int>> { it.second }.thenBy { it.third }).map { it.first }
    }

    fun humanSize(bytes: Long): String = when {
        bytes >= 1_073_741_824 -> "%.1f GB".format(bytes / 1_073_741_824.0)
        bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
        bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

    /** تمثيل نصي بسيط للجلسات والاختبارات: سطر لكل عنصر. */
    fun serialize(entries: List<Entry>): String = entries.joinToString("\n") { entry ->
        listOf(
            entry.path,
            entry.name,
            entry.kind.id,
            entry.source.id,
            entry.bytes.toString(),
            entry.originUrl,
            entry.createdAt.toString(),
            entry.note,
            entry.details
        ).joinToString("\u0001") { it.replace("\n", " ") }
    }

    fun parse(text: String): List<Entry> {
        if (text.isBlank()) return emptyList()
        return text.lineSequence().mapNotNull { line ->
            val parts = line.split('\u0001')
            if (parts.size < 5) return@mapNotNull null
            val path = parts[0]
            if (path.isBlank()) return@mapNotNull null
            entry(
                path = path,
                source = Source.of(parts[3]),
                bytes = parts[4].toLongOrNull() ?: 0L,
                originUrl = parts.getOrNull(5).orEmpty(),
                note = parts.getOrNull(7).orEmpty(),
                details = parts.getOrNull(8).orEmpty(),
                createdAt = parts.getOrNull(6)?.toLongOrNull() ?: 0L
            ).copy(name = parts[1].ifBlank { path.substringAfterLast('/') }, kind = Kind.ofId(parts[2]))
        }.toList()
    }

    /** سطور نصية للمزود (ضعيف أو قوي) عن أحدث ما عنده. */
    fun render(entries: List<Entry>, limit: Int = 12): String = buildString {
        if (entries.isEmpty()) {
            append("📂 المكتبة فارغة. نزّل أو ولّد أو حوّل وسيطاً فسيظهر هنا.")
        } else {
            append("📂 مكتبة الوسائط (${entries.size}) أضف [[MEDIA:..]] أو استخدم media_present لعرض أي عنصر:\n")
            entries.take(limit).forEachIndexed { index, entry ->
                append("${index + 1}. ${entry.kindOf.icon} ${entry.name} — ${entry.source.icon} ${entry.source.label} · ${humanSize(entry.bytes)}")
                if (entry.details.isNotBlank()) append(" · ${entry.details}")
                if (entry.note.isNotBlank()) append(" · ${entry.note}")
                append("\n   المسار: ${entry.path}\n")
            }
        }
    }

    /** كتلة سياق مختصرة تُضاف لتعليمات المزود حتى يعرف ما لديه بلا استدعاء أداة. */
    fun contextBlock(entries: List<Entry>, limit: Int = 5): String = buildString {
        if (entries.isEmpty()) return@buildString
        append("\n\nمكتبة المستخدم الحالية: ")
        append(entries.take(limit).joinToString(" · ") { "${it.name} (${it.kindOf.id})" })
        append(" — للعرض: [[MEDIA:").append(entries.first().path).append("]]")
    }

    /** هل المسار داخل مجلد media/ (أو امتداده وسائط)؟ */
    fun isMediaPath(path: String): Boolean {
        val p = path.trim().trimStart('/')
        if (p.startsWith("media/")) return true
        return Kind.of(p.substringAfterLast('.', "")) != Kind.OTHER
    }
}
