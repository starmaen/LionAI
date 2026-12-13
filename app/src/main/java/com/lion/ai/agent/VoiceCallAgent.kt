package com.lion.ai.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.lion.ai.data.SecurePrefs
import java.util.Locale

/**
 * وكيل المكالمات: يتصل بالرقم تلقائياً، ينتظر الرد، يقرأ الطلب بصوت عالٍ
 * (معك وكيل السيد ... وهو يريد ...)، ثم ينهي المكالمة ويسجّل النتيجة.
 */
@Suppress("DEPRECATION")
object VoiceCallAgent {
    private const val ANSWER_DELAY_MS = 2500L
    private const val NO_ANSWER_MS = 60_000L
    private const val HANG_UP_GRACE_MS = 4000L
    private const val FALLBACK_ANSWER_MS = 8000L
    private const val UTTERANCE = "lion_call_script"

    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var listener: PhoneStateListener? = null
    private var tm: TelephonyManager? = null
    private var audio: AudioManager? = null
    private var speakerBefore = false
    private var active = false
    private var logId = 0
    private var startedAt = 0L
    private var answeredAt = 0L
    private var spokeAt = 0L
    private var callNumber = ""
    private var script = ""
    private var hangUp = true
    private var contextRef: Context? = null

    fun isActive(): Boolean = active

    fun principal(prefs: SharedPreferences): String =
        (prefs.getString("agent_principal", "") ?: "").trim().ifBlank { "السيد معن إبراهيم" }

    /** الجملة التي تُقرأ في المكالمة. */
    fun compose(prefs: SharedPreferences, name: String, request: String): String {
        val who = principal(prefs)
        val ask = request.trim().trim('.', '،', ':')
        return if (ask.isBlank()) {
            "السلام عليكم. أنا وكيل $who، وأتصل للاطمئنان عليكم. شكراً لكم."
        } else {
            "السلام عليكم. أنا وكيل $who، وهو يريد منكم: $ask. أعيد الطلب: $ask. شكراً لكم."
        }
    }

