package com.lion.ai.agent

import android.content.SharedPreferences
import com.lion.ai.core.MergeIntent

/**
 * خطة العمل الثابتة التسلسل لمهام المشاريع، تُشتق من طلب المستخدم وتُعلَّم آلياً من نتائج الأدوات الفعلية.
 *
 *  - [template]: بنود الخطة بحسب الحاجة (سؤال فقط = بلا خطة، بلا بناء/بلا دمج = تُحذف بنودها).
 *  - [tick]/[autoTick]: ✅ لكل بند تحقق فعلاً (استنساخ، فرع، تعديل، تحقق، دفع، PR، بناء، دمج) من [PhaseTracker]،
 *    فلا تعتمد العلامة على ادّعاء النموذج، ولا تتراجع علامة بعد وضعها.
 *
 * كل بند يبدأ باسمه ثم نقطتين («استنساخ: ...»)؛ الاسم هو مفتاح الربط بالمرحلة، فلا يغيّره المزود.
 * صفّ خالص بلا اعتماد على أندرويد عدا SharedPreferences في [autoTick]، و[template]/[tick] تُختبر بوحدة عادية.
 */
internal object WorkPlan {
    private val GITHUB = Regex(
        "(?i)github|مستودع|ريبو|\\brepo\\b|\\bPR\\b|pull\\s*request|بول\\s*ريكوست|actions|workflow|فرع|\\bbuild\\b|بناء|ادمج|دمج"
    )
    private val BUILD_FAILED = Regex("(?i)فشل|فاشل|failed|failure|خطأ\\s*(?:في\\s*)?(?:ال)?بناء")
    private val NO_BUILD = Regex("(?i)(?:بدون|دون|بلا|من\\s*غير)\\s*(?:ال)?بناء|no\\s+build")

    private const val CLONE = "استنساخ"
    private const val DIAG = "تشخيص"
    private const val READ = "قراءة"
    private const val BRANCH = "فرع"
    private const val EDIT = "تعديل"
    private const val VERIFY = "تحقق"
    private const val PUSH = "دفع"
    private const val PR = "PR"
    private const val BUILD = "بناء"
    private const val MERGE = "دمج"
    private const val FINISH = "ختام"

    /** مفتاح البند = ما قبل أول نقطتين. */
    fun key(text: String): String = text.substringBefore(':').trim()

    fun template(request: String): List<TodoPlan.Item> {
        if (request.isBlank() || WriteIntent.isReadOnlyRequest(request)) return emptyList()
        val steps = mutableListOf<Pair<String, String>>()
        if (!GITHUB.containsMatchIn(request)) {
            steps += READ to "اقرأ الملفات اللازمة دفعة واحدة ولا تُعد قراءتها"
            steps += EDIT to "نفّذ كل المطلوب دفعة واحدة بأصغر تغيير كافٍ"
            steps += VERIFY to "تحقق من النتيجة (gate_run أو code_doctor أو file_diff)"
            steps += FINISH to "لخّص النتيجة الفعلية و task_complete"
        } else {
            // LION-CLONE-FAIL-6: مهام إصلاح البناء تُستنسَخ من فرع البناء الفاشل لا الافتراضي؛
            // كان الاستنساخ من الفرع الافتراضي يجعل المزود يصلح كوداً لا يحوي التراجع المطلوب
            // ثم يدفع إلى فرع فشل آخر فيعود الخطأ نفسه (نمطٍ لاحظناه في دورة بناء 1044).
            val fixBuild = BUILD_FAILED.containsMatchIn(request)
            steps += CLONE to if (fixBuild)
                "github_clone مرة واحدة على فرع البناء الفاشل (head_branch من نتيجة github_wait_run/build_diagnose) لا الافتراضي، أول فعل على المستودع"
            else
                "github_clone مرة واحدة، أول فعل على المستودع (لا قراءة عن بُعد قبله)"
            if (fixBuild) steps += DIAG to
                "build_diagnose مرة واحدة: خذ المهمة الفاشلة والأدلة الحرفية (expected/actual) وحدد الجذر قبل أي تعديل"
            steps += READ to "اقرأ من النسخة المستنسخة ما يلزم دفعة واحدة ولا تُعد القراءة"
            steps += BRANCH to "github_create_branch لفرع عمل قبل أي تعديل"
            steps += EDIT to "كل الإصلاحات دفعة واحدة داخل النسخة المستنسخة"
            steps += VERIFY to "gate_run أو code_doctor"
            steps += PUSH to "github_push_workspace (dry_run ثم فعلي) إلى فرع العمل"
            steps += PR to "تأكد من وجود PR للفرع (البناء لا يعمل على الفرع بدونه)"
            if (!NO_BUILD.containsMatchIn(request)) {
                steps += BUILD to "github_wait_run على الفرع حتى النجاح؛ عند الفشل شخّص وأصلح دفعة وادفع للفرع نفسه"
            }
            if (!MergeIntent.forbidden(request)) {
                steps += MERGE to "github_merge_pr بعد نجاح البناء: بطاقة موافقة للمستخدم أو دمج مباشر إن أجازه"
            }
        }
        return steps.mapIndexed { i, (k, d) ->
            TodoPlan.Item("$k: $d", if (i == 0) "in_progress" else "pending")
        }
    }

