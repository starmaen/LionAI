package com.lion.ai.tools
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * أدوات النطق والاستماع (TTS/STT) كأدوات قابلة للاستدعاء من النموذج.
 *
 * سابقاً كان النطق يعمل من زر الواجهة فقط، والنموذج لا يستطيع أن يقول «سأقرأ لك» ويستدعي
 * المحرك بنفسه. الآن:
 *  - speak_text: ينطق النص المطلوب بمحرك TTS المدمج في النظام.
 *  - listen_speech: يفتح جلسة استماع قصيرة (SpeechRecognizer) ويعيد النص المكتوب.
 * كلاهما لا يحتاج أي مفتاح خارجي ولا اشتراكاً — خدمة النظام مباشرة.
 */
object SpeechTools {

    // ---------------- TTS ----------------

    @Volatile private var tts: TextToSpeech? = null
    private val ttsLock = Any()

    /** يهيئ محرك النطق مرة واحدة وينتظر اكتمال التهيئة (حتى 3 ثوان). */
    private fun engine(ctx: ToolContext): TextToSpeech? {
        synchronized(ttsLock) {
            tts?.let { return it }
            val latch = CountDownLatch(1)
            val created = TextToSpeech(ctx.context) { status ->
                if (status == TextToSpeech.SUCCESS) latch.countDown()
            }
            tts = created
            latch.await(3, TimeUnit.SECONDS)
            return created
        }
    }

    fun speak(ctx: ToolContext, args: JSONObject): String {
        val text = args.optString("text").trim()
        require(text.isNotBlank()) { "«text» مطلوب" }
        require(text.length <= 4000) { "النص طويل جداً للنطق؛ 4000 حرف كحد أقصى" }
        val lang = args.optString("lang").trim()
        val engine = engine(ctx) ?: return "⚠️ محرك النطق غير جاهز على هذا الجهاز"
        val locale = if (lang.isNotBlank()) runCatching { Locale.forLanguageTag(lang) }.getOrNull() ?: Locale.getDefault()
        else Locale.getDefault()
        runCatching { engine.language = locale }
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "lion_tts_${System.currentTimeMillis()}")
        return if (result == TextToSpeech.SUCCESS) "🔊 نُطق النص (${text.length} حرفاً)" else "⚠️ رفض محرك النطق النص"
    }

    /** آخر سبب فشل للنطق إلى ملف (لعرضه في رسالة الدبلجة). */
    @Volatile var lastTtsError: String = ""
        private set

    /**
     * يحوّل النص إلى ملف صوتي (WAV) بمحرك TTS النظام — للدبلجة والملخصات الصوتية.
     * حاجب: يُستدعى من خيط الأدوات لا الرئيسي. يعيد true إن كُتب الملف.
     */
    fun synthesizeToFile(ctx: ToolContext, text: String, lang: String, out: File): Boolean {
        lastTtsError = ""
        if (text.isBlank()) {
            lastTtsError = "النص فارغ"
            return false
        }
        val engine = engine(ctx) ?: run {
            lastTtsError = "محرك النطق غير جاهز على الجهاز"
            return false
        }
        val locale = if (lang.isNotBlank()) runCatching { Locale.forLanguageTag(lang) }.getOrNull() ?: Locale.getDefault()
        else Locale.getDefault()
        val langResult = runCatching { engine.setLanguage(locale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            lastTtsError = "محرك النطق في الجهاز لا يدعم اللغة $lang (ثبّت بيانات النطق لها من إعدادات أندرويد)"
            return false
        }
        val latch = CountDownLatch(1)
        var ok = false
        return try {
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    ok = true
                    latch.countDown()
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    lastTtsError = "محرك النطق رفض النص"
                    latch.countDown()
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    lastTtsError = "محرك النطق رفض النص (رمز $errorCode)"
                    latch.countDown()
                }
            })
            val id = "lion_dub_${System.currentTimeMillis()}"
            val started = engine.synthesizeToFile(text.take(4000), null, out, id)
            if (started != TextToSpeech.SUCCESS) {
                lastTtsError = "تعذّر بدء حفظ النطق إلى ملف (رمز $started)"
                false
            } else {
                val done = latch.await(60, TimeUnit.SECONDS)
                if (!done) lastTtsError = "انتهت مهلة انتظار محرك النطق"
                val written = ok && out.isFile && out.length() > 0L
                if (!written && lastTtsError.isBlank()) lastTtsError = "لم يُكتب ملف الصوت"
                written
            }
        } catch (e: Exception) {
            lastTtsError = e.message ?: e.javaClass.simpleName
            false
        } finally {
            runCatching { engine.setOnUtteranceProgressListener(null) }
        }
    }

    // ---------------- STT ----------------

    @Suppress("EmptyFunctionBlock") // دوال الاستدعاء الفارغة مقصودة في واجهة RecognitionListener
    fun listen(ctx: ToolContext, args: JSONObject): String {
        val timeoutMs = args.optInt("timeout_sec", 8).coerceIn(3, 30) * 1000
        val context = ctx.context
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            return "⚠️ التعرف على الكلام غير متاح على هذا الجهاز (لا توجد خدمة تعرف نظامية)."
        }
        var result: String? = null
        var error: String? = null
        val latch = CountDownLatch(1)
        val main = Handler(Looper.getMainLooper())
        // SpeechRecognizer يجب أن يُنشأ ويُستخدم على الخيط الرئيسي فقط.
        main.post {
            var recognizer: SpeechRecognizer? = null
            runCatching {
                recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onResults(results: Bundle?) {
                            result = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                            latch.countDown()
                        }
                        override fun onError(code: Int) {
                            error = when (code) {
                                SpeechRecognizer.ERROR_NO_MATCH -> "لم يُفهم ما قلته"
                                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "لم يُسمع أي كلام"
                                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "صلاحيات الميكروفون غير ممنوحة"
                                else -> "خطأ التعرف ($code)"
                            }
                            latch.countDown()
                        }
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                    startListening(
                        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                        }
                    )
                }
            }
            main.postDelayed({
                runCatching { recognizer?.stopListening() }
            }, timeoutMs.toLong())
        }
        val done = latch.await(timeoutMs + 2000L, TimeUnit.MILLISECONDS)
        return when {
            !result.isNullOrBlank() -> "🎙️ ${result!!.trim()}"
            done && error != null -> "⚠️ ${error}"
            else -> "⚠️ انتهت مهلة الاستماع دون نتيجة"
        }
    }
}
