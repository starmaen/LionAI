package com.lion.ai.agent

/**
 * LION-LEDGER — دفتر عمل واحد يحوّل «الوكيل الذي يدور في حلقة» إلى وكيل ذي مسار محدد.
 *
 * ── المشكلة التي يحلّها (من الكود الفعلي، لا من الظن) ──
 * الحلقة في [ToolAgent] كانت تقرّر ما تفعله من ثلاث عدادات منفصلة ومتشابكة:
 *   1) `WorkPhase.PhaseTracker` (مرحلة تقريبية: UNDERSTAND/CLONED/EDITING…)
 *   2) `sameResultTally` (تكرار النتيجة نفسها)
 *   3) `gateHits` (مرات منع بوابة ميكانيكية)
 * فلا يوجد مكان واحد يعرف «ما أُنجز فعلاً»، ولذلك:
 *   • عملية استنساخ تُعاد لأن أحد العدادات لم يسجّلها في المرحلة،
 *   • قراءة تُكرَّر لأن التلميح يصل بعد الاستدعاء لا قبله،
 *   • فرع أُنشئ ثم «نُسي» بعد تبديل المزوّد فتُعاد خطوة الإنشاء،
 *   • ولا شيء يوقف الدوران بقرار صريح بعد محاولتين — فيمضي ساعتان في عمل يستغرق عشر دقائق.
 *
 * ── الحل ──
 * دفتر نقّي (بلا أندرويد وبلا شبكة) يستقبل **كل** خطوة أداة (نجحت/فشلت/مُنعت) ويحتفظ بـ:
 *   • عقد المهمة [Goal] (هدف + معايير قبول + نمط العمل)
 *   • العمليات المنجزة [o] مع بصمتها (idempotency): إعادة العملية نفسها تُرد فوراً بلا تنفيذ
 *   • سجل الملفات [files] (آخر بصمة لكل ملف: هل تغيّر؟ هل فُحص؟ هل دُفع؟)
 *   • عدّاد المحاولات لكل (أداة + هدف) وقرار صريح بعد [MAX_SAME_TARGET]
 *   • سبب التوقف النهائي [stopReason] — قرار واحد مفهوم بدل نثر
 *
 * كل الدوال نقية وحتمية (`now` يُمرَّر صراحةً)، فتُختبر على JVM بلا جهاز.
 */
class WorkLedger {

    /** نمط العمل: يحدّد ما هو «تقدّم» وما هي الأدوات المسموحة أصلاً. */
    enum class Mode(val id: String, val label: String) {
        /** قراءة/اطلاع/مقترحات: لا كتابة، لا دفع، لا بناء. */
        READ_ONLY("read", "قراءة ومقترحات"),

        /** تنفيذ كامل: استنساخ ← فرع ← تعديل ← فحص ← بناء ← دفع ← PR. */
        EXECUTE("execute", "تنفيذ كامل"),

        /** الوسائط (بحث/بث/تحميل): مسار منفصل لا يمسّ المستودع. */
        MEDIA("media", "وسائط وبث");

        companion object {
            fun of(raw: String?): Mode = values().firstOrNull { it.id == raw } ?: EXECUTE
        }
    }

    /** أنواع العمليات التي لا معنى لتكرارها في الجلسة نفسها (idempotency). */
    enum class Op(val id: String, val label: String) {
        CLONE("clone", "استنساخ المستودع"),
        BRANCH("branch", "إنشاء فرع العمل"),
        READ("read", "قراءة ملف"),
        SEARCH("search", "بحث/إستطلاع"),
        EDIT("edit", "تعديل ملف"),
        VERIFY("verify", "فحص/تحقق"),
        BUILD("build", "بناء"),
        PUSH("push", "دفع"),
        PR("pr", "فتح طلب دمج"),
        MERGE("merge", "دمج"),
        MEDIA("media", "وسائط/بث");