    /** نص خطة جاهزة للنسخ في استدعاء todo_write (يُضاف إلى رسالة رفض التعديل بلا خطة). فارغ إن لم تلزم خطة. */
    fun suggestion(request: String): String {
        val items = template(request)
        if (items.isEmpty()) return ""
        val json = items.joinToString(",") { """{"text":"${it.text}","status":"${it.status}"}""" }
        return """[[TOOL]]{"name":"todo_write","args":{"items":[$json]}}[[/TOOL]]"""
    }

    private fun isDone(k: String, t: PhaseTracker): Boolean? {
        val p = t.phase.ordinal
        return when (k) {
            CLONE -> t.cloned
            BRANCH -> t.branched || p >= PhaseTracker.Phase.PUSHED.ordinal
            READ -> t.hasReads && p >= PhaseTracker.Phase.EDITING.ordinal
            EDIT, VERIFY -> p >= PhaseTracker.Phase.VERIFIED.ordinal
            PUSH -> p >= PhaseTracker.Phase.PUSHED.ordinal
            PR -> t.prOpened
            BUILD -> t.phase == PhaseTracker.Phase.BUILD_OK || t.phase == PhaseTracker.Phase.MERGED
            MERGE -> t.phase == PhaseTracker.Phase.MERGED
            else -> null // تشخيص/ختام: يحدّثها المزود بنفسه
        }
    }

    /** الخطة بعد وضع علامات التنفيذ، أو null إن لم يتغير شيء. لا تتراجع علامة ✅، وبند واحد فقط in_progress. */
    fun tick(items: List<TodoPlan.Item>, t: PhaseTracker): List<TodoPlan.Item>? {
        var newlyDone = false
        var out = items.map {
            if (it.status != "done" && isDone(key(it.text), t) == true) { newlyDone = true; it.copy(status = "done") } else it
        }
        // لا تعليم إلا عند تقدّم فعلي في بند من الخطة الثابتة؛ خطط المزود الحرّة تبقى بيده.
        if (!newlyDone) return null
        val firstOpen = out.indexOfFirst { it.status != "done" }
        // ملاحظة detekt: ExplicitItLambdaParameter يمنع تسمية معامل lambda بـ it، لذا الاسم item.
        out = out.mapIndexed { i, item ->
            when {
                item.status == "done" -> item
                i == firstOpen -> item.copy(status = "in_progress")
                item.status == "in_progress" -> item.copy(status = "pending")
                else -> item
            }
        }
        return out
    }

    /** يحمّل خطة المحادثة ويعلّمها ويحفظها؛ يعيد الخطة الجديدة عند التغيير فقط (لتُعرض للمستخدم). */
    fun autoTick(prefs: SharedPreferences, chatId: String, t: PhaseTracker): List<TodoPlan.Item>? {
        if (chatId.isBlank()) return null
        val items = TodoPlan.load(prefs, chatId)
        if (items.isEmpty()) return null
        val next = tick(items, t) ?: return null
        TodoPlan.save(prefs, chatId, next)
        return next
    }
}
