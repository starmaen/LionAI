package com.lion.ai.agent

/**
 * آلة حالات واحدة لدورة العمل على مشروع: فهم ← استنساخ ← فرع ← تعديل ← تحقق ← دفع ← بناء ← إصلاح ← دمج.
 *
 * كانت قواعد الدورة موزّعة على أعلام متفرقة داخل حلقة ToolAgent (pushedSinceCi وbuildFailedPending وciMissing
 * وcodeUnverified وcloneMissing...) فتتعارض أحياناً ويُصلَح خطأ فيولّد آخر. هنا مصدر حقيقة واحد:
 *  - [onTool]/[onBuild] يحدّثان المرحلة من نتائج الأدوات الفعلية فقط (لا من كلام النموذج).
 *  - [blockReason] بوابة واحدة للخطوات التي يمنعها ترتيب الدورة (الدمج قبل نجاح البناء).
 *  - [directive] «الخطوة التالية» الوحيدة التي يُبلَّغ بها المزود، فلا تصله توجيهات متضاربة.
 * صفّ خالص بلا اعتماد على أندرويد، فيُختبر بوحدة اختبار عادية.
 */
internal class PhaseTracker {
    enum class Phase(val label: String) {
        UNDERSTAND("فهم"), CLONED("استنساخ"), BRANCHED("فرع"), EDITING("تعديل"),
        VERIFIED("تحقق"), PUSHED("دفع"), BUILD_FAILED("إصلاح البناء"), BUILD_OK("بناء ناجح"), MERGED("دمج")
    }

    var phase: Phase = Phase.UNDERSTAND
        private set
    var cloned = false
        private set
    var branched = false
        private set
    var prOpened = false
        private set
    private var verified = true
    private var ciMissing = false
    private var changed = false
    private var unverifiedPush = false
    private var buildBroken = false

    /** دُفعت تعديلات ولم يتأكد نجاح بنائها بعد (ولا يوجد ما يدل أن المستودع بلا CI). يبقى صحيحاً حتى لو عُدّلت ملفات بعد الدفع. */
    val awaitingCi: Boolean get() = unverifiedPush && !ciMissing

    /** آخر نتيجة بناء حقيقية فاشلة ولم تُستبدل بنتيجة أحدث (الفشل الأقدم من دفعتنا لا يُحسب). */
    val buildFailed: Boolean get() = buildBroken

    /** المرحلة التي تغيّرت منذ آخر استدعاء (للسجل الحي)، أو null. */
    fun takeChange(): Phase? = if (changed) { changed = false; phase } else null

    private fun go(p: Phase) { if (p != phase) { phase = p; changed = true } }

    fun onTool(name: String, ok: Boolean, dryRun: Boolean = false, localMutation: Boolean = false, verifyTool: Boolean = false) {
        if (!ok) return
        val tool = name.removePrefix("github_")
        when {
            tool == "clone" -> { cloned = true; go(Phase.CLONED) }
            tool == "create_branch" -> { branched = true; go(Phase.BRANCHED) }
            tool == "create_pr" -> prOpened = true
            tool == "merge_pr" -> { unverifiedPush = false; go(Phase.MERGED) }
            tool in PUSH && !dryRun -> { verified = true; unverifiedPush = true; go(Phase.PUSHED) }
            localMutation -> { verified = false; go(Phase.EDITING) }
            verifyTool -> { verified = true; if (phase == Phase.EDITING) go(Phase.VERIFIED) }
        }
    }

    /** نتيجة بناء حقيقية: [stale] = فشل أقدم من آخر دفعة لنا (لا يخصّنا). */
    fun onBuild(passed: Boolean, failed: Boolean, noRun: Boolean, stale: Boolean = false) {
        buildBroken = failed && !stale && !noRun
        when {
            noRun -> ciMissing = true
            passed -> { unverifiedPush = false; go(Phase.BUILD_OK) }
            failed && !stale -> go(Phase.BUILD_FAILED)
        }
    }

    /** سبب منع صريح لخطوة يمنعها ترتيب الدورة، أو null. المنع لا يغيّر شيئاً ولا يُحسب «غير مؤكد». */
    fun blockReason(name: String): String? {
        if (name.removePrefix("github_") != "merge_pr") return null
        return when {
            phase == Phase.PUSHED && !ciMissing ->
                "⛔ لا دمج قبل نجاح البناء: دُفعت تعديلات ولم يُتحقق من بنائها. نفّذ github_wait_run أولاً، ولا تدمج إلا عند النجاح."
            phase == Phase.BUILD_FAILED ->
                "⛔ لا دمج والبناء فاشل. شخّص بـ build_diagnose (أو github_run_logs)، صحّح، ادفع للفرع نفسه، ثم github_wait_run."
            else -> null
        }
    }

    /** «الخطوة التالية» الوحيدة المتسقة مع الحالة الفعلية، أو نص فارغ إن لم يلزم توجيه. */
    fun directive(): String = when (phase) {
        Phase.EDITING -> "المرحلة: تعديل. التالي: تحقّق (code_doctor أو gate_run) قبل الدفع."
        Phase.VERIFIED -> "المرحلة: تحقق ناجح. التالي: github_push_workspace (dry_run أولاً) إلى فرع العمل."
        Phase.PUSHED -> if (ciMissing) "" else "المرحلة: دفع. التالي: github_wait_run لمتابعة البناء، ولا تعلن الاكتمال قبل نتيجته."
        Phase.BUILD_FAILED -> "المرحلة: إصلاح البناء. التالي: build_diagnose على السجل، صحّح الأخطاء دفعة واحدة، ادفع للفرع نفسه، ثم github_wait_run."
        Phase.BUILD_OK -> if (prOpened) "المرحلة: بناء ناجح. التالي: github_merge_pr إن كان الدمج مطلوباً، وإلا لخّص النتيجة."
            else "المرحلة: بناء ناجح. التالي: github_create_pr ثم الدمج إن كان مطلوباً، وإلا لخّص النتيجة."
        else -> ""
    }

    private companion object {
        val PUSH = setOf("push_workspace", "commit_files", "write_file", "delete_file")
    }
}
