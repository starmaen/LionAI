package com.lion.ai.media

import android.content.Context
import com.lion.ai.tools.FileTools
import java.io.File

/**
 * تخزين المكتبة وإعدادات المشغّل في SharedPreferences (بلا قاعدة بيانات ولا صلاحيات).
 *
 * ويحلّ مشكلة الحقيقة الواحدة: المكتبة تُبنى من الـprefs، لكن ما يُضاف من مجلد media/ يدوياً
 * (أو من نسخة قديمة) يُدمج تلقائياً عبر [syncFromDisk]، فلا تختفي ملفات المستخدم.
 */
object MediaStore {

    private const val PREFS = "lion_media"
    private const val KEY_LIBRARY = "library_v1"
    private const val KEY_LAST_URL = "last_url"
    private const val KEY_LAST_POS = "last_pos"
    private const val KEY_LAST_AT = "last_at"
    private const val KEY_SET_MUTED = "set_muted"
    private const val KEY_SET_SPEED = "set_speed"
    private const val KEY_SET_RESUME = "set_resume"
    private const val KEY_SET_AUTOPLAY = "set_autoplay"

    fun prefsOf(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ← قاعدة قائمة على SharedPreferences: كل ما يكتبه المستخدم أو الأداة يبقى بعد إعادة التشغيل.
    fun library(context: Context): List<MediaLibrary.Entry> =
        MediaLibrary.parse(prefsOf(context).getString(KEY_LIBRARY, "").orEmpty())

    fun save(context: Context, entries: List<MediaLibrary.Entry>) {
        prefsOf(context).edit().putString(KEY_LIBRARY, MediaLibrary.serialize(entries)).apply()
    }

    /** يسجّل وسيطاً (أو يحدّث بياناته) ويضعه أول القائمة. */
    fun record(
        context: Context,
        path: String,
        source: MediaLibrary.Source,
        originUrl: String = "",
        note: String = "",
        details: String = ""
    ): MediaLibrary.Entry {
        val file = runCatching { FileTools.file(context, path) }.getOrNull()
        val entry = MediaLibrary.entry(
            path = path,
            source = source,
            bytes = file?.length() ?: 0L,
            originUrl = originUrl,
            note = note,
            details = details,
            createdAt = System.currentTimeMillis()
        )
        save(context, MediaLibrary.add(library(context), entry).take(300))
        return entry
    }

    fun recordMany(context: Context, paths: List<String>, source: MediaLibrary.Source, note: String = "") {
        var entries = library(context)
        paths.take(40).forEach { path ->
            val file = runCatching { FileTools.file(context, path) }.getOrNull()
            if (file != null && file.exists()) {
                entries = MediaLibrary.add(entries, MediaLibrary.entry(path, source, file.length(), note = note))
            }
        }
        save(context, entries.take(300))
    }

    fun remove(context: Context, path: String, deleteFile: Boolean = false) {
        save(context, MediaLibrary.remove(library(context), path))
        if (deleteFile) runCatching { FileTools.file(context, path).delete() }
    }

    /**
     * يدمج ملفات media/ الموجودة فعلاً على القرص مع السجل (بلا تكرار) — مصدر حقيقة واحد.
     */
    fun syncFromDisk(context: Context): List<MediaLibrary.Entry> {
        val stored = library(context)
        val onDisk = runCatching { MediaRunner.outputDir(context).listFiles() }.getOrNull().orEmpty()
        if (onDisk.isEmpty()) return stored
        val known = stored.map { it.path }.toSet()
        var merged = stored
        onDisk.filter { it.isFile && it.length() > 0 }.sortedByDescending { it.lastModified() }.forEach { file ->
            val relative = MediaRunner.relative(context, file)
            if (relative !in known) {
                merged = MediaLibrary.add(
                    merged,
                    MediaLibrary.entry(relative, MediaLibrary.Source.IMPORTED, file.length(), createdAt = file.lastModified())
                )
            }
        }
        if (merged.size != stored.size) save(context, merged.take(300))
        return merged
    }

    // ===== إعدادات المشغّل =====

    data class PlayerSettings(val muted: Boolean, val speed: Float, val resume: Boolean, val autoPlay: Boolean)

    fun playerSettings(context: Context): PlayerSettings {
        val p = prefsOf(context)
        return PlayerSettings(
            muted = p.getBoolean(KEY_SET_MUTED, false),
            speed = p.getFloat(KEY_SET_SPEED, 1f).takeIf { it in 0.5f..2f } ?: 1f,
            resume = p.getBoolean(KEY_SET_RESUME, true),
            autoPlay = p.getBoolean(KEY_SET_AUTOPLAY, true)
        )
    }

    fun savePlayerSettings(context: Context, settings: PlayerSettings) {
        prefsOf(context).edit()
            .putBoolean(KEY_SET_MUTED, settings.muted)
            .putFloat(KEY_SET_SPEED, settings.speed)
            .putBoolean(KEY_SET_RESUME, settings.resume)
            .putBoolean(KEY_SET_AUTOPLAY, settings.autoPlay)
            .apply()
    }

    data class LastPlayed(val url: String, val positionMs: Long, val at: Long)

    fun lastPlayed(context: Context): LastPlayed {
        val p = prefsOf(context)
        return LastPlayed(
            url = p.getString(KEY_LAST_URL, "").orEmpty(),
            positionMs = p.getLong(KEY_LAST_POS, 0L),
            at = p.getLong(KEY_LAST_AT, 0L)
        )
    }

    /** يذكّر موضع المستخدم ليسهل الاستئناف من حيث توقّف. */
    fun rememberPosition(context: Context, url: String, positionMs: Long) {
        if (url.isBlank()) return
        prefsOf(context).edit()
            .putString(KEY_LAST_URL, url)
            .putLong(KEY_LAST_POS, positionMs)
            .putLong(KEY_LAST_AT, System.currentTimeMillis())
            .apply()
    }

    /** مسار مطلق لملف داخل مساحة العمل (أو null). */
    fun absoluteFile(context: Context, path: String): File? =
        runCatching { FileTools.file(context, path) }.getOrNull()?.takeIf { it.exists() }
}
