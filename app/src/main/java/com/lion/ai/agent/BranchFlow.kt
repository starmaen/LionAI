package com.lion.ai.agent
import android.content.SharedPreferences
import com.lion.ai.connectors.GitHubClient
import com.lion.ai.connectors.GitHubErrorHint
import com.lion.ai.connectors.GitHubException
import com.lion.ai.tools.ToolContext

/**
 * مسار GitHub الآمن: كل كتابة تذهب إلى فرع عمل لا إلى الفرع الافتراضي،
 * ويُفتح PR تلقائياً (فيبدأ البناء)، ولا يُدمج إلا بعد نجاح بناء الدفعة الأخيرة.
 * الفرض ميكانيكي في الأدوات نفسها فلا يعتمد على التزام المزود بالتعليمات.
 */
internal object BranchFlow {
    /** مفتاح إعداد يسمح بالدفع المباشر إلى الفرع الافتراضي (افتراضه مغلق). */
    const val ALLOW_MAIN = "allow_main_push"

    data class Prep(val branch: String, val note: String)

    private fun key(ctx: ToolContext, owner: String, repo: String): String =
        "${ctx.chatId.ifBlank { "x" }}_${owner}/${repo}".lowercase()

    private fun workName(ctx: ToolContext): String =
        "lion/" + (ctx.chatId.filter { it.isLetterOrDigit() }.takeLast(8).ifBlank { "work" }) +
            "-" + java.text.SimpleDateFormat("MMdd-HHmm", java.util.Locale.US).format(java.util.Date())

    /** فرع العمل الحالي لهذه المحادثة والمستودع، إن وُجد. */
    fun current(prefs: SharedPreferences, ctx: ToolContext, owner: String, repo: String): String =
        prefs.getString("wb_" + key(ctx, owner, repo), "").orEmpty()

