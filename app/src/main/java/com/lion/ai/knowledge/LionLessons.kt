package com.lion.ai.knowledge

import com.lion.ai.agent.ToolMarkup
import com.lion.ai.core.LionKnowledge
import com.lion.ai.core.LionLearn
import com.lion.ai.data.ContextHolder
import com.lion.ai.data.SecurePrefs
import java.security.MessageDigest

/** مصرف الحفظ: النوع، العنوان، النص. افتراضياً قاعدة المعرفة؛ يُستبدل في الاختبارات. */
internal typealias KbSink = (String, String, String) -> Unit

/**
 * ذاكرة التجربة لـ Lion-1: كل سؤال/جواب ناجح، وكل خطأ أداة نجح إصلاحه، وكل مهمة وكيل اكتملت دون فشل معلّق،
 * تُحفظ في قاعدة المعرفة (kind = exp / lesson) فيستعين بها عند الأسئلة المشابهة.
 *
 * قواعد الحفظ (لا يُحفظ إلا الناجح):
 *  - لا أسرار ولا بيانات اتصال، ولا ردود خطأ/اعتذار، ولا بروتوكول أدوات خام.
 *  - الجواب المحتوي كوداً يُحفظ فقط إن اجتاز الفحص الآلي (يقرر ذلك المستدعي).
 *  - مهمة الوكيل لا تُحفظ إن بقي فيها فشل أداة لم يُعالَج.
 *  - تعطيل «تعلّم Lion-1 التلقائي» يوقف كل ذلك.
 */
internal object LionLessons {
    const val MAX_LESSONS_PER_RUN = 5

    fun hash(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

    fun enabled(): Boolean = runCatching {
        ContextHolder.peek()?.let { LionLearn.enabled(SecurePrefs.get(it)) }
    }.getOrNull() == true

    fun defaultSink(): KbSink = { kind, title, text ->
        LionKb.get()?.ingest("https://lion.local/$kind/" + hash(title + text.take(80)), title, text, kind)
    }

    private fun clean(s: String) = s.trim().replace(Regex("\\s+"), " ")

    internal fun errorSnippet(output: String): String =
        output.lineSequence().map { it.trim().removePrefix("❌").trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().take(200)

    /** سؤال/جواب ناجح (محادثة عادية). */
    fun rememberQa(question: String, answer: String, sink: KbSink = defaultSink(), isOn: Boolean = enabled()) {
        if (!isOn) return
        val q = clean(question)
        val a = LionKnowledge.scrub(answer)
        if (q.length < 8 || a.length < 80 || a.startsWith("⚠️") || a.startsWith("❌")) return
        if (LionKnowledge.sensitive(q + "\n" + a) || ToolMarkup.hasMarkup(a)) return
        runCatching { sink("exp", q.take(120), "س: ${q.take(500)}\nج: ${LionKnowledge.trimAnswer(a)}") }
    }

    /** كود فشل فحصه ثم أُصلح: الخطأ والإصلاح درس قابل للاسترجاع. */
    fun rememberFix(question: String, report: String, fixedAnswer: String, sink: KbSink = defaultSink(), isOn: Boolean = enabled()) {
        if (!isOn) return
        val q = clean(question)
        val a = LionKnowledge.scrub(fixedAnswer)
        if (q.length < 8 || report.isBlank() || a.length < 80) return
        val text = "مسألة: ${q.take(300)}\nالخطأ الذي ظهر: ${report.take(300)}\nالإصلاح الناجح: ${LionKnowledge.trimAnswer(a)}"
        if (LionKnowledge.sensitive(text)) return
        runCatching { sink("lesson", "درس كود: ${errorSnippet(report).take(70)}", text) }
    }

    /** جلسة وكيل واحدة: تلتقط (خطأ أداة ← نجاح لاحق) ومهمة اكتملت نظيفة. */
    class Session(
        private val sink: KbSink = defaultSink(),
        private val enabled: () -> Boolean = { LionLessons.enabled() }
    ) {
        private val failed = LinkedHashMap<String, String>()
        private var lessons = 0

        fun onTool(name: String, ok: Boolean, output: String, desc: String) {
            if (!enabled()) return
            if (!ok) {
                failed[name] = errorSnippet(output)
                return
            }
            val err = failed.remove(name) ?: return
            if (lessons >= MAX_LESSONS_PER_RUN) return
            val text = "الأداة $name فشلت بالخطأ: $err\nثم نجحت المحاولة التالية: ${desc.take(200)}\n" +
                "النتيجة: ${errorSnippet(output).take(160)}"
            if (LionKnowledge.sensitive(text)) return
            lessons++
            runCatching { sink("lesson", "درس أداة $name: ${err.take(60)}", text) }
        }

        fun finish(request: String, answer: String, used: Collection<String>, complete: Boolean) {
            if (!enabled() || !complete || used.isEmpty() || failed.isNotEmpty()) return
            val q = clean(request)
            val a = LionKnowledge.scrub(answer.trim())
            if (q.length < 8 || a.length < 80 || a.startsWith("⚠️") || a.startsWith("❌")) return
            val text = "طلب: ${q.take(400)}\nالأدوات التي نجحت: ${used.distinct().take(12).joinToString("، ")}\n" +
                "النتيجة: ${a.take(500)}"
            if (LionKnowledge.sensitive(text) || ToolMarkup.hasMarkup(a)) return
            runCatching { sink("exp", q.take(120), text) }
        }
    }
}
