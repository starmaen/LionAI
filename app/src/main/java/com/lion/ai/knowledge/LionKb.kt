package com.lion.ai.knowledge

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.lion.ai.core.LionKnowledge
import com.lion.ai.data.ContextHolder
import com.lion.ai.providers.LionText
import java.net.URL
import java.security.MessageDigest

/** مقطع معرفة مخزَّن. */
internal data class KbRow(
    val id: Long,
    val url: String,
    val title: String,
    val kind: String,
    val host: String,
    val at: Long,
    val text: String
)

internal data class KbHit(val row: KbRow, val score: Double, val coverage: Double)

/**
 * ترتيب نقي (بلا أندرويد) لمرشّحي قاعدة المعرفة: BM25 على المرشّحين + ثقة المصدر + حداثة + عنوان.
 * منفصل عن SQLite ليُختبر على JVM.
 */
internal object KbRank {
    private const val K1 = 1.2
    private const val B = 0.75
    private const val DAY_MS = 86_400_000L

    private val OFFICIAL = setOf(
        "developer.android.com", "kotlinlang.org", "docs.gradle.org", "developer.mozilla.org",
        "docs.python.org", "nodejs.org", "react.dev", "docs.github.com", "huggingface.co",
        "docs.oracle.com", "learn.microsoft.com", "wikipedia.org"
    )

    /** جذر خفيف: يزيل «ال» التعريف حتى يتطابق «البرمجة» مع «برمجة». */
    fun stem(word: String): String = if (word.length > 4 && word.startsWith("ال")) word.drop(2) else word

    fun tokens(text: String): List<String> = LionText.words(text).map(::stem)

    fun terms(query: String): List<String> = LionKnowledge.keywords(query).map(::stem).distinct().take(10)

    fun trust(host: String): Double {
        val h = host.lowercase().removePrefix("www.")
        return when {
            OFFICIAL.any { h == it || h.endsWith(".$it") } -> 1.0
            h.endsWith("stackoverflow.com") || h.endsWith("github.com") || h.endsWith("githubusercontent.com") -> 0.75
            h == "lion.local" -> 0.6   // تجاربك ودروسك: دون التوثيق الرسمي وفوق المصادر العشوائية
            h.isBlank() -> 0.4
            else -> 0.5
        }
    }

    fun chunk(text: String, size: Int = 700): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        fun flush() {
            val s = cur.toString().trim()
            if (s.length >= 60) out += s
            cur.clear()
        }
        for (raw in text.lines()) {
            var line = raw.trim()
            if (line.isEmpty()) continue
            while (line.length > size) {
                val at = line.lastIndexOf(' ', size).let { if (it < size / 2) size else it }
                if (cur.isNotEmpty()) flush()
                val piece = line.take(at).trim()
                if (piece.length >= 60) out += piece
                line = line.drop(at).trim()
            }
            if (cur.length + line.length + 1 > size && cur.isNotEmpty()) flush()
            cur.append(line).append(' ')
        }
        flush()
        return out
    }

    fun rank(query: String, rows: List<KbRow>, k: Int, nowMs: Long): List<KbHit> {
        val q = terms(query)
        if (q.isEmpty() || rows.isEmpty()) return emptyList()
        val docs = rows.map { r ->
            val toks = tokens(r.title + " " + r.text)
            Triple(r, toks.groupingBy { it }.eachCount(), toks.size)
        }
        val n = docs.size
        val avg = docs.map { it.third }.average().coerceAtLeast(1.0)
        val df = q.associateWith { t -> docs.count { t in it.second } }
        val need = if (q.size >= 3) 2 else 1
        val hits = docs.mapNotNull { (r, tf, len) ->
            var bm = 0.0
            var matched = 0
            val titleSet = tokens(r.title).toSet()
            var titleBonus = 0.0
            for (t in q) {
                val f = tf[t] ?: continue
                matched++
                val d = df[t] ?: 0
                val idf = Math.log(1.0 + (n - d + 0.5) / (d + 0.5))
                bm += idf * (f * (K1 + 1)) / (f + K1 * (1 - B + B * len / avg))
                if (t in titleSet) titleBonus += 0.4
            }
            if (matched < need) return@mapNotNull null
            val ageDays = ((nowMs - r.at) / DAY_MS).coerceAtLeast(0)
            val recency = if (ageDays <= 14) 1.0 else maxOf(0.75, 1.0 - (ageDays - 14) / 400.0)
            val score = (bm + titleBonus) * (0.8 + 0.4 * trust(r.host)) * recency
            KbHit(r, score, matched.toDouble() / q.size)
        }
        return hits.sortedByDescending { it.score }.take(k)
    }

    /** هل أفضل نتيجة تغطي معظم كلمات السؤال؟ (وإلا نبحث حياً). */
    fun confident(hits: List<KbHit>): Boolean = hits.firstOrNull()?.let { it.coverage >= 0.6 } == true
}

