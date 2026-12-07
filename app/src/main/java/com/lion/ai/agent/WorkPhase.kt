package com.lion.ai.agent

import com.lion.ai.core.MergeIntent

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
/** بناء التطبيق أولاً عند وجود CodeQL أو فحوص مستقلة على الفرع نفسه. */
internal fun buildWorkflows(workflows: List<Pair<Long, String>>): List<Pair<Long, String>> =
    workflows.filter { Regex("(?i)\\bbuild\\b|بناء").containsMatchIn(it.second) }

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
    private var localDirty = false
    private var ciMissing = false
    private var changed = false
    private var unverifiedPush = false
    private var buildBroken = false
    /** تعديل محلي ناجح لم يُتحقق منه بعد بأداة فحص: يمنع الدفع حتى يجتاز code_doctor/gate_run (لا رفع قبل التحقق). */
    private var unverifiedEdit = false
    private val cloneTargets = mutableSetOf<String>()
    /** عدد مرات منع كل بوابة ميكانيكية؛ بعد [GATE_LIMIT] تُرفع البوابة بدل دوران بلا نهاية (سبب حلقة استنساخ/تعديل/فحص). */
    private val gateHits = mutableMapOf<String, Int>()
    /**
     * دورات «إصلاح البناء» المنتهية بفشل. كل بناء فاشل يزيد العداد؛ بعد [BUILD_FIX_LIMIT] يتوقف التوجيه
     * عن طلب دورة إصلاح جديدة ويوجّه للتوقف الصادق — كان دوران diagnose/fix/push/fail يستهلك ميزانية
     * الساعة كاملة بلا تقدّم لأن الفشل المتكرر لم يكن محسوباً على الإطلاق.
     */
    var buildFixCycles = 0
        private set

    fun recordBlock(name: String) {
        val tool = name.removePrefix("github_")
        val key = when {
            tool == "push_workspace" -> "push"
            tool in LOCAL_EDITS -> "edit"
            else -> return
        }
        gateHits[key] = (gateHits[key] ?: 0) + 1
    }

    /** فرع العمل موجود فعلاً (فشل create_branch لأنه قائم، أو نسخة على فرع عمل): تُرفع بوابة «لا تعديل إلا على فرع». */
    fun markBranched() { branched = true; if (phase == Phase.UNDERSTAND || phase == Phase.CLONED) go(Phase.BRANCHED) }

    /** PR فُتح تلقائياً أثناء الدفع (BranchFlow.afterWrite): يمنع طلب create_pr ثانية ويُبقي الخطوة التالية صحيحة. */
    fun notePrOpened() { prOpened = true }

    fun rememberClone(target: String) { if (target.isNotBlank()) cloneTargets.add(target) }
    fun alreadyCloned(target: String): Boolean = target.isNotBlank() && target in cloneTargets

    /** دُفعت تعديلات ولم يتأكد نجاح بنائها بعد (والبحث بلا نتيجة لا يثبت غياب CI). يبقى صحيحاً حتى لو عُدّلت ملفات بعد الدفع. */
    val awaitingCi: Boolean get() = unverifiedPush

    /** بحث CI انتهى بلا عملية بناء: بوابة الـCI لا تُلزم حينها. كان هذا العلم داخلياً فتُمرَّر false دائماً. */
    val ciMissingKnown: Boolean get() = ciMissing

    /** آخر نتيجة بناء حقيقية فاشلة ولم تُستبدل بنتيجة أحدث (الفشل الأقدم من دفعتنا لا يُحسب). */
    val buildFailed: Boolean get() = buildBroken

    /** المرحلة التي تغيّرت منذ آخر استدعاء (للسجل الحي)، أو null. */
    fun takeChange(): Phase? = if (changed) { changed = false; phase } else null

    /** عدد القراءات الناجحة الفعلية (ملف/بحث/شجرة/ويب): يمنع تعليم بند «قراءة» منجزاً بلا قراءة واحدة. */
    var readCalls = 0
        private set
    val hasReads: Boolean get() = readCalls > 0

    private fun go(p: Phase) { if (p != phase) { phase = p; changed = true } }

    fun onTool(name: String, ok: Boolean, dryRun: Boolean = false, localMutation: Boolean = false, verifyTool: Boolean = false) {
        if (!ok) return
        val tool = name.removePrefix("github_")
        when {
            tool == "clone" -> { cloned = true; go(Phase.CLONED) }
            tool == "create_branch" -> { branched = true; go(Phase.BRANCHED) }
            tool == "create_pr" -> prOpened = true
            tool == "merge_pr" -> { unverifiedPush = false; go(Phase.MERGED) }
            tool in PUSH && !dryRun -> { localDirty = false; buildBroken = false; unverifiedPush = true; unverifiedEdit = false; ciMissing = false; go(Phase.PUSHED) }
            tool in READS -> readCalls++
            localMutation -> { localDirty = true; unverifiedEdit = true; go(Phase.EDITING) }
            verifyTool -> { unverifiedEdit = false; if (phase == Phase.EDITING) go(Phase.VERIFIED) }
        }
    }

    /** نتيجة بناء حقيقية: [stale] = فشل أقدم من آخر دفعة لنا (لا يخصّنا). */
    fun onBuild(passed: Boolean, failed: Boolean, noRun: Boolean, stale: Boolean = false) {
        if (stale) return
        when {
            noRun -> ciMissing = true
            failed -> { buildBroken = true; buildFixCycles++; ciMissing = false; go(Phase.BUILD_FAILED) }
            passed -> { buildBroken = false; ciMissing = false; unverifiedPush = false; go(Phase.BUILD_OK) }
        }
    }

    /** سبب منع صريح لخطوة يمنعها ترتيب الدورة، أو null. المنع لا يغيّر شيئاً ولا يُحسب «غير مؤكد». */
    fun blockReason(name: String): String? {
        val tool = name.removePrefix("github_")
        // بوابة «لا رفع قبل التحقق»: تعديل محلي لم يجتز code_doctor/gate_run بعد لا يُدفع.
        // (dry_run يتأثر أيضاً: رسالة المنع توجّه للتحقق أولاً، وبعده يمر dry_run والفعلي معاً.)
        if (tool == "push_workspace" && unverifiedEdit && (gateHits["push"] ?: 0) < GATE_LIMIT) {
            return "⛔ لا رفع قبل التحقق: عدّلتَ ملفات لم تُفحص بعد. استدعِ code_doctor أو gate_run على التعديل، " +
                "وبعد نجاح الفحص أعد github_push_workspace (dry_run أولاً ثم فعلي) إلى فرع العمل."
        }
        // بوابة «لا تعديل إلا على فرع عمل»: أي تعديل داخل نسخة مستنسخة قبل إنشاء الفرع يُمنع ميكانيكياً
        // (بروتوكول المشروع: استنساخ ← فرع ← تعديل ← تحقق ← دفع). بعدها يمر التعديل كما هو.
        if (tool in LOCAL_EDITS && cloned && !branched && (gateHits["edit"] ?: 0) < GATE_LIMIT) {
            return "⛔ لا تعديل خارج فرع عمل: أنشئ أولاً فرع عمل بـ github_create_branch ثم أعد التعديل داخل النسخة المستنسخة. " +
                "(بروتوكول المشروع: استنساخ ← فرع ← تعديل ← تحقق ← دفع ← PR ← بناء)."
        }
        if (tool != "merge_pr") return null
        return when {
            buildBroken ->
                "⛔ لا دمج والبناء فاشل. شخّص بـ build_diagnose، صحّح، ادفع للفرع نفسه، ثم تابع البناء."
            unverifiedPush ->
                "⛔ لا دمج قبل نجاح بناء الدفعة الحالية. أنشئ PR أو شغّل CI إن لم توجد عملية، ثم github_wait_run."
            localDirty -> "⛔ لا دمج مع تعديلات محلية لم تُتحقق وتُدفع بعد."
            else -> null
        }
    }

    /** «الخطوة التالية» الوحيدة المتسقة مع الحالة الفعلية، أو نص فارغ إن لم يلزم توجيه. */
    fun directive(): String = when (phase) {
        Phase.EDITING -> "المرحلة: تعديل. التالي: تحقّق (code_doctor أو gate_run) قبل الدفع."
        Phase.VERIFIED -> "المرحلة: تحقق ناجح. التالي: github_push_workspace (dry_run أولاً) إلى فرع العمل."
        Phase.PUSHED -> when {
            !prOpened -> "المرحلة: دفع. التالي: افتح PR للفرع الآن (github_create_pr)؛ البناء لا يعمل على الفرع بدونه، ثم github_wait_run. لا تطلب من المستخدم تشغيل البناء يدوياً."
            ciMissing -> "لم تُعثر عملية بناء: شغّل github_dispatch على الفرع ثم انتظر نتيجتها؛ غياب التشغيل ليس دليلاً على غياب CI."
            else -> "المرحلة: دفع. التالي: github_wait_run لمتابعة البناء على الفرع، ولا تعلن الاكتمال قبل نتيجته."
        }
        Phase.BUILD_FAILED -> if (buildFixCycles > BUILD_FIX_LIMIT)
            "⚠️ فشل البناء ${buildFixCycles} مرات رغم الإصلاحات. توقف الآن: أبلغ المستخدم بالخطأ الحرفي المتبقي وما جُرّب " +
                "والسبب الأرجح ونقطة الاستئناف، ولا تبدأ دورة إصلاح جديدة بلا دليل جديد — الدوران بلا معلومة جديدة هدر."
        else
            "المرحلة: إصلاح البناء. التالي: build_diagnose على السجل، خذ الأدلة الحرفية (expected/actual) وحدد الجذر، " +
                "صحّح الأخطاء دفعة واحدة، ادفع للفرع نفسه، ثم github_wait_run."
        Phase.BUILD_OK -> {
            val pre = if (prOpened) "" else "github_create_pr أولاً، ثم "
            "المرحلة: بناء ناجح. التالي: " + pre + "github_merge_pr مباشرة: تظهر للمستخدم بطاقة موافقة واضحة " +
                "(أو يُدمج فوراً إن أجاز الدمج). لا تكتفِ بسؤاله نصاً، وتجاوزه إن نهى المستخدم عن الدمج."
        }
        else -> ""
    }

    private var stepNudges = 0
    private val repeats = mutableMapOf<String, Int>()

    /**
     * خطوة طلبها المستخدم صراحةً ولم تُنفَّذ بعد، أو null. هذه الحلقة المفقودة: بعد دفع أو نجاح بناء كان المزود
     * يكتب ملخصاً ويتوقف دون فتح PR أو دمجه مع أن المستخدم طلبهما. تنبيه حتى 3 مرات، ثم إنذار أخير صريح
     * مرة واحدة، بعدها يُترك الختام (لا حلقة دوران لا نهاية).
     * [used] أسماء الأدوات التي استُدعيت في هذه المهمة.
     */
    fun requiredStep(request: String, used: Collection<String>): String? {
        if (stepNudges >= 4) return null
        val pushed = used.any { it.removePrefix("github_") in PUSH }
        val prDone = prOpened || "github_create_pr" in used
        var step = when {
            pushed && !prDone && (PR_REQUEST.containsMatchIn(request) || ciMissing) ->
                "لم تكتمل المهمة: لا يوجد PR للفرع، والبناء لا يعمل على الفرع بدونه. استدعِ github_create_pr الآن من فرع العمل إلى الفرع الافتراضي، ثم تابع البناء بـ github_wait_run."
            phase == Phase.BUILD_OK && prDone && "github_merge_pr" !in used && MergeIntent.requested(request) ->
                "لم تكتمل المهمة: نجح البناء وطلب المستخدم الدمج صراحةً ولم تستدعِ github_merge_pr بعد. استدعِه الآن للـ PR نفسه " +
                    "(ستظهر بطاقة موافقة)، ثم أكمل ما بقي من خطواته (مثل حذف الفرع) وأعطِ الملخص النهائي."
            phase == Phase.BUILD_OK && prDone && "github_merge_pr" !in used && !MergeIntent.forbidden(request) ->
                "نجح البناء على فرع العمل. استدعِ github_merge_pr للـ PR الآن لتظهر للمستخدم بطاقة موافقة على الدمج " +
                    "(لا يُدمج شيء دون موافقته)، بدل الاكتفاء بسؤاله نصاً، ثم أعطِ الملخص مع رابط PR."
            else -> null
        }
        if (step != null) {
            stepNudges++
            if (stepNudges >= 4) step += "\n⛔ إنذار أخير: هذه الخطوة طلِبت صراحةً ولم تُنفَّذ رغم ثلاث توجيهات، ولن تُذكَّر بعدها. " +
                "نفّذها الآن، أو أعلن صراحةً في ملخصك النهائي أنك تركتها وسبب تركها."
        }
        return step
    }

    /** تذييل لقراءة مكررة تعيد النتيجة المحفوظة نفسها: يوجّه إلى بديل بدل تكرار أعمى (كانت القراءة نفسها تتكرر 4 مرات). */
    fun repeatHint(key: String): String {
        val n = (repeats[key] ?: 0) + 1
        repeats[key] = n
        val next = directive().let { if (it.isBlank()) "" else "\n$it" }
        return "\n\n⚠️ هذه القراءة نفسها تتكرر ($n) ولن تعطيك جديداً. حدّد الموضع بـ file_search ثم اقرأ نطاق start_line مختلفاً، " +
            "أو انتقل إلى الخطوة التالية في مهمتك بدل إعادة القراءة." + next
    }

    private companion object {
        const val GATE_LIMIT = 2
        /** سقف دورات إصلاح البناء قبل التوجيه للتوقف الصادق (كل فشل بناء = دورة). */
        const val BUILD_FIX_LIMIT = 3
        val PUSH = setOf("push_workspace", "commit_files", "write_file", "delete_file")
        /** أدوات القراءة الفعلية (ملف/بحث/شجرة/ويب) التي تُحسب لبند «قراءة» في الخطة. */
        val READS = setOf(
            "file_read", "read_file", "file_search", "file_tree", "list_dir",
            "search_code", "web_search", "web_fetch"
        )
        /** أدوات التعديل المحلي داخل نسخة المستودع المستنسخة: تُمنع قبل إنشاء فرع العمل (بوابة «لا تعديل إلا على الفرع»). */
        val LOCAL_EDITS = setOf(
            "file_write", "write_file", "file_append", "file_edit", "file_apply_patch",
            "file_delete", "file_move", "file_copy", "file_mkdir", "file_unzip", "code_patch"
        )
        val PR_REQUEST = Regex(
            "(?:\\bPR\\b|pull\\s*request|بول\\s*ريكوست|طلب\\s*(?:سحب|دمج))", RegexOption.IGNORE_CASE
        )
    }
}