    /** الفرع الذي تُكتب عليه الدفعة: المطلوب إن كان غير افتراضي، وإلا فرع العمل (يُنشأ عند الحاجة). */
    fun prepare(ctx: ToolContext, token: String, owner: String, repo: String, requested: String): Prep {
        val prefs = ctx.prefs
        if (prefs.getBoolean(ALLOW_MAIN, false)) return Prep(requested, "")
        val default = runCatching { GitHubClient.getRepo(token, owner, repo).defaultBranch }.getOrDefault("")
        val wanted = requested.trim()
        // فشل مغلق: إن لم يُعرف الفرع الافتراضي فلا نخاطر بالكتابة عليه.
        if (default.isBlank()) {
            if (wanted.isNotBlank() && wanted !in setOf("main", "master")) return Prep(wanted, "")
            throw IllegalStateException("⛔ تعذّر تحديد الفرع الافتراضي للمستودع، فرفضت الكتابة احتياطاً كي لا تُعدَّل main. أعد المحاولة أو حدّد فرعاً غير رئيسي.")
        }
        if (wanted.isNotBlank() && wanted != default) {
            // كان يُعاد الاسم المطلوب بلا تحقق، فيفشل أول commit بـ 404 «Not Found» عندما لا يكون الفرع موجوداً بعد
            // (حلقة التعثر: نموذج يطلب فرعاً جديداً ثم يعدّل عليه). الآن يُنشأ من الفرع الافتراضي عند غيابه.
            val exists = runCatching { GitHubClient.branchExists(token, owner, repo, wanted) }.getOrDefault(true)
            if (exists) return Prep(wanted, "")
            return try {
                GitHubClient.createBranch(token, owner, repo, wanted, default)
                Prep(wanted, "ℹ️ الفرع «$wanted» لم يكن موجوداً فأُنشئ من «$default».")
            } catch (e: GitHubException) {
                if (e.status == 422 || e.status == 409) Prep(wanted, "")
                else throw IllegalStateException(
                    "⛔ تعذّر إنشاء الفرع «$wanted»: GitHub ${e.status} ${e.message.orEmpty().take(120)}. " +
                        "استخدم github_create_branch أولاً أو اترك branch فارغاً ليُستخدم فرع العمل."
                )
            }
        }
        val k = key(ctx, owner, repo)
        var branch = prefs.getString("wb_$k", "").orEmpty()
        var staleNote = ""
        if (branch.isNotBlank()) {
            // فرع العمل المحفوظ قد يكون حُذف (دمج + حذف تلقائي من GitHub أو حذف يدوي): الكتابة عليه كانت تفشل بـ 404
            // فيدور الوكيل. عند الشك في الشبكة نفترض أنه موجود (فشل مفتوح) ونكمل بلا إنشاء فروع زائدة.
            val alive = runCatching { GitHubClient.branchExists(token, owner, repo, branch) }.getOrDefault(true)
            if (alive) return Prep(branch, "")
            prefs.edit().remove("wb_$k").remove("wbpr_$k").remove("wbpush_$k").apply()
            staleNote = "ℹ️ فرع العمل السابق «$branch» لم يعد موجوداً في GitHub (دُمج أو حُذف). "
        }
        branch = workName(ctx)
        return try {
            GitHubClient.createBranch(token, owner, repo, branch, default)
            prefs.edit().putString("wb_$k", branch).remove("wbpr_$k").apply()
            Prep(branch, staleNote + "ℹ️ لم يُدفع إلى $default: أُنشئ فرع العمل «$branch» وسيُفتح PR تلقائياً.")
        } catch (e: GitHubException) {
            // حالة شائعة جداً: 422 «Reference already exists» لأن اسم الفرع يتكرر (نفس الدقيقة)
            // أو فرع سابق باسم مطابق. نستخدم الفرع القائم بدل الفشل.
            val alreadyExists = (e.status == 422 || e.status == 409) &&
                (e.message.orEmpty().contains("already exists", ignoreCase = true) ||
                    e.message.orEmpty().contains("Reference already", ignoreCase = true))
            if (alreadyExists) {
                prefs.edit().putString("wb_$k", branch).apply()
                return Prep(branch, "ℹ️ استخدمت فرع العمل الموجود مسبقاً «$branch» بدل إنشاء جديد.")
            }
            val reason = "GitHub ${e.status}: ${e.message.orEmpty().take(140)}" +
                GitHubErrorHint.explain(e.status, e.message.orEmpty()).let { if (it.isNotBlank()) " — $it" else "" }
            return recoverOrThrow(token, owner, repo, default, wanted, reason)
        } catch (e: Exception) {
            // غير GitHub (شبكة/توقيت): نفس المسار الآمن — لم تُمسّ main.
            return recoverOrThrow(token, owner, repo, default, wanted, e.message?.take(140).orEmpty())
        }
    }

    /**
     * الاستثناء الوحيد لرفض الكتابة: مستودع فارغ لا فرع فيه بعد (الدفعة الأولى لا بديل لها).
     * في كل حالة أخرى لا نكتب على الفرع الافتراضي، ونشرح السبب وخطوة الإصلاح بدل رسالة مبهمة.
     */
    private fun recoverOrThrow(
        token: String,
        owner: String,
        repo: String,
        default: String,
        wanted: String,
        reason: String
    ): Prep {
        val empty = runCatching { GitHubClient.listBranches(token, owner, repo).isEmpty() }.getOrDefault(false)
        if (!empty) {
            throw IllegalStateException(
                "⛔ تعذّر إنشاء فرع العمل فلم أكتب على $default.\n" +
                    "السبب: ${reason.ifBlank { "غير معروف" }}\n" +
                    "الحل: أعد المحاولة بعد قليل، أو أنشئ فرعاً يدوياً بـ github_create_branch ثم ادفع إليه بتمرير branch صراحةً."
            )
        }
        return Prep(wanted, "ℹ️ المستودع فارغ فدُفعت الدفعة الأولى إلى $default.")
    }