        companion object {
            /** ربط اسم الأداة (بعد إزالة `github_`) بنوع العملية؛ null = ليست عملية تُسجَّل. */
            fun of(tool: String): Op? = when (tool.removePrefix("github_")) {
                "clone" -> CLONE
                "create_branch", "switch_branch" -> BRANCH
                "file_read", "file_read_many", "github_get_file", "github_read_file",
                "file_search", "file_stat", "repo_map", "file_tree" -> READ
                "site_search", "web_search", "web_fetch", "mcp_call", "tools_schema" -> SEARCH
                "file_write", "file_edit", "file_patch", "apply_diff", "file_delete" -> EDIT
                "code_doctor", "gate_run", "file_verify", "build_diagnose", "secret_scan",
                "dependency_audit", "shell_run" -> VERIFY
                "build", "gradle", "android_build", "android_install", "toolchain_install" -> BUILD
                "push_workspace", "create_or_update_file", "commit", "push" -> PUSH
                "create_pr", "open_pr", "pr_files" -> PR
                "merge_pr" -> MERGE
                "media_search", "media_present", "media_fetch", "media_download", "site_stream" -> MEDIA
                else -> null
            }
        }
    }

    /** معيار قبول واحد: نصّه، وهل تحقّق (بدليل أداة). */
    data class Criterion(val text: String, val met: Boolean = false, val evidence: String = "")

    /**
     * عقد المهمة: ما نريد تحقيقه بالضبط قبل لمس أي ملف.
     * يُعرض على النموذج في كل خطوة، فلا ينسى الهدف في منتصف الطريق، ويُستخدم للقرار النهائي:
     * «المهمة اكتملت» تعني معايير محقّقة بأدلة، لا مجرد رد يقول تم.
     */
    data class Goal(
        val text: String,
        val criteria: List<Criterion> = emptyList(),
        val mode: Mode = Mode.EXECUTE,
        val repo: String = "",
        val branch: String = "",
        val startedAt: Long = 0L
    ) {
        val metCount: Int get() = criteria.count { it.met }
        val allMet: Boolean get() = criteria.isNotEmpty() && criteria.all { it.met }
    }

    /** عملية منجزة (أو محاولة فاشلة) مع بصمتها. */
    data class Entry(
        val op: Op,
        /** بصمة العملية: ما يجعل تكرارها بلا معنى («clone:owner/repo» أو «read:app/a.kt»). */
        val key: String,
        val tool: String,
        val ok: Boolean,
        val at: Long,
        val summary: String = ""
    )

    /** حالة ملف واحد داخل الجلسة. */
    data class FileState(
        val path: String,
        var changed: Boolean = false,
        var verified: Boolean = false,
        var pushed: Boolean = false,
        var lastTool: String = ""
    )

    var goal: Goal = Goal("")
        private set

    private val entries = ArrayList<Entry>()
    private val files = LinkedHashMap<String, FileState>()
    /** (أداة|هدف) ← عدد المحاولات غير المثمرة. */
    private val attempts = HashMap<String, Int>()
    /** توقف نهائي صريح (سبب مقروء) — بعدها لا تُقبل عمليات جديدة. */
    @Volatile
    var stopReason: String = ""
        private set

    /** آخر ما نُفّذ فعلاً، يُعرض للمستخدم وللنموذج. */
    val last: Entry? get() = entries.lastOrNull { it.ok }

    // ── العقد ──────────────────────────────────────────────────────────────────────────────

    fun open(
        request: String,
        mode: Mode,
        criteria: List<String> = emptyList(),
        repo: String = "",
        branch: String = "",
        now: Long = 0L
    ) {
        goal = Goal(
            text = request.trim(),
            criteria = criteria.map { Criterion(it.trim()) }.filter { it.text.isNotBlank() },
            mode = mode, repo = repo, branch = branch, startedAt = now
        )
        entries.clear()
        files.clear()
        attempts.clear()
        stopReason = ""
    }

    /** تحديث فرع العمل بعد إنشائه فعلاً (لا قبل ذلك). */
    fun branchIs(branch: String) {
        if (branch.isNotBlank()) goal = goal.copy(branch = branch)
    }

    fun repoIs(repo: String) {
        if (repo.isNotBlank()) goal = goal.copy(repo = repo)
    }

    // ── التسجيل ────────────────────────────────────────────────────────────────────────────

