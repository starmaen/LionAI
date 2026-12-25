package com.lion.ai.data
import android.content.Context
import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray

/**
 * التخزين الأساسي: ملف مشفّر ([SECURE_FILE]) + مرآة نصية ([MIRROR_FILE]) تُحدَّث حياً.
 *
 * لماذا المرآة؟ كان السلوك القديم: عند فشل فتح الملف المشفّر (مثلاً مباشرة بعد إعادة تشغيل
 * الهاتف حين لا يكون AndroidKeyStore جاهزاً بعد، أو بعد استعادة نسخة احتياطية بلا مفتاح
 * التشفير) يسقط التطبيق فوراً على ملف نصي فارغ — فتختفي المزودات والمنصات المضافة وربط
 * GitHub وكل الإعدادات أمام المستخدم «دون سبب». هذا غير مقبول.
 *
 * التصميم الجديد:
 * 1) على كل فتح مشفّر ناجح: تُنسخ كل قيم الملف المشفّر إلى المرآة (نسخة كاملة)، ويبقى
 *    مستمع [OnSharedPreferenceChangeListener] يحدّث المرآة حياً عند كل كتابة.
 * 2) عند فشل الفتح (الـ Keystore غير جاهز أو مفقود): نعمل على المرآة التي تحمل آخر لقطة
 *    كاملة للبيانات — فلا يرى المستخدم فراغاً أبداً.
 * 3) عند نجاح الفتح بعد جلسة سقوط: تُدمج كتابات المرآة في الملف المشفّر (المرآة أحدث)،
 *    ثم تُعاد مزامنة المرآة من الملف المشفّر.
 *
 * ملاحظة أمان: المرآة نصية وتحوي نسخة من المفاتيح (كما كان سقوط التخزين القديم يكتب نصياً
 * أصلاً)؛ المقايضة مقصودة: لا فقدان بيانات أفضل من تشفير يفقد كل شيء عند أول عطل.
 */
object SecurePrefs {
    private const val SECURE_FILE = "lion_secure"
    private const val MIRROR_FILE = "lion_prefs"
    private const val MIGRATED = "secure_migrated_v1"
    /** علم يُكتب في المرآة عند العمل عليها في وضع السقوط، ليُدمج ما كُتب عند أول فتح مشفّر ناجح. */
    private const val FALLBACK_WRITES = "secure_fallback_writes_v1"
    private const val OPEN_ATTEMPTS = 5

    @Volatile
    var usingPlaintextFallback: Boolean = false
        private set

    @Volatile
    private var cached: SharedPreferences? = null

    /** مرجع قوي للمستمع كي لا يُجمَع نبيط الاستماع في Android (السجل يحمل مرجعاً ضعيفاً). */
    @Volatile
    private var mirrorListener: OnSharedPreferenceChangeListener? = null

    @Volatile
    private var lastFailureAt: Long = 0L

    @Volatile
    private var fallbackLocked = false

    private val lock = Any()

    fun get(context: Context): SharedPreferences {
        cached?.let { return it }
        synchronized(lock) {
            cached?.let { return it }
            val app = context.applicationContext ?: context
            if (!fallbackLocked) {
                val secure = openSecure(app)
                if (secure != null) {
                    usingPlaintextFallback = false
                    lastFailureAt = 0L
                    val mirror = app.getSharedPreferences(MIRROR_FILE, Context.MODE_PRIVATE)
                    runCatching { mergeLegacy(app, mirror, secure) }
                    runCatching { mergeFallbackWrites(mirror, secure) }
                    runCatching { startMirroring(secure, mirror) }
                    runCatching { syncSnapshot(secure, mirror) }
                    val fast = CachedPreferences(secure)
                    cached = fast
                    return fast
                }
                // فشل الفتح: نعمل على المرآة (آخر لقطة كاملة) لباقي عمر العملية كي لا تتبدّل
                // نسخة التخزين في منتصف الجلسة. تُدمج كتابات هذه الجلسة عند أول فتح مشفّر ناجح.
                fallbackLocked = true
                lastFailureAt = System.currentTimeMillis()
            }
            usingPlaintextFallback = true
            val mirror = app.getSharedPreferences(MIRROR_FILE, Context.MODE_PRIVATE)
            runCatching { mirror.edit().putBoolean(FALLBACK_WRITES, true).apply() }
            return mirror
        }
    }