    /** بعد كتابة ناجحة على فرع العمل: يضمن وجود PR مفتوح ويسجّل وقت الدفع. يعيد سطر معلومة. */
    fun afterWrite(ctx: ToolContext, token: String, owner: String, repo: String, branch: String): String {
        val prefs = ctx.prefs
        val k = key(ctx, owner, repo)
        if (branch.isBlank() || branch != prefs.getString("wb_$k", "")) return ""
        prefs.edit().putLong("wbpush_$k", System.currentTimeMillis()).apply()
        val known = prefs.getInt("wbpr_$k", 0)
        if (known > 0) return "ℹ️ PR #$known مفتوح؛ ابدأ github_wait_run (الفرع $branch) وعند النجاح أبلغ المستخدم برابط PR (الدمج بطلبه الصريح)."
        return runCatching {
            val existing = GitHubClient.listPulls(token, owner, repo).firstOrNull { it.head == branch }
            val pull = existing ?: GitHubClient.createPull(
                token, owner, repo, "Lion AI: $branch", branch, "",
                "فتحه Lion AI تلقائياً. لا يُدمج قبل نجاح البناء."
            )
            prefs.edit().putInt("wbpr_$k", pull.number).apply()
            "ℹ️ PR #${pull.number}: ${pull.htmlUrl}\nالخطوة التالية: github_wait_run (الفرع $branch) ← عند النجاح أبلغ المستخدم برابط PR (الدمج github_merge_pr number=${pull.number} بطلبه الصريح)؛ عند الفشل build_diagnose ثم أصلح وادفع إلى الفرع نفسه."
        }.getOrElse { "⚠️ لم يُفتح PR تلقائياً (${it.message?.take(100).orEmpty()}). افتحه بـ github_create_pr head=$branch." }
    }

    /** سبب رفض الدمج إن لم ينجح بناء آخر دفعة؛ null = مسموح. */
    fun mergeGate(ctx: ToolContext, token: String, owner: String, repo: String, number: Int): String? {
        val pull = runCatching { GitHubClient.listPulls(token, owner, repo).firstOrNull { it.number == number } }
            .getOrNull() ?: return null
        val runs = runCatching {
            GitHubClient.listWorkflowRuns(token, owner, repo, perPage = 10, branch = pull.head)
        }.getOrDefault(emptyList())
        val latest = runs.firstOrNull() ?: return null // لا CI على هذا الفرع: لا شيء ننتظره
        val pushedAt = ctx.prefs.getLong("wbpush_" + key(ctx, owner, repo), 0L)
        val created = runCatching { java.time.Instant.parse(latest.createdAt).toEpochMilli() }.getOrDefault(0L)
        return when {
            pushedAt > 0 && created + 120_000L < pushedAt ->
                "⛔ لا دمج: لم يظهر بعد بناء للدفعة الأخيرة على ${pull.head}. استخدم github_wait_run بهذا الفرع أولاً."
            latest.status != "completed" ->
                "⛔ لا دمج: البناء #${latest.number} ما زال ${latest.status}. استخدم github_wait_run بالفرع ${pull.head}."
            latest.conclusion != "success" ->
                "⛔ لا دمج: آخر بناء #${latest.number} انتهى بـ ${latest.conclusion}. شغّل build_diagnose على سجله، أصلح، ادفع إلى ${pull.head}، ثم انتظر النجاح."
            else -> null
        }
    }

    /** بعد دمج ناجح: تُنسى مراجع فرع العمل ليبدأ العمل التالي بفرع جديد من الافتراضي المحدّث. */
    fun afterMerge(ctx: ToolContext, owner: String, repo: String) {
        val k = key(ctx, owner, repo)
        ctx.prefs.edit().remove("wb_$k").remove("wbpr_$k").remove("wbpush_$k").apply()
        // النسخة المحلية صارت قديمة بعد الدمج: تُسقَط بصمتها ليبدأ العمل التالي من استنساخ نظيف للفرع الافتراضي المحدّث.
        runCatching { com.lion.ai.tools.CloneMarker.invalidate(com.lion.ai.tools.FileTools.root(ctx.context), "$owner/$repo") }
    }
}