    /**
     * تسجيل خطوة. كل خطوة تمر من هنا بالضبط مرة واحدة — نجحت أم فشلت أم مُنعت —
     * فلا يوجد عدّاد موازٍ يعرف شيئاً لا يعرفه الدفتر.
     *
     * @return السبب إن كان هذا التكرار مرفوضاً (فيُعاد للنموذج بلا تنفيذ)، أو null للمتابعة.
     */
    fun record(
        tool: String,
        target: String,
        ok: Boolean,
        now: Long,
        summary: String = "",
        dryRun: Boolean = false
    ): String? {
        val op = Op.of(tool) ?: return null
        val key = keyOf(op, tool, target)
        // عملية تُنجَز مرة واحدة: تكرارها بعد نجاحها مضيعة موثّقة.
        if (op in ONCE && entries.any { it.ok && it.op == op && it.key == key }) {
            return "سبق إنجاز «${op.label}» ($key) بنجاح في هذه الجلسة — لا تُعدها. " +
                "انتقل إلى الخطوة التالية في المسار: " + nextHint()
        }
        if (op in FORBIDDEN_IN_READ_ONLY && goal.mode == Mode.READ_ONLY) {
            return "نمط الجلسة «${goal.mode.label}»: لا ${op.label} — اقرأ واقترح فقط."
        }
        entries.add(Entry(op, key, tool.removePrefix("github_"), ok, now, summary))
        if (ok) {
            when (op) {
                Op.EDIT -> if (target.isNotBlank() && !dryRun) touch(target).changed = true
                // الفحص يتم على مساحة العمل أو على ملف بعينه: الملف المذكور أولاً، وإلا كل المعدَّل.
                Op.VERIFY -> if (target in files) touch(target).verified = true
                    else files.values.filter { it.changed }.forEach { it.verified = true }
                // الدفع يرفع مساحة العمل: كل الملفات المعدّلة صارت مدفوعة (لا ملف وهمي باسم الفرع).
                Op.PUSH -> files.values.filter { it.changed }.forEach { it.pushed = true }
                Op.BRANCH -> branchIs(target.substringAfter(':').ifBlank { target })
                Op.CLONE -> repoIs(target)
                else -> {}
            }
            // نجاح يصفر محاولات نفس الهدف.
            attempts.keys.filter { it.endsWith("|$target") }.forEach { attempts[it] = 0 }
        } else if (target.isNotBlank()) {
            val k = "${tool.removePrefix("github_")}|$target"
            attempts[k] = (attempts[k] ?: 0) + 1
            if (!dryRun && attempts.getValue(k) >= MAX_SAME_TARGET) {
                stopReason = "توقفت: «${tool.removePrefix("github_")}» على «$target» فشلت " +
                    "${attempts.getValue(k)} مرات بنفس المدخلات. مزيد من المحاولات بنفس الطريقة لن ينجح؛ " +
                    "أحتاج قراراً منك (تعديل المدخلات، صلاحية، أو مصدر مختلف)."
            }
        }
        return null
    }

    /** عدّاد رفض «عملية منجزة»: 3 محاولات إعادة ⇒ توقف صريح بدل دوران صامت. */
    private val rejections = HashMap<String, Int>()

    /** يسجّل أن النموذج أعاد عملية منجزة؛ يعيد true إن بلغ حد التوقف. */
    fun noteRepeatRejection(tool: String, key: String): Boolean {
        val k = "${tool.removePrefix("github_")}|$key"
        val n = (rejections[k] ?: 0) + 1
        rejections[k] = n
        if (n >= MAX_REPEAT_REJECTIONS) {
            stopReason = "توقفت: «${tool.removePrefix("github_")}» أُعيد طلبها $n مرات بعد إنجازها. " +
                "المسار الحالي: $key. لن أنفذها مرة أخرى؛ راجع $k أو أكمل من الخطوة التالية."
            return true
        }
        return false
    }

    /** رفض بوابة (لم تُنفَّذ الأداة أصلاً): يُحسب محاولة لكنه لا يلوّث سجل الملفات. */
    fun blocked(tool: String, target: String) {
        val op = Op.of(tool) ?: return
        val k = "${tool.removePrefix("github_")}|$target"
        attempts[k] = (attempts[k] ?: 0) + 1
    }

    /** علامة معيار قبول تحقّق بدليل (من أداة فحص أو بناء ناجح). */
    fun prove(criterionFragment: String, evidence: String) {
        if (criterionFragment.isBlank()) return
        val idx = goal.criteria.indexOfFirst { it.text.contains(criterionFragment) && !it.met }
        if (idx >= 0) {
            val list = goal.criteria.toMutableList()
            list[idx] = list[idx].copy(met = true, evidence = evidence.take(300))
            goal = goal.copy(criteria = list)
        }
    }