    private fun openSecure(context: Context): SharedPreferences? {
        for (attempt in 0 until OPEN_ATTEMPTS) {
            try {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                return EncryptedSharedPreferences.create(
                    context,
                    SECURE_FILE,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (e: Exception) {
                // Keystore قد يتأخر جاهزاً بعد إعادة تشغيل الهاتف: تراجع متزايد قبل الاستسلام.
                if (attempt < OPEN_ATTEMPTS - 1) {
                    try {
                        Thread.sleep(250L * (attempt + 1))
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return null
                    }
                }
            }
        }
        return null
    }

    /** ترحيل لمرة واحدة من الإصدارات الأقدم (بيانات نصية قديمة قبل نظام التشفير). */
    private fun mergeLegacy(context: Context, mirror: SharedPreferences, secure: SharedPreferences) {
        if (secure.getBoolean(MIGRATED, false)) return
        val editor = secure.edit()
        var any = false
        mirror.all.forEach { (key, value) ->
            if (key == MIGRATED || key == FALLBACK_WRITES) return@forEach
            any = true
            when (value) {
                is String -> {
                    val existing = runCatching { secure.getString(key, null) }.getOrNull()
                    editor.putString(key, if (existing.isNullOrEmpty()) value else mergeJsonLists(existing, value))
                }
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        editor.putBoolean(MIGRATED, true)
        if (any && editor.commit()) {
            // نجح الترحيل؛ المرآة ستُعاد كتابتها كاملة من الملف المشفّر في syncSnapshot.
            mirror.edit().remove(MIGRATED).apply()
        }
    }

    /**
     * دمج كتابات جلسة السقوط في الملف المشفّر: المرآة هنا أحدث من اللقطة المشفّرة،
     * فقيمها تنتصر على القيم القديمة (والقوائم JSON تُدمج اتحاداً حسب المعرف id).
     */
    private fun mergeFallbackWrites(mirror: SharedPreferences, secure: SharedPreferences) {
        if (!mirror.getBoolean(FALLBACK_WRITES, false)) return
        val editor = secure.edit()
        mirror.all.forEach { (key, value) ->
            if (key == FALLBACK_WRITES) return@forEach
            when (value) {
                is String -> {
                    val existing = runCatching { secure.getString(key, null) }.getOrNull()
                    editor.putString(key, if (existing.isNullOrEmpty()) value else mergeJsonLists(existing, value))
                }
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        editor.commit()
        mirror.edit().putBoolean(FALLBACK_WRITES, false).apply()
    }

    private val mirrorDirty = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val mirrorFullSync = java.util.concurrent.atomic.AtomicBoolean(false)
    private val mirrorScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    private val mirrorExecutor by lazy {
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "lion-prefs-mirror").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
        }
    }

    /**
     * قراءة قيمة مفتاح واحد فقط. السبب الجذري لتجمّد الواجهة سابقاً: المستمع كان يستدعي sp.all
     * فيفك تشفير كل المفاتيح (كل المحادثات) عند كل كتابة، وعلى الخيط الرئيسي، فتتأخر الأزرار أو يُطلب إغلاق التطبيق.
     */
    private fun probe(sp: SharedPreferences, key: String): Any? {
        if (!sp.contains(key)) return null
        runCatching { sp.getString(key, null) }.getOrNull()?.let { return it }
        runCatching { sp.getStringSet(key, null) }.getOrNull()?.let { return it }
        runCatching {
            val b = sp.getBoolean(key, false)
            if (b == sp.getBoolean(key, true)) return b
        }
        runCatching {
            val i = sp.getInt(key, Int.MIN_VALUE)
            if (i == sp.getInt(key, Int.MAX_VALUE)) return i
        }
        runCatching {
            val l = sp.getLong(key, Long.MIN_VALUE)
            if (l == sp.getLong(key, Long.MAX_VALUE)) return l
        }
        runCatching {
            val f = sp.getFloat(key, -Float.MAX_VALUE)
            if (f == sp.getFloat(key, Float.MAX_VALUE)) return f
        }
        return null
    }

    private fun flushMirror(secure: SharedPreferences, mirror: SharedPreferences) {
        mirrorScheduled.set(false)
        runCatching {
            if (mirrorFullSync.getAndSet(false)) {
                mirrorDirty.clear()
                syncSnapshot(secure, mirror)
                return
            }
            val keys = mirrorDirty.toList()
            if (keys.isEmpty()) return
            keys.forEach { mirrorDirty.remove(it) }
            val editor = mirror.edit()
            keys.forEach { key ->
                when (val v = probe(secure, key)) {
                    null -> editor.remove(key)
                    is String -> editor.putString(key, v)
                    is Boolean -> editor.putBoolean(key, v)
                    is Int -> editor.putInt(key, v)
                    is Long -> editor.putLong(key, v)
                    is Float -> editor.putFloat(key, v)
                    is Set<*> -> editor.putStringSet(key, v.filterIsInstance<String>().toSet())
                }
            }
            editor.apply()
        }
    }

    /** استماع حي مجمّع: يُدمج تغيّر المفاتيح في دفعة واحدة خلف الخيط الرئيسي (تأخير قصير). */
    private fun startMirroring(secure: SharedPreferences, mirror: SharedPreferences) {
        mirrorListener?.let { secure.unregisterOnSharedPreferenceChangeListener(it) }
        val listener = OnSharedPreferenceChangeListener { _, key ->
            if (key == null) mirrorFullSync.set(true) else mirrorDirty.add(key)
            if (mirrorScheduled.compareAndSet(false, true)) {
                runCatching {
                    mirrorExecutor.schedule({ flushMirror(secure, mirror) }, 900, java.util.concurrent.TimeUnit.MILLISECONDS)
                }.onFailure { mirrorScheduled.set(false) }
            }
        }
        secure.registerOnSharedPreferenceChangeListener(listener)
        mirrorListener = listener
    }

    /** لقطة كاملة: المرآة تصبح نسخة طبق الأصل من الملف المشفّر (تُمسح ثم تُكتب). */
    private fun syncSnapshot(secure: SharedPreferences, mirror: SharedPreferences) {
        val editor = mirror.edit().clear()
        secure.all.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        editor.putBoolean(FALLBACK_WRITES, false)
        editor.commit()
    }

    private fun mergeJsonLists(existing: String, incoming: String): String {
        val oldList = runCatching { JSONArray(existing) }.getOrNull() ?: return incoming
        val newList = runCatching { JSONArray(incoming) }.getOrNull() ?: return incoming
        val seen = HashSet<String>()
        val out = JSONArray()
        for (i in 0 until newList.length()) {
            val obj = newList.optJSONObject(i) ?: return incoming
            val id = obj.optString("id", "")
            if (id.isBlank()) return incoming
            seen.add(id)
            out.put(obj)
        }
        for (i in 0 until oldList.length()) {
            val obj = oldList.optJSONObject(i) ?: continue
            val id = obj.optString("id", "")
            if (id.isBlank() || id in seen) continue
            out.put(obj)
        }
        return out.toString()
    }
}
