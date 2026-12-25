package com.lion.ai.data

import android.content.SharedPreferences
import java.util.concurrent.ConcurrentHashMap

/**
 * ذاكرة للقيم المفكوكة فوق المخزن المشفّر: كل قراءة كانت تفك التشفير من جديد على خيط الواجهة
 * (قائمة المزودين وحدها تُقرأ مرات كثيرة مع كل إعادة رسم) فتتأخر الأزرار.
 * تُبطَل القيمة عند أي كتابة.
 */
class CachedPreferences(private val inner: SharedPreferences) : SharedPreferences by inner {
    private val cache = ConcurrentHashMap<String, Any>()
    private val absent = Any()
    private val lock = Any()
    @Volatile private var generation = 0

    /** يُسجَّل أولاً كي تسبق الإبطالَ قراءاتُ بقية المستمعين. */
    private val invalidator = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        invalidate(if (key == null) null else setOf(key))
    }

    init {
        inner.registerOnSharedPreferenceChangeListener(invalidator)
    }

    private fun invalidate(keys: Set<String>?) {
        synchronized(lock) {
            generation++
            if (keys == null) cache.clear() else keys.forEach { cache.remove(it) }
        }
    }

    private inline fun <reified T : Any> read(key: String, fallback: T?, load: () -> T?): T? {
        cache[key]?.let { hit ->
            if (hit === absent) return fallback
            if (hit is T) return hit
        }
        val before = generation
        val value: T? = if (inner.contains(key)) load() else null
        synchronized(lock) {
            if (before == generation) {
                if (value != null) cache[key] = value else if (!inner.contains(key)) cache[key] = absent
            }
        }
        return value ?: fallback
    }

    override fun getString(key: String, defValue: String?): String? =
        read<String>(key, defValue) { inner.getString(key, defValue) }

    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        read<Set<*>>(key, defValues) { inner.getStringSet(key, defValues)?.toSet() }
            ?.filterIsInstance<String>()?.toMutableSet()

    override fun getInt(key: String, defValue: Int): Int = read<Int>(key, defValue) { inner.getInt(key, defValue) }!!

    override fun getLong(key: String, defValue: Long): Long = read<Long>(key, defValue) { inner.getLong(key, defValue) }!!

    override fun getFloat(key: String, defValue: Float): Float = read<Float>(key, defValue) { inner.getFloat(key, defValue) }!!

    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        read<Boolean>(key, defValue) { inner.getBoolean(key, defValue) }!!

    override fun edit(): SharedPreferences.Editor = CachingEditor(inner.edit())

    private inner class CachingEditor(private val target: SharedPreferences.Editor) : SharedPreferences.Editor {
        private val touched = HashSet<String>()
        private var all = false

        private fun touch(key: String?, write: () -> Unit): SharedPreferences.Editor {
            if (key != null) touched.add(key) else all = true
            write()
            return this
        }

        override fun putString(key: String, value: String?) = touch(key) { target.putString(key, value) }
        override fun putStringSet(key: String, values: MutableSet<String>?) = touch(key) { target.putStringSet(key, values) }
        override fun putInt(key: String, value: Int) = touch(key) { target.putInt(key, value) }
        override fun putLong(key: String, value: Long) = touch(key) { target.putLong(key, value) }
        override fun putFloat(key: String, value: Float) = touch(key) { target.putFloat(key, value) }
        override fun putBoolean(key: String, value: Boolean) = touch(key) { target.putBoolean(key, value) }
        override fun remove(key: String) = touch(key) { target.remove(key) }
        override fun clear() = touch(null) { target.clear() }

        override fun commit(): Boolean = target.commit().also { done() }

        override fun apply() {
            target.apply()
            done()
        }

        private fun done() = invalidate(if (all) null else touched.toSet())
    }
}