    private fun touch(path: String): FileState =
        files.getOrPut(path) { FileState(path) }

    private fun keyOf(op: Op, tool: String, target: String): String = when (op) {
        Op.CLONE, Op.BRANCH -> target
        Op.PUSH -> target.ifBlank { goal.branch }
        Op.MERGE -> goal.branch
        else -> target
    }

    // ── الأسئلة التي تسألها الحلقة ─────────────────────────────────────────────────────────

    fun done(op: Op, target: String = ""): Boolean =
        entries.any { it.ok && it.op == op && (target.isBlank() || it.key == keyOf(op, "", target)) }

    val hasEdits: Boolean get() = files.values.any { it.changed }
    val hasUnverifiedEdits: Boolean get() = files.values.any { it.changed && !it.verified }
    val hasUnpushedEdits: Boolean get() = files.values.any { it.changed && !it.pushed }

    /** ملفات تحتاج فحصاً (عُدّلت ولم تُفحص) — تُذكر بالاسم في التوجيه. */
    fun unverifiedFiles(limit: Int = 5): List<String> =
        files.values.filter { it.changed && !it.verified }.map { it.path }.take(limit)

    fun editedFiles(limit: Int = 8): List<String> = files.values.filter { it.changed }.map { it.path }.take(limit)

    fun attemptCount(tool: String, target: String): Int =
        attempts["${tool.removePrefix("github_")}|$target"] ?: 0

    /** هل يجب التوقف الآن بدل محاولة أخرى؟ (سبب مقروء أو null). */
    fun mustStop(): String? = stopReason.ifBlank { null }

    // ── التوجيه: الخطوة التالية الوحيدة حسب حالة الدفتر ────────────────────────────────────

    /**
     * «الخطوة التالية» كنص واحد. يأتي من حالة الدفتر، لا من تخمين النموذج.
     * تُحقن في تعليمات كل خطوة، فيتقيّد النموذج بالمسار بدل إعادة ما أُنجز.
     */
    fun nextHint(): String = when {
        goal.mode == Mode.READ_ONLY -> if (goal.criteria.any { !it.met })
            "أكمل ما ينقص من معايير القراءة ثم اكتب الخلاصة والمقترحات (لا تعديل ولا دفع)."
        else "اكتب الخلاصة والمقترحات الآن."
        goal.mode == Mode.MEDIA -> "أكمل خطوة الوسائط المطلوبة ثم اعرض النتائج القابلة للتشغيل."
        goal.repo.isBlank() && !done(Op.CLONE) && !goal.repo.contains('/') ->
            "لم يُحدَّد المستودع بعد: اطلبه من المستخدم مرة واحدة (owner/repo) أو استخدم مستودعاً مذكوراً."
        !done(Op.CLONE) && goal.repo.contains('/') ->
            "التالي: استنساخ ${goal.repo} (مرة واحدة فقط) ثم قراءة ما يلزم."
        goal.branch.isBlank() ->
            "التالي: إنشاء فرع عمل واحد واضح الاسم (مثال: fix/<موضوع>) — لا تعديل قبل الفرع."
        hasUnverifiedEdits ->
            "التالي: فحص التعديلات (code_doctor أو gate_run) قبل أي دفع. ملفات لم تُفحص: " +
                unverifiedFiles().joinToString(", ")
        hasUnpushedEdits ->
            "التالي: دفع التعديلات إلى الفرع ${goal.branch} (dry_run أولاً ثم فعلي)."
        done(Op.PUSH) && !done(Op.PR) ->
            "التالي: فتح طلب دمج (PR) من ${goal.branch} إلى الفرع الافتراضي ثم متابعة البناء."
        done(Op.PR) && !done(Op.BUILD) ->
            "التالي: متابعة البناء على الـPR وقراءة السجل عند الفشل."
        goal.allMet -> "كل معايير القبول تحققت بدليل: أعطِ الملخص النهائي معروفاً بروابط ونتائج الفحص."
        else -> "أكمل ما بقي من معايير القبول، أو أعلن صراحةً ما تعذّر وسببه."
    }

