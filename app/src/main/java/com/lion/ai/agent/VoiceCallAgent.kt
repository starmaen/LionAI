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

/** Best-effort local TTS during a cellular call. Android does not guarantee uplink injection
 * or an answer event for ordinary apps; neither delivery nor answer is asserted here. */
@Suppress("DEPRECATION")
object VoiceCallAgent {
    const val DEFAULT_WAIT_SECONDS = 25
    private const val MAX_SECONDS = 120
    private const val NO_ANSWER_MS = 180_000L
    private const val SPEAK_GAP_MS = 6000L
    private const val HANG_UP_GRACE_MS = 3000L
    private const val FIRST_PASSES = 2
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
    // OFFHOOK indicates dialing or a call in progress, not that the remote party answered.
    private var offHookAt = 0L
    private var spokeAt = 0L
    private var passes = 0
    private var speechGeneration = 0
    private var callNumber = ""
    private var script = ""
    private var hangUp = true
    private var waitMs = DEFAULT_WAIT_SECONDS * 1000L
    private var contextRef: Context? = null

    fun isActive(): Boolean = active

    fun principal(prefs: SharedPreferences): String =
        (prefs.getString("agent_principal", "") ?: "").trim().ifBlank { "السيد معن إبراهيم" }

    /** مدة الانتظار بين الطلب وبدء الكلام، بالثواني. */
    fun waitSeconds(prefs: SharedPreferences): Int =
        prefs.getInt("voice_call_wait_seconds", DEFAULT_WAIT_SECONDS).coerceIn(5, MAX_SECONDS)

