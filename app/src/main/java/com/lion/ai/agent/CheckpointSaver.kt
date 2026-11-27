package com.lion.ai.agent

import android.content.SharedPreferences
import com.lion.ai.data.CheckpointStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LION-AGENT-FIX-2: حفظ نقاط الاستئناف بأسلوب مُجمَّع (debounce) خارج مسار الخطوة الساخن.
 *
 * سابقاً كان حفظ الـcheckpoint يتم متزامناً بعد كل خطوة/دفعة (toJson + كتابة التفضيلات
 * في الطريق الساخن). الآن: علم «قذر» واحد + حفظ واحد غير متزامن على Dispatchers.IO؛
 * أي طلب جديد أثناء الحفظ الجاري لا يشغّل حفظاً ثانياً، بل يُعاد حفظ أحدث حالة بعد
 * انتهاء الحفظ الحالي (coalescing). حالة الخروج النهائية لا تضيع: كل نقطة إنهاء
 * للحلقة تمر عبر [ToolAgent.AgentLoop.finish] التي تستدعي [flush] لحفظ متزامن
 * لأحدث حالة (حفظ أمان التعديل قبل التنفيذ يبقى متزامناً هو الآخر لأن تنفيذ
 * العملية مُشروط بنجاحه).
 *
 * حفظ متأخر لا يُهدّر الحالة النهائية: snapshot الجلسة يؤخذ لحظة الكتابة عبر
 * [AgentSession.toJson] المتزامن، فأي كتابة متأخرة تحمل حالة الأحدث على الأقل.
 */
internal object CheckpointSaver {
    /** أحدث (تفضيلات، جلسة) بانتظار الحفظ: يقرأه العامل في كل دورة فيحفظ الأحدث دائماً. */
    @Volatile private var pendingPrefs: SharedPreferences? = null
    @Volatile private var pendingSession: AgentSession? = null
    /** علم «ثمّة حالة لم تُحفظ بعد». */
    private val dirty = AtomicBoolean(false)
    /** حفظ واحد نشط في كل لحظة: ما عداه يُجمَّع ولا يُشغَّل به حفظ ثانٍ. */
    private val saving = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + IO)

    /** يجدول حفظاً غير متزامن لأحدث حالة للجلسة؛ آمن للاستدعاء المتكرر في كل خطوة. */
    fun schedule(prefs: SharedPreferences, session: AgentSession) {
        pendingPrefs = prefs
        pendingSession = session
        dirty.set(true)
        // حفظ جارٍ؟ يكفي رفع العلم: العامل يعيد الحفظ بأحدث حالة عند انتهائه.
        if (!saving.compareAndSet(false, true)) return
        scope.launch {
            while (dirty.compareAndSet(true, false)) {
                val p = pendingPrefs
                val s = pendingSession
                if (p != null && s != null) runCatching { CheckpointStore.save(p, s) }
            }
            saving.set(false)
            // وصل طلب بين آخر فحص للعلم وإطفاءه: أعد الجدولة كي لا يضيع.
            if (dirty.get()) schedule(prefs, session)
        }
    }

    /**
     * حفظ نهائي متزامن لأحدث حالة: يُستدعى عند كل حالة خروج من الحلقة
     * (اكتمال/توقف/فشل/انتظار مستخدم) فلا تضيع آخر حالة قبل إخلاء العامل.
     */
    fun flush(prefs: SharedPreferences, session: AgentSession) {
        dirty.set(false)
        runCatching { CheckpointStore.save(prefs, session) }
    }
}