    /** يبدأ اتصالاً حقيقياً ويقرأ الطلب. يعيد false إن لم تمنح صلاحية الاتصال. */
    fun start(
        context: Context,
        number: String,
        name: String,
        request: String,
        hangUpAfter: Boolean = true,
        subId: Int = -1
    ): Boolean {
        val app = context.applicationContext
        if (number.isBlank()) return false
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.CALL_PHONE) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        val prefs = SecurePrefs.get(app)
        val written = compose(prefs, name, request)
        val id = ActionLog.add(
            prefs,
            ActionLogEntry(
                kind = ActionKind.CALL,
                name = name.ifBlank { number },
                number = number,
                message = request.trim(),
                at = System.currentTimeMillis(),
                status = LogStatus.CALLING
            )
        )
        // الشريحة المثبتة أولاً، ثم المسار العادي إن تعذر
        val viaSim = SimCards.placeCall(app, number, subId)
        val started = viaSim || runCatching {
            app.startActivity(
                Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
        if (!started) {
            ActionLog.update(prefs, id, LogStatus.FAILED, "تعذر بدء الاتصال")
            return false
        }
        watch(app, id, number, written, hangUpAfter)
        return true
    }

    /** يوقف المتابعة من دون لمس المكالمة الجارية. */
    fun stop() {
        finish()
    }

    private fun watch(app: Context, id: Int, number: String, spoken: String, hangUpAfter: Boolean) {
        finish()
        contextRef = app
        logId = id
        callNumber = number
        script = spoken
        hangUp = hangUpAfter
        active = true
        startedAt = System.currentTimeMillis()
        answeredAt = 0L
        audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        speakerBefore = audio?.isSpeakerphoneOn ?: false
        var listening = false
        try {
            val manager = app.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            val state = object : PhoneStateListener() {
                override fun onCallStateChanged(mode: Int, phoneNumber: String?) {
                    when (mode) {
                        TelephonyManager.CALL_STATE_OFFHOOK -> onAnswered()
                        TelephonyManager.CALL_STATE_IDLE -> {
                            val passed = System.currentTimeMillis() - startedAt
                            if (answeredAt > 0L || passed > 7000L) onEnded()
                        }
                    }
                }
            }
            manager.listen(state, PhoneStateListener.LISTEN_CALL_STATE)
            listener = state
            tm = manager
            listening = true
        } catch (_: Exception) {
            listening = false
        }
        if (!listening) {
            // بلا صلاحية حالة الهاتف: نفترض الرد بعد مهلة قصيرة ونقرأ الطلب
            handler.postDelayed({ if (active && answeredAt == 0L) onAnswered() }, FALLBACK_ANSWER_MS)
        }
        handler.postDelayed({ timeout() }, NO_ANSWER_MS)
    }

    private fun onAnswered() {
        if (!active || answeredAt > 0L) return
        answeredAt = System.currentTimeMillis()
        val app = contextRef ?: return
        ActionLog.update(SecurePrefs.get(app), logId, LogStatus.TALKING, "بدأ قراءة الطلب")
        runCatching { audio?.isSpeakerphoneOn = true }
        handler.postDelayed({ speak() }, ANSWER_DELAY_MS)
    }

    /**
     * يقرأ الطلب في المكالمة. لا نُغلق المكالمة إن فشل النطق أبداً،
     * لأن الجهة الأخرى تكون قد ردّت فعلاً.
     */
    private fun speak(retry: Boolean = false) {
        val app = contextRef ?: return
        if (!active) return
        val engine = TextToSpeech(app) { status -> handler.post { onEngineReady(status, retry) } }
        tts = engine
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                spokeAt = System.currentTimeMillis()
            }

            override fun onDone(utteranceId: String?) {
                handler.postDelayed({ if (active) hangUpCall() }, 2000L)
            }

            override fun onError(utteranceId: String?) {
                // الصوت لم يخرج: نُبقي المكالمة مفتوحة ونحاول مرة أخرى بالنبرة الافتراضية
                val ctx = contextRef ?: return
                ActionLog.update(
                    SecurePrefs.get(ctx), logId, LogStatus.TALKING,
                    "القارئ الصوتي لم ينطق الطلب على هذا الجهاز"
                )
                if (!retry) handler.postDelayed({ if (active) speak(true) }, 1500L)
            }
        })
    }

    private fun onEngineReady(status: Int, retry: Boolean) {
        if (!active) return
        val ctx = contextRef ?: return
        if (status != TextToSpeech.SUCCESS) {
            ActionLog.update(
                SecurePrefs.get(ctx), logId, LogStatus.TALKING,
                "القارئ الصوتي غير متاح على هذا الجهاز"
            )
            return
        }
        val engine = tts ?: return
        runCatching {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            engine.setSpeechRate(0.9f)
            // العربية إن كانت مثبتة، وإلا لغة الجهاز حتى يُقرأ شيء
            val arabic = engine.setLanguage(Locale("ar"))
            if (arabic == TextToSpeech.LANG_MISSING_DATA || arabic == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.getDefault())
            }
        }
        val queued = engine.speak(script, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE)
        if (queued != TextToSpeech.SUCCESS && !retry) {
            handler.postDelayed({ if (active) speak(true) }, 1500L)
        }
        // احتياط: إن لم يصل حدث الانتهاء ننهي بعد تقدير المدة
        handler.postDelayed({ if (active && spokeAt > 0L) hangUpCall() }, estimateMs(script))
    }

    private fun estimateMs(text: String): Long = (text.length * 90L + 9000L).coerceAtLeast(12_000L)

    private fun hangUpCall() {
        if (!active) return
        if (!hangUp) return
        // لا نُغلق مكالمة ردّت فيها الجهة الأخرى قبل أن يبدأ الكلام
        if (spokeAt == 0L) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val telecom = contextRef?.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                telecom?.endCall()
            }
        }
        handler.postDelayed({ if (active) onEnded() }, HANG_UP_GRACE_MS)
    }

    private fun timeout() {
        if (!active || answeredAt > 0L) return
        val app = contextRef
        if (app != null) {
            ActionLog.update(SecurePrefs.get(app), logId, LogStatus.NO_ANSWER, "لم يُرد على المكالمة")
        }
        if (hangUp && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val telecom = contextRef?.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                telecom?.endCall()
            }
        }
        finish()
    }

    private fun onEnded() {
        if (!active) return
        val app = contextRef
        val dur = if (answeredAt > 0L) (System.currentTimeMillis() - answeredAt) / 1000L else 0L
        if (app != null) {
            val prefs = SecurePrefs.get(app)
            if (answeredAt > 0L) {
                ActionLog.update(
                    prefs, logId, LogStatus.DONE,
                    "قيل الطلب، مدة المكالمة $dur ثانية", dur
                )
            } else {
                ActionLog.update(prefs, logId, LogStatus.NO_ANSWER, "لم يُرد على المكالمة")
            }
        }
        finish()
    }

    private fun finish() {
        active = false
        handler.removeCallbacksAndMessages(null)
        runCatching { listener?.let { tm?.listen(it, PhoneStateListener.LISTEN_NONE) } }
        listener = null
        tm = null
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        runCatching { audio?.isSpeakerphoneOn = speakerBefore }
        audio = null
        contextRef = null
        logId = 0
        answeredAt = 0L
        spokeAt = 0L
        callNumber = ""
        script = ""
        startedAt = 0L
    }
}
