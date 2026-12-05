package com.lion.ai.agent

import android.content.Context
import com.lion.ai.core.LionKnowledge
import com.lion.ai.data.ContextHolder
import com.lion.ai.tools.CodeRunner
import com.lion.ai.tools.FileTools
import com.lion.ai.tools.ShellResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * حلقة عمل Lion-1: «افحص فعلاً بدل أن تظن».
 *  - [verify]: يستخرج كتل الكود من الرد ويفحصها بأدوات حقيقية (node/sh/python/JSON) داخل Alpine.
 *  - [difficulty]/[isHard]: تقدير صعوبة الطلب لتصعيد الصعب إلى مزودات المستخدم القوية.
 *  - [needsResearch]: متى نسأل قاعدة المعرفة/الويب قبل الإجابة.
 *  - [teach]: حفظ إجابات المزودات القوية (مع علم التحقق) لبناء بيانات تدريب نظيفة.
 */
internal object LionLoop {
    data class Block(val lang: String, val code: String)
    data class Check(val checked: Boolean, val ok: Boolean, val report: String)

    private val FENCE = Regex("```([A-Za-z0-9+#_-]*)[ \\t]*\\r?\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)

    private val HARD_WORDS = Regex(
        "(architecture|معمارية|تصميم نظام|system design|refactor|إعادة هيكلة|اعادة هيكلة|optimi[sz]e|تحسين الأداء|تحسين الاداء|" +
            "security|ثغرة|concurren|تزامن|race condition|algorithm|خوارزمية|migrat|ترحيل|memory leak|تسريب ذاكرة|deadlock)"
    )
    private val SMALL_TALK = Regex("^(مرحبا|اهلا|أهلا|هلا|السلام|صباح|مساء|شكرا|شكراً|hi|hello|thanks)")

    fun codeBlocks(reply: String): List<Block> =
        FENCE.findAll(reply).map { Block(it.groupValues[1].lowercase(), it.groupValues[2].trimEnd()) }
            .filter { it.code.isNotBlank() }.toList()

    fun verify(
        reply: String,
        runner: (String, String) -> ShellResult? = { lang, code ->
            ContextHolder.peek()?.let { CodeRunner.checkSnippet(it, lang, code) }
        }
    ): Check {
        var checked = false
        val failures = mutableListOf<String>()
        codeBlocks(reply).take(4).forEachIndexed { i, b ->
            val r = runCatching { runner(b.lang, b.code) }.getOrNull() ?: return@forEachIndexed
            checked = true
            if (!r.ok) failures += "كتلة ${i + 1} (${b.lang.ifBlank { "؟" }}): " + r.output.trim().takeLast(300)
        }
        return Check(checked, failures.isEmpty(), failures.joinToString("\n"))
    }

    fun repairPrompt(report: String): String =
        "دور الفاحص: الكود في ردك فشل في الفحص الآلي بهذا الخطأ الحقيقي:\n$report\n" +
            "صحّح الخطأ وأعد الكود كاملاً داخل كتل كود (بلا اختصار) مع سطر واحد يشرح ما أصلحته."

    fun difficulty(task: LionOne.Task, message: String, historyTurns: Int): Int {
        var s = 0
        if (message.length > 700) s += 2 else if (message.length > 300) s += 1
        if (HARD_WORDS.containsMatchIn(message.lowercase())) s += 2
        val questions = message.count { it == '?' || it == '؟' }
        val listItems = Regex("(^|\\n)\\s*(\\d+[.)]|[-•*])").findAll(message).count()
        if (questions >= 3 || listItems >= 4) s += 1
        if (task == LionOne.Task.CODE && FENCE.findAll(message).count() >= 2) s += 1
        if (task == LionOne.Task.REASON) s += 1
        if (historyTurns > 14) s += 1
        return s
    }

    fun isHard(task: LionOne.Task, message: String, historyTurns: Int): Boolean =
        difficulty(task, message, historyTurns) >= 3

    fun needsResearch(task: LionOne.Task, message: String): Boolean {
        val m = message.trim()
        return when (task) {
            LionOne.Task.CODE, LionOne.Task.RESEARCH, LionOne.Task.TEACH, LionOne.Task.REASON -> m.length >= 20
            LionOne.Task.GENERAL ->
                m.length >= 25 && (m.contains('?') || m.contains('؟')) && !SMALL_TALK.containsMatchIn(m.lowercase())
            else -> false
        }
    }

    // ── بيانات «المعلّم»: إجابات المزودات القوية بعد التصفية ───────────────────────────────────────

    private const val SYSTEM = "أنت «أسد» (Lion-1)، مساعد ذكاء اصطناعي عربي متعدد المهام من Star Syria."
    private const val MAX_FILE_BYTES = 3_000_000L

    /** سطر JSONL جاهز للتدريب، أو null إن رفضته مرشحات الأسرار/المزودات/الاعتذار. */
    fun teacherLine(question: String, answer: String, task: LionOne.Task, verified: Boolean, now: Long): String? {
        val q = question.trim().replace(Regex("\\s+"), " ").take(1_500)
        val a = LionKnowledge.scrub(answer).take(6_000)
        if (LionKnowledge.rejection(q, a) != null) return null
        return JSONObject()
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", SYSTEM))
                .put(JSONObject().put("role", "user").put("content", q))
                .put(JSONObject().put("role", "assistant").put("content", a)))
            .put("task", task.name.lowercase())
            .put("verified", verified)
            .put("at", now)
            .toString()
    }

    fun teach(question: String, answer: String, task: LionOne.Task, verified: Boolean) {
        runCatching {
            val ctx: Context = ContextHolder.peek() ?: return
            val line = teacherLine(question, answer, task, verified, System.currentTimeMillis()) ?: return
            val dir = File(FileTools.root(ctx), "lion-training").apply { mkdirs() }
            val file = File(dir, "teacher.jsonl")
            if (file.length() > MAX_FILE_BYTES) return
            file.appendText(line + "\n")
        }
    }
}