    fun setWaitSeconds(prefs: SharedPreferences, seconds: Int) {
        prefs.edit().putInt("voice_call_wait_seconds", seconds.coerceIn(5, MAX_SECONDS)).apply()
    }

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
        if (number.isBlank() || active) return false
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.CALL_PHONE) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        val prefs = SecurePrefs.get(app)
        val written = compose(prefs, name, request)
        val wait = waitSeconds(prefs)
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
        // Resolve only before starting. Never place a second call after an uncertain attempt.
        val selected = try {
            SimCards.resolve(app, subId)
        } catch (e: Exception) {
            ActionLog.update(prefs, id, LogStatus.FAILED, e.message ?: "تعذر تحديد الشريحة")
            return false
        }
        val started = if (selected >= 0) {
            SimCards.placeCall(app, number, selected)
        } else runCatching {
            app.startActivity(
                Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
        if (!started) {
            ActionLog.update(prefs, id, LogStatus.FAILED, "تعذر بدء الاتصال")
            return false
        }
        ActionLog.update(
            prefs, id, LogStatus.CALLING,
            "طُلب الاتصال عبر ${SimCards.nameOf(app, selected)}؛ الرد ووصول الصوت غير مؤكدين"
        )
        watch(app, id, number, written, hangUpAfter, wait)
        return true
    }

    /** يوقف المتابعة من دون لمس المكالمة الجارية. */
    fun stop() {
        finish()
    }

    private fun watch(
        app: Context,
        id: Int,
        number: String,
        spoken: String,
        hangUpAfter: Boolean,
        waitSeconds: Int
    ) {
        finish()
        contextRef = app
        logId = id
        callNumber = number
        script = spoken
        hangUp = hangUpAfter
        waitMs = waitSeconds * 1000L
        active = true
        startedAt = System.currentTimeMillis()
        offHookAt = 0L
        spokeAt = 0L
        passes = 0
        audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        speakerBefore = audio?.isSpeakerphoneOn ?: false
        try {
            val manager = app.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            val state = object : PhoneStateListener() {
                override fun onCallStateChanged(mode: Int, phoneNumber: String?) {
                    when (mode) {
                        // OFF_HOOK يعني أن الطلب خرج، لا أن الطرف الآخر رد
                        TelephonyManager.CALL_STATE_OFFHOOK -> markDialing()
                        TelephonyManager.CALL_STATE_IDLE -> onLineClosed()
                    }
                }
            }
            manager.listen(state, PhoneStateListener.LISTEN_CALL_STATE)
            listener = state
            tm = manager
        } catch (_: Exception) {
            // بلا صلاحية حالة الهاتف: نعتمد على الوقت وحده
        }
        // الكلام بعد وقت الانتظار، لا قبل ذلك أبداً
        handler.postDelayed({ beginSpeaking() }, waitMs)
        handler.postDelayed({ timeout() }, NO_ANSWER_MS)
    }

    /** الطلب خرج من الهاتف. لا نتكلم الآن؛ ننتظر حتى يمر وقت الانتظار. */
    private fun markDialing() {
        if (!active || offHookAt > 0L) return
        offHookAt = System.currentTimeMillis()
        val app = contextRef ?: return
        ActionLog.update(
            SecurePrefs.get(app), logId, LogStatus.CALLING,
            "بدأ الاتصال؛ لا يمكن تأكيد رد الطرف الآخر من حالة الهاتف"
        )
    }

    /** يبدأ القراءة بعد وقت الانتظار. */
    private fun beginSpeaking() {
        if (!active) return
        val app = contextRef ?: return
        ActionLog.update(
            SecurePrefs.get(app), logId, LogStatus.UNCONFIRMED,
            "محاولة تشغيل النص محليًا؛ لا يمكن تأكيد وصوله للطرف الآخر"
        )
        runCatching {
            // Playback is local; speakerphone does not inject audio into the cellular uplink.
            audio?.isSpeakerphoneOn = true
        }
        speak()
    }

    /** Local playback only; failure never proves that the remote party answered. */
    private fun speak(retry: Boolean = false) {
        val app = contextRef ?: return
        if (!active) return
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        val generation = ++speechGeneration
        val engine = TextToSpeech(app) { status -> handler.post {
            if (active && speechGeneration == generation) onEngineReady(status, retry, generation)
        } }
        tts = engine
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (active && speechGeneration == generation) spokeAt = System.currentTimeMillis()
            }

            override fun onDone(utteranceId: String?) {
                handler.postDelayed({ if (active && speechGeneration == generation) afterPass() }, SPEAK_GAP_MS)
            }

            override fun onError(utteranceId: String?) {
                // الصوت لم يخرج: نُبقي المكالمة مفتوحة ونحاول مرة أخرى بالنبرة الافتراضية
                if (!active || speechGeneration != generation) return
                val ctx = contextRef ?: return
                ActionLog.update(
                    SecurePrefs.get(ctx), logId, LogStatus.UNCONFIRMED,
                    "القارئ الصوتي لم ينطق الطلب على هذا الجهاز"
                )
                if (!retry) handler.postDelayed({ if (active) speak(true) }, 1500L)
            }
        })
    }

    /** Two local playback attempts; neither confirms remote audibility. */
    private fun afterPass() {
        if (!active) return
        passes++
        if (passes < FIRST_PASSES) {
            speak()
            return
        }
        hangUpCall()
    }

    private fun onEngineReady(status: Int, retry: Boolean, generation: Int) {
        if (!active) return
        val ctx = contextRef ?: return
        if (status != TextToSpeech.SUCCESS) {
            ActionLog.update(
                SecurePrefs.get(ctx), logId, LogStatus.UNCONFIRMED,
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
            handler.postDelayed({ if (active && speechGeneration == generation) speak(true) }, 1500L)
        }
    }

    private fun hangUpCall() {
        if (!active) return
        if (!hangUp) return
        // لا نُغلق مكالمة قبل أن يبدأ الكلام ويُقرأ الطلب مرتين
        if (spokeAt == 0L || passes < FIRST_PASSES) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val telecom = contextRef?.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                telecom?.endCall()
            }
        }
        // The return value / call-state callback determines whether the call actually ended.
        handler.postDelayed({
            if (active) contextRef?.let {
                ActionLog.update(SecurePrefs.get(it), logId, LogStatus.UNCONFIRMED,
                    "انتهت محاولة النطق المحلية؛ إنهاء المكالمة ووصول الصوت غير مؤكدين")
            }
        }, HANG_UP_GRACE_MS)
    }

    private fun timeout() {
        if (!active) return
        contextRef?.let {
            ActionLog.update(SecurePrefs.get(it), logId, LogStatus.UNCONFIRMED,
                "انتهت مهلة المتابعة؛ رد المستلم ووصول الصوت غير مؤكدين")
        }
        // Do not end an unrelated call after an indeterminate timeout.
        finish()
    }

    /** انتهت المكالمة من طرف الشبكة أو الطرف الآخر. لا نلمسها. */
    private fun onLineClosed() {
        if (!active || offHookAt == 0L) return // Initial IDLE is not a call ending.
        if (spokeAt > 0L) {
            onEnded()
            return
        }
        val app = contextRef
        if (app != null) {
            ActionLog.update(
                SecurePrefs.get(app), logId, LogStatus.UNCONFIRMED,
                "انتهت المكالمة قبل تشغيل النص؛ لا يمكن تحديد ما إذا تم الرد"
            )
        }
        finish()
    }

    private fun onEnded() {
        if (!active) return
        val app = contextRef
        val dur = if (offHookAt > 0L) (System.currentTimeMillis() - offHookAt) / 1000L else 0L
        if (app != null) {
            val prefs = SecurePrefs.get(app)
            if (spokeAt > 0L) {
                ActionLog.update(
                    prefs, logId, LogStatus.UNCONFIRMED,
                    "شُغّل النص محليًا؛ وصوله للمستلم غير مؤكد. مدة الاتصال التقريبية $dur ثانية", dur
                )
            } else {
                ActionLog.update(prefs, logId, LogStatus.UNCONFIRMED, "انتهت المكالمة؛ الرد غير مؤكد")
            }
        }
        finish()
    }

    private fun finish() {
        active = false
        speechGeneration++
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
        offHookAt = 0L
        spokeAt = 0L
        passes = 0
        callNumber = ""
        script = ""
        startedAt = 0L
    }
}