/**
 * قاعدة معرفة Lion-1 المستقلة (SQLite + بحث نصي FTS4): تتحمل عشرات الآلاف من المقاطع بدل ملف JSON.
 * تُغذّى من التوثيق والمصادر الحيّة (LionResearch) ومن التعلّم اليومي، ويُرتَّب الناتج بـ[KbRank].
 */
internal class LionKb private constructor(ctx: Context) :
    SQLiteOpenHelper(ctx.applicationContext, "lion_kb.db", null, 1) {

    companion object {
        private const val MAX_ROWS = 15_000
        private const val MAX_CHUNKS_PER_DOC = 40

        @Volatile private var inst: LionKb? = null

        fun get(): LionKb? {
            inst?.let { return it }
            val c = ContextHolder.peek() ?: return null
            return synchronized(this) { inst ?: LionKb(c).also { inst = it } }
        }

        private fun sha1(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        private fun hostOf(url: String): String = runCatching { URL(url).host.lowercase() }.getOrDefault("")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE passage(id INTEGER PRIMARY KEY AUTOINCREMENT, hash TEXT UNIQUE NOT NULL, url TEXT, " +
                "title TEXT, kind TEXT, host TEXT, at INTEGER, hits INTEGER DEFAULT 0, text TEXT, norm TEXT)"
        )
        runCatching { db.execSQL("CREATE VIRTUAL TABLE kb_fts USING fts4(norm)") }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private val hasFts: Boolean by lazy {
        runCatching {
            readableDatabase.rawQuery("SELECT name FROM sqlite_master WHERE name='kb_fts'", null).use { it.moveToFirst() }
        }.getOrDefault(false)
    }

    fun count(): Long = runCatching { DatabaseUtils.queryNumEntries(readableDatabase, "passage") }.getOrDefault(0L)

    /** يخزّن نصاً مقسَّماً إلى مقاطع؛ يعيد عدد المقاطع الجديدة (المكرر يُتجاهل). */
    fun ingest(url: String, title: String, text: String, kind: String): Int {
        val host = hostOf(url)
        val now = System.currentTimeMillis()
        var added = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (p in KbRank.chunk(text).take(MAX_CHUNKS_PER_DOC)) {
                val norm = KbRank.tokens(p).joinToString(" ")
                if (norm.length < 40) continue
                val cv = ContentValues().apply {
                    put("hash", sha1(url + "|" + norm.take(200)))
                    put("url", url)
                    put("title", title.take(200))
                    put("kind", kind)
                    put("host", host)
                    put("at", now)
                    put("text", p)
                    put("norm", norm)
                }
                val id = db.insertWithOnConflict("passage", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                if (id != -1L) {
                    added++
                    if (hasFts) db.execSQL("INSERT INTO kb_fts(docid, norm) VALUES(?, ?)", arrayOf<Any>(id, norm))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (added > 0) prune(db)
        return added
    }

    fun search(query: String, k: Int = 4): List<KbHit> {
        val q = KbRank.terms(query)
        if (q.isEmpty()) return emptyList()
        val db = readableDatabase
        val ids = mutableListOf<Long>()
        if (hasFts) {
            db.rawQuery("SELECT docid FROM kb_fts WHERE kb_fts MATCH ? LIMIT 120", arrayOf(q.take(8).joinToString(" OR "))).use {
                while (it.moveToNext()) ids += it.getLong(0)
            }
        } else {
            val few = q.take(4)
            db.rawQuery(
                "SELECT id FROM passage WHERE " + few.joinToString(" OR ") { "norm LIKE ?" } + " LIMIT 120",
                few.map { "%$it%" }.toTypedArray()
            ).use { while (it.moveToNext()) ids += it.getLong(0) }
        }
        if (ids.isEmpty()) return emptyList()
        val rows = mutableListOf<KbRow>()
        db.rawQuery(
            "SELECT id,url,title,kind,host,at,text FROM passage WHERE id IN (" + ids.joinToString(",") + ")", null
        ).use {
            while (it.moveToNext()) {
                rows += KbRow(it.getLong(0), it.getString(1).orEmpty(), it.getString(2).orEmpty(), it.getString(3).orEmpty(),
                    it.getString(4).orEmpty(), it.getLong(5), it.getString(6).orEmpty())
            }
        }
        val top = KbRank.rank(query, rows, k, System.currentTimeMillis())
        if (top.isNotEmpty()) {
            runCatching {
                writableDatabase.execSQL("UPDATE passage SET hits = hits + 1 WHERE id IN (" + top.joinToString(",") { it.row.id.toString() } + ")")
            }
        }
        return top
    }

    /** عدد المقاطع لكل نوع (docs/web/qa/exp/lesson/pkg/mcp). */
    fun stats(): Map<String, Long> = runCatching {
        val m = linkedMapOf<String, Long>()
        readableDatabase.rawQuery("SELECT kind, COUNT(*) FROM passage GROUP BY kind ORDER BY 2 DESC", null).use {
            while (it.moveToNext()) m[it.getString(0).orEmpty()] = it.getLong(1)
        }
        m
    }.getOrDefault(emptyMap())

    fun recent(kind: String?, limit: Int = 15): List<KbRow> = runCatching {
        val rows = mutableListOf<KbRow>()
        val where = if (kind == null) "" else " WHERE kind = ?"
        readableDatabase.rawQuery(
            "SELECT id,url,title,kind,host,at,text FROM passage$where ORDER BY at DESC, id DESC LIMIT $limit",
            if (kind == null) null else arrayOf(kind)
        ).use {
            while (it.moveToNext()) {
                rows += KbRow(it.getLong(0), it.getString(1).orEmpty(), it.getString(2).orEmpty(), it.getString(3).orEmpty(),
                    it.getString(4).orEmpty(), it.getLong(5), it.getString(6).orEmpty())
            }
        }
        rows
    }.getOrDefault(emptyList())

    fun delete(id: Long) {
        runCatching {
            val db = writableDatabase
            db.execSQL("DELETE FROM passage WHERE id = ?", arrayOf<Any>(id))
            if (hasFts) db.execSQL("DELETE FROM kb_fts WHERE docid = ?", arrayOf<Any>(id))
        }
    }

    /** يحذف مقاطع الرابط نفسه (لتحديث معلومة تتقادم كإصدار حزمة). */
    fun forget(url: String) {
        runCatching {
            val db = writableDatabase
            if (hasFts) db.execSQL("DELETE FROM kb_fts WHERE docid IN (SELECT id FROM passage WHERE url = ?)", arrayOf<Any>(url))
            db.execSQL("DELETE FROM passage WHERE url = ?", arrayOf<Any>(url))
        }
    }

    /** kinds=null يمسح كل شيء؛ وإلا الأنواع المذكورة فقط. يعيد عدد المحذوف. */
    fun clear(kinds: Collection<String>?): Int = runCatching {
        val db = writableDatabase
        val before = DatabaseUtils.queryNumEntries(db, "passage")
        if (kinds == null) {
            db.execSQL("DELETE FROM passage")
            if (hasFts) db.execSQL("DELETE FROM kb_fts")
        } else if (kinds.isNotEmpty()) {
            val marks = kinds.joinToString(",") { "?" }
            val args = kinds.toTypedArray<Any>()
            if (hasFts) db.execSQL("DELETE FROM kb_fts WHERE docid IN (SELECT id FROM passage WHERE kind IN ($marks))", args)
            db.execSQL("DELETE FROM passage WHERE kind IN ($marks)", args)
        }
        (before - DatabaseUtils.queryNumEntries(db, "passage")).toInt()
    }.getOrDefault(0)

    private fun prune(db: SQLiteDatabase) {
        val total = DatabaseUtils.queryNumEntries(db, "passage")
        if (total <= MAX_ROWS) return
        val drop = (total - MAX_ROWS + 1_000).toInt()
        val ids = mutableListOf<Long>()
        db.rawQuery("SELECT id FROM passage ORDER BY hits ASC, at ASC LIMIT ?", arrayOf(drop.toString())).use {
            while (it.moveToNext()) ids += it.getLong(0)
        }
        if (ids.isEmpty()) return
        val csv = ids.joinToString(",")
        db.execSQL("DELETE FROM passage WHERE id IN ($csv)")
        if (hasFts) db.execSQL("DELETE FROM kb_fts WHERE docid IN ($csv)")
    }
}