    /** لمحة قصيرة تُحقن في تعليمات النظام: عقد + ما أُنجز + ما بقي. */
    fun brief(maxEntries: Int = 8): String = buildString {
        appendLine("📋 عقد المهمة (${goal.mode.label})")
        appendLine("الهدف: " + goal.text.take(400))
        if (goal.criteria.isNotEmpty()) {
            appendLine("معايير القبول:")
            goal.criteria.forEach { c ->
                appendLine("  ${if (c.met) "✅" else "⬜"} ${c.text}" +
                    if (c.evidence.isNotBlank()) " — دليل: ${c.evidence.take(120)}" else "")
            }
        }
        if (entries.isNotEmpty()) {
            appendLine("ما أُنجز فعلاً (لا تُعده):")
            entries.filter { it.ok }.takeLast(maxEntries).forEach { e ->
                appendLine("  ✅ ${e.op.label}" + if (e.key.isNotBlank()) " — ${e.key}" else "")
            }
            entries.filterNot { it.ok }.takeLast(4).forEach { e ->
                appendLine("  ❌ ${e.op.label} فشلت" + if (e.key.isNotBlank()) " — ${e.key}" else "")
            }
        }
        if (files.isNotEmpty()) {
            appendLine("الملفات المعدّلة: " + files.values.filter { it.changed }
                .joinToString(", ") { it.path + if (it.verified) "✓" else "⏳" })
        }
        appendLine("➡️ " + nextHint())
        if (stopReason.isNotBlank()) appendLine("⛔ " + stopReason)
    }.trim()

    /** تقرير نهائي للمستخدم: ما تحقق، ما بقي، وأين وصلنا. */
    fun report(): String = buildString {
        appendLine("📊 تقرير الجلسة — ${goal.mode.label}")
        appendLine("الهدف: " + goal.text.take(300))
        val ok = entries.count { it.ok }
        val fail = entries.count { !it.ok }
        appendLine("الخطوات: $ok ناجحة، $fail فاشلة، ${entries.size} إجمالاً")
        if (goal.criteria.isNotEmpty()) {
            appendLine("معايير القبول: ${goal.metCount}/${goal.criteria.size}")
            goal.criteria.forEach { appendLine("  ${if (it.met) "✅" else "⬜"} ${it.text}") }
        }
        if (files.isNotEmpty()) {
            appendLine("الملفات: " + files.values.joinToString(", ") {
                "${it.path}${if (it.changed) " (معدّل)" else ""}${if (it.verified) " ✓فحص" else ""}${if (it.pushed) " ↑دفع" else ""}"
            })
        }
        if (stopReason.isNotBlank()) appendLine("⛔ " + stopReason)
    }.trim()


    /**
     * استخراج اسم المستودع (owner/repo) من الطلب أو من رابط GitHub — للعقد فقط.
     * لا يخمّن: يعيد "" إن لم يكن مذكوراً، فيطلب الدفتر تحديده مرة واحدة بدل دوران.
     */
    companion object {
    fun repoFrom(text: String): String {
        Regex("""github\.com/([\w.-]+)/([\w.-]+)""").find(text)?.let { m ->
            return m.groupValues[1] + "/" + m.groupValues[2].removeSuffix(".git")
        }
        Regex("""(?<![\w./-])([A-Za-z0-9][\w.-]{1,38})/([A-Za-z0-9][\w.-]{1,60})(?![\w./-])""").find(text)?.let { m ->
            val owner = m.groupValues[1]
            val name = m.groupValues[2]
            // استثناء المسارات الشائعة التي ليست مستودعات
            if (owner.lowercase() in setOf("src", "app", "docs", "http", "https", "www", "com", "org", "net")) return ""
            if (name.contains('.')) return ""
            return "$owner/$name"
        }
        return ""
    }

        /** أقصى محاولات فاشلة لنفس (أداة + هدف) قبل قرار توقف صريح. */
        const val MAX_SAME_TARGET = 2

        /** أقصى مرات إعادة طلب عملية منجزة قبل التوقف. */
        const val MAX_REPEAT_REJECTIONS = 3

        /** عمليات تُنجَز مرة واحدة في الجلسة؛ تكرارها مضيعة موثّقة. */
        val ONCE = setOf(Op.CLONE, Op.BRANCH, Op.PR, Op.MERGE)

        /** عمليات ممنوعة تماماً في نمط القراءة. */
        val FORBIDDEN_IN_READ_ONLY = setOf(Op.EDIT, Op.PUSH, Op.MERGE)

        /**
         * نمط العمل من نص الطلب: قراءة/مراجعة/اقتراح ← READ_ONLY؛ تنفيذ صريح ← EXECUTE.
         * القاعدة: فعل إنشائي قاطع يفتح التنفيذ، وإلا فالسؤال يُقرأ ويُقترح عليه فقط.
         * دالة نقية مقصودة: حتى تبقى العملية القراءة الافتراضية بدل انفجار تنفيذي.
         */
        fun inferMode(request: String, hasRepo: Boolean, explicitExecute: Boolean): Mode {
            val t = TextNorm.forMatch(request)
            if (MEDIA_WORDS.containsMatchIn(t)) return Mode.MEDIA
            if (explicitExecute) return Mode.EXECUTE
            val build = BUILD_VERB.containsMatchIn(t)
            if (build && (hasRepo || REPO_WORD.containsMatchIn(t))) return Mode.EXECUTE
            return if (READ_ONLY_WORDS.containsMatchIn(t) || t.contains('؟') || t.contains('?')) Mode.READ_ONLY
            else if (hasRepo) Mode.EXECUTE else Mode.READ_ONLY
        }

        /** معايير قبول مستنبطة من الطلب (تُصاغ مرة واحدة وتُثبَّت في العقد). */
        fun inferCriteria(request: String, mode: Mode): List<String> {
            val t = TextNorm.forMatch(request)
            val out = LinkedHashSet<String>()
            when (mode) {
                Mode.READ_ONLY -> {
                    out += "قراءة الملفات/المسارات المطلوبة فعلاً (بدليل أداة)"
                    if (t.contains("اقترح") || t.contains("مقترح") || t.contains("خطه") ||
                        t.contains("plan") || t.contains("راي")
                    ) out += "تقديم مقترحات مبنية على ما قُرئ لا على الظن"
                }
                Mode.MEDIA -> {
                    out += "جلب نتائج قابلة للتشغيل (روابط مباشرة لا صفحات واجهة)"
                    out += "إعطاء رابط تشغيل مؤكد واحد على الأقل"
                }
                Mode.EXECUTE -> {
                    out += "تعديل الملفات المطلوبة على فرع عمل (لا على الفرع الافتراضي)"
                    if (t.contains("فحص") || t.contains("اختبار") || t.contains("test") || t.contains("تحقق")) {
                        out += "اجتياز الفحص/الاختبارات بعد التعديل"
                    }
                    if (t.contains("بناء") || t.contains("build") || t.contains("apk")) {
                        out += "بناء ناجح بدليل من سجل البناء"
                    }
                    if (t.contains("ادفع") || t.contains("دفع") || t.contains("push") ||
                        t.contains("pr") || t.contains("دمج")
                    ) {
                        out += "دفع التعديلات وفتح PR"
                    }
                }
            }
            if (out.isEmpty()) out += "إنجاز ما طُلب مع دليل على كل خطوة"
            return out.toList()
        }

        private val BUILD_VERB = Regex(
            "(?:عدل|اصلح|أصلح|اضف|أضف|انشي|أنشئ|انشا|اكتب|طبق|طبق|نفذ|نفّذ|حدث|حدّث|غير|غيّر|احذف|حذف|" +
                "(?:و|ف)?(?:fix|edit|add|create|refactor|implement|update|remove|write))"
        )
        private val READ_ONLY_WORDS = Regex(
            "(?:اقرا|اقرأ|راجع|حلل|اشرح|وضح|لخص|قيم|قارن|اقترح|مقترحات|خطه|خطة|ray|" +
                "read|review|analyz|explain|summari|suggest|proposal|plan|opinion|assess)"
        )
        private val REPO_WORD = Regex("(?:مستودع|ريبو|repo|github|مشروع|project|branch|فرع)")
        private val MEDIA_WORDS = Regex(
            "(?:بث مباشر|بث|مباراه|مباراة|فيلم|مسلسل|اغنيه|أغنية|قناه|قناة|canaat|" +
                "iptv|m3u8|live stream|stream|movie|series|channel)"
        )
    }
}
