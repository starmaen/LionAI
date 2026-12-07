package com.lion.ai.tools
import com.lion.ai.agent.BranchFlow
import com.lion.ai.agent.BuildDiagnose
import com.lion.ai.agent.buildWorkflows
import com.lion.ai.connectors.GitHubClient
import com.lion.ai.core.ContentGuard
import com.lion.ai.core.ContextBuilder
import com.lion.ai.data.FileDelivery
import org.json.JSONObject
import java.io.File

// أدوات GitHub — انتُزعت من موزّع AiTools.run الأصلي كدالة امتدادية على الكائن نفسه
// للحفاظ على سلوك التنفيذ حرفياً (الوصول إلى نفس الدوال المساعدة عبر المستقبِل).
// تعيد null إذا لم يكن الاسم من أدواتها، فيكمل الموزّع الرئيسي بالتسلسل.

internal suspend fun AiTools.aiRunGithub(
    ctx: ToolContext,
    name: String,
    args: JSONObject
): String? {
    val token = token(ctx.prefs)
    return when (name) {
            "github_whoami" -> {
                val user = GitHubClient.whoAmI(token)
                "${user.optString("login")} (${user.optString("name")}) — ${user.optInt("public_repos")} مستودع عام"
            }
            "github_list_repos" -> {
                val repos = GitHubClient.listRepos(token, int(args, "per_page", 30))
                if (repos.isEmpty()) "لا توجد مستودعات." else repos.joinToString("\n") {
                    "• ${it.fullName}${if (it.private) " 🔒" else ""} — ${it.language.ifBlank { "—" }} ⭐${it.stars} — ${it.description.take(80)}"
                }
            }
            "github_get_repo" -> {
                val (owner, repo) = repoOf(ctx, args)
                val r = GitHubClient.getRepo(token, owner, repo)
                "${r.fullName}\n${r.description}\nالفرع الافتراضي: ${r.defaultBranch}\nاللغة: ${r.language} | ⭐${r.stars}\n${r.htmlUrl}"
            }
            "github_repo_overview" -> {
                val (owner, repo) = repoOf(ctx, args)
                val r = GitHubClient.getRepo(token, owner, repo)
                val languages = GitHubClient.languages(token, owner, repo)
                val readme = runCatching { GitHubClient.readFile(token, owner, repo, "README.md").text }.getOrDefault("")
                val tree = runCatching { GitHubClient.listTree(token, owner, repo, maxEntries = 80) }.getOrDefault(emptyList())
                val commits = runCatching { GitHubClient.listCommits(token, owner, repo) }.getOrDefault(emptyList())
                buildString {
                    append("📦 ").append(r.fullName).append('\n')
                    append(r.description).append('\n')
                    append("الفرع: ").append(r.defaultBranch).append(" | اللغة: ").append(r.language).append('\n')
                    append("اللغات: ").append(languages.entries.take(6).joinToString("، ") { "${it.key} ${it.value}" }).append('\n')
                    if (readme.isNotBlank()) append("\nREADME:\n").append(readme.take(4000)).append('\n')
                    if (tree.isNotEmpty()) {
                        append("\nأول 60 ملفاً:\n")
                        tree.take(60).forEach { append(if (it.type == "dir") "📁 " else "📄 ").append(it.path).append('\n') }
                    }
                    if (commits.isNotEmpty()) {
                        append("\n🕘 آخر commits:\n")
                        commits.take(8).forEach { append("- ").append(it).append('\n') }
                    }
                }
            }
            "github_create_repo" -> {
                val r = GitHubClient.createRepo(
                    token,
                    req(args, "name"),
                    args.optString("description"),
                    args.optBoolean("private", true),
                    args.optBoolean("auto_init", true)
                )
                "✅ أُنشئ ${r.fullName}\n${r.htmlUrl}"
            }
            "github_list_tree" -> {
                val (owner, repo) = repoOf(ctx, args)
                // الشجرة كلها مرتبة أبجدياً: كان أخذ أول 300 فقط يقتطع المجلدات المتأخرة بصمت. نرشّح بـprefix ثم نقتطع للعرض فقط.
                val prefix = args.optString("prefix").trim().trimStart('/')
                val all = GitHubClient.listTree(token, owner, repo, args.optString("branch"), 5000)
                    .filter { prefix.isEmpty() || it.path.startsWith(prefix) }
                val shown = all.take(int(args, "max_entries", 300).coerceIn(1, 2000))
                if (all.isEmpty()) "لا نتائج" + (if (prefix.isNotEmpty()) " تحت «$prefix»." else ".")
                else shown.joinToString("\n") { (if (it.type == "dir") "📁 " else "📄 ") + it.path + if (it.size > 0) " (${it.size})" else "" } +
                    treeFooter(all.map { it.path to (it.type == "dir") }, shown.size, args.optString("count_suffix"))
            }
            "github_list_dir" -> {
                val (owner, repo) = repoOf(ctx, args)
                val entries = GitHubClient.listDir(token, owner, repo, args.optString("path"), args.optString("branch"))
                if (entries.isEmpty()) "المجلد فارغ." else entries.joinToString("\n") {
                    (if (it.type == "dir") "📁 " else "📄 ") + it.name + if (it.type == "file") " (${it.size} بايت)" else ""
                }
            }
            "github_read_file" -> {
                val (owner, repo) = repoOf(ctx, args)
                val path = req(args, "path")
                val attempted = runCatching { GitHubClient.readFile(token, owner, repo, remoteFilePath(path), args.optString("branch")) }
                val file = attempted.getOrNull()
                if (file != null && !file.binary) {
                    ContextBuilder.pageLines(
                        "${file.path} (${file.sha})", file.text, args.optInt("start_line", 0), args.optInt("end_line", 0),
                        args.optInt("max_chars", 20_000).coerceIn(2_000, 60_000), "github_read_file path=${file.path}"
                    )
                } else if (file != null) {
                    "$path — ملف ثنائي (${file.sha})"
                } else {
                    // الملف قد كُتب محلياً عبر file_write ولم يُرفع للمستودع بعد: نقرأ نسخته المحلية
                    // بدل فشل 404 يحير النموذج ويوقظ حلقة إعادة المحاولة.
                    val local = runCatching { FileTools.read(ctx.context, path, maxBytes = 1_000_000) }
                        .getOrNull()?.takeIf { !it.binary }
                    if (local != null) {
                        ContextBuilder.pageLines(
                            "$path (نسخة محلية في مساحة العمل لم تُرفع للمستودع بعد — ارفعها بـ github_push_workspace كي يقرأها GitHub)",
                            local.text, args.optInt("start_line", 0), args.optInt("end_line", 0),
                            args.optInt("max_chars", 20_000).coerceIn(2_000, 60_000), "github_read_file path=$path"
                        )
                    } else {
                        throw attempted.exceptionOrNull() ?: IllegalStateException("تعذر قراءة $path")
                    }
                }
            }
            "github_latest_run" -> {
                val (owner, repo) = repoOf(ctx, args)
                val want = args.optString("conclusion", "success").trim().lowercase().ifBlank { "success" }
                val runs = GitHubClient.listWorkflowRuns(
                    token, owner, repo, 1, null, args.optString("branch"),
                    status = if (want == "any") "" else want
                )
                val run = runs.firstOrNull()
                if (run == null) "لا توجد عملية بناء بحالة «$want» في $owner/$repo" + (args.optString("branch").takeIf { it.isNotBlank() }?.let { " (الفرع $it)" } ?: "") + "."
                else "آخر بناء ($want): #${run.number} ${run.name} [${run.branch}] — ${run.status}/${run.conclusion}\n" +
                    "id=${run.id} · commit=${run.headSha.take(7)} · ${run.createdAt}\n${run.htmlUrl}"
            }
            "github_write_file" -> {
                val (owner, repo) = repoOf(ctx, args)
                val path = remoteFilePath(req(args, "path"))
                val content = args.optString("content")
                ContentGuard.problem(path, null, content)?.let { throw IllegalArgumentException(it) }
                val prep = BranchFlow.prepare(ctx, token, owner, repo, args.optString("branch"))
                val result = GitHubClient.writeFile(
                    token, owner, repo, path, content,
                    args.optString("message", "تحديث من Lion AI"),
                    prep.branch
                )
                val commit = result.optJSONObject("commit")?.optString("html_url").orEmpty()
                listOf("✅ حُفظ $path\n${commit}", prep.note, BranchFlow.afterWrite(ctx, token, owner, repo, prep.branch))
                    .filter { it.isNotBlank() }.joinToString("\n")
            }
            "github_delete_file" -> {
                val (owner, repo) = repoOf(ctx, args)
                val path = remoteFilePath(req(args, "path"))
                val prep = BranchFlow.prepare(ctx, token, owner, repo, args.optString("branch"))
                GitHubClient.deleteFile(
                    token, owner, repo, path,
                    args.optString("message", "حذف من Lion AI"),
                    prep.branch
                )
                listOf("✅ حُذف $path", prep.note, BranchFlow.afterWrite(ctx, token, owner, repo, prep.branch))
                    .filter { it.isNotBlank() }.joinToString("\n")
            }
            "github_list_branches" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.listBranches(token, owner, repo).joinToString("\n") { "• $it" }
            }
            "github_create_branch" -> {
                val (owner, repo) = repoOf(ctx, args)
                val branch = req(args, "branch")
                // الفرع الأساسي موجود أصلاً: محاولة إنشائه خطأ شائع من المزودين الضعاف — رسالة فورية بلا نداء API.
                if (branch == "main" || branch == "master") throw IllegalStateException(
                    "«$branch» هو الفرع الأساسي والموجود أصلاً — لا يُنشأ ولا يُعاد إنشاؤه. " +
                        "إن كان هدفك العمل عليه فادفع إليه مباشرة بتمرير branch=\"$branch\"؛ " +
                        "وإن كان هدفك فرع عمل جديد فأنشئ اسماً مثل feature/… أو bench/…"
                )
                runCatching { GitHubClient.createBranch(token, owner, repo, branch, args.optString("from")) }
                    .getOrElse { err ->
                        val msg = err.message ?: ""
                        if (msg.contains("already exists", ignoreCase = true))
                            // الفرع موجود: إعادة استخدام بدل فشل 422 (نفس سلوك BranchFlow).
                            "ℹ️ الفرع $branch موجود مسبقاً — أعيد استخدامه دون إنشاء: ادفع إليه بتمرير branch=\"$branch\" مباشرة."
                        else throw err
                    }.let { created ->
                        if (created.startsWith("ℹ️")) created else "✅ أُنشئ الفرع $created"
                    }
            }
            "github_list_commits" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.listCommits(token, owner, repo, args.optString("branch"), args.optString("path")).joinToString("\n") { "• $it" }
            }
            "github_list_issues" -> {
                val (owner, repo) = repoOf(ctx, args)
                val issues = GitHubClient.listIssues(token, owner, repo, args.optString("state", "open"))
                if (issues.isEmpty()) "لا توجد Issues." else issues.joinToString("\n") {
                    "#${it.number} [${it.state}] ${it.title} — @${it.user}${if (it.isPull) " (PR)" else ""}"
                }
            }
            "github_create_issue" -> {
                val (owner, repo) = repoOf(ctx, args)
                val labels = args.optJSONArray("labels")?.let { array ->
                    (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
                }.orEmpty()
                val issue = GitHubClient.createIssue(
                    token, owner, repo, req(args, "title"),
                    args.optString("body"), labels
                )
                "✅ أُنشئ Issue #${issue.number}: ${issue.title}\n${issue.htmlUrl}"
            }
            "github_comment_issue" -> {
                val (owner, repo) = repoOf(ctx, args)
                val url = GitHubClient.commentIssue(
                    token, owner, repo, int(args, "number", 0), req(args, "body")
                )
                "✅ أُضيف التعليق\n$url"
            }
            "github_list_prs" -> {
                val (owner, repo) = repoOf(ctx, args)
                val pulls = GitHubClient.listPulls(token, owner, repo, args.optString("state", "open"))
                if (pulls.isEmpty()) "لا توجد Pull Requests." else pulls.joinToString("\n") {
                    "#${it.number} [${it.state}] ${it.title} — ${it.head} → ${it.base} (@${it.user})"
                }
            }
            "github_create_pr" -> {
                val (owner, repo) = repoOf(ctx, args)
                val pr = GitHubClient.createPull(
                    token, owner, repo, req(args, "title"), req(args, "head"),
                    args.optString("base"), args.optString("body"), args.optBoolean("draft", false)
                )
                "✅ أُنشئ PR #${pr.number}: ${pr.title}\n${pr.htmlUrl}"
            }
            "github_search_repos" -> {
                val repos = GitHubClient.searchRepos(token, req(args, "query"), int(args, "per_page", 10))
                if (repos.isEmpty()) "لا نتائج." else repos.joinToString("\n") {
                    "• ${it.fullName} ⭐${it.stars} — ${it.description.take(90)}"
                }
            }
            "github_search_code" -> {
                val results = GitHubClient.searchCode(token, req(args, "query"), int(args, "per_page", 10))
                if (results.isEmpty()) "لا نتائج." else results.joinToString("\n") { "• $it" }
            }
            "github_workflow_runs" -> {
                val (owner, repo) = repoOf(ctx, args)
                val runs = GitHubClient.listWorkflowRuns(token, owner, repo, int(args, "per_page", 10))
                if (runs.isEmpty()) "لا توجد عمليات بناء." else runs.joinToString("\n") {
                    "• #${it.number} ${it.name} [${it.branch}] — ${it.status}/${it.conclusion} (id=${it.id})\n  ${it.htmlUrl}"
                }
            }
            "github_list_workflows" -> {
                val (owner, repo) = repoOf(ctx, args)
                val items = GitHubClient.listWorkflows(token, owner, repo)
                if (items.isEmpty()) "لا توجد workflows." else items.joinToString("\n") { "• ${it.second} — id=${it.first}" }
            }
            "github_workflow_jobs" -> {
                val (owner, repo) = repoOf(ctx, args)
                val jobs = GitHubClient.listRunJobs(token, owner, repo, args.optLong("run_id", 0L))
                if (jobs.isEmpty()) "لا توجد وظائف." else jobs.joinToString("\n\n") { job ->
                    buildString {
                        append("• ").append(job.name).append(" — ").append(job.status).append('/').append(job.conclusion)
                        append(" (id=").append(job.id).append(")\n")
                        job.steps.forEach { (step, result) -> append("   - ").append(step).append(": ").append(result).append('\n') }
                    }.trimEnd()
                }
            }
            "github_job_log" -> {
                val (owner, repo) = repoOf(ctx, args)
                val jobId = args.optLong("job_id", 0L)
                val max = int(args, "max_chars", 12_000).coerceIn(2000, 30_000)
                GitHubClient.failureDigest(token, owner, repo, jobId, max)
            }
            "github_rerun" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.rerunRun(token, owner, repo, args.optLong("run_id", 0L))
                "✅ أُعيد تشغيل البناء"
            }
            "github_cancel" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.cancelRun(token, owner, repo, args.optLong("run_id", 0L))
                "✅ أُلغي البناء"
            }
            "github_dispatch" -> {
                val (owner, repo) = repoOf(ctx, args)
                val inputs = args.optJSONObject("inputs")?.let { obj ->
                    obj.keys().asSequence().associateWith { obj.optString(it) }
                }.orEmpty()
                val wf = args.opt("workflow_id")?.toString()?.trim().orEmpty()
                // رقم مخترَع يعطي 404 مبهماً: نتحقق منه مقابل workflows الحقيقية ونعرضها.
                wf.toLongOrNull()?.let { id ->
                    val known = runCatching { GitHubClient.listWorkflows(token, owner, repo) }.getOrNull()
                    if (known != null && known.none { it.first == id }) {
                        throw IllegalArgumentException(
                            "workflow_id=$id غير موجود في $owner/$repo. المتاح: " +
                                known.joinToString("، ") { "${it.first} (${it.second})" } +
                                ". أو استخدم اسم الملف مثل build.yml."
                        )
                    }
                }
                GitHubClient.dispatchWorkflow(
                    token, owner, repo, wf,
                    args.optString("ref"), inputs
                )
                "✅ بدأ تنفيذ workflow"
            }
            "github_list_artifacts" -> {
                val (owner, repo) = repoOf(ctx, args)
                val artifacts = GitHubClient.listArtifacts(token, owner, repo, args.optLong("run_id", 0L))
                if (artifacts.isEmpty()) "لا توجد مخرجات." else artifacts.joinToString("\n") {
                    "• ${it.name} (${FileTools.formatSize(it.size)}) id=${it.id}${if (it.expired) " — منتهي" else ""}"
                }
            }
            "github_download_artifact" -> {
                val (owner, repo) = repoOf(ctx, args)
                val id = args.optLong("artifact_id", 0L)
                val rawName = args.optString("name").ifBlank { "artifact-$id.zip" }
                val safeName = rawName.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").take(80)
                val target = File(File(FileTools.root(ctx.context), "downloads"), safeName)
                val file = GitHubClient.downloadArtifact(token, owner, repo, id, target)
                "✅ نُزّل ${FileTools.relative(ctx.context, file)} (${FileTools.formatSize(file.length())})"
            }
            "github_clone" -> {
                val (owner, repo) = repoOf(ctx, args)
                // نسخة مستنسخة سابقاً في المجلد نفسه: لا نعيد الاستنساخ (ينقل المجلد وفيه تعديلات غير مدفوعة إلى النسخ
                // الاحتياطية ويكرّر العمل). إعادة النسخ صراحةً بـ refresh=true فقط، وبعد الدمج تُسقَط البصمة تلقائياً.
                val existingTarget = args.optString("target").ifBlank { "repos/$owner/$repo" }
                val existingDir = resolveWorkspace(ctx, existingTarget)
                val marker = if (!args.optBoolean("refresh", false)) CloneMarker.read(existingDir) else null
                if (marker != null && marker.optString("repo").equals("$owner/$repo", ignoreCase = true)) {
                    return "✅ $owner/$repo مستنسخ مسبقاً في $existingTarget (الفرع ${marker.optString("ref").ifBlank { "الافتراضي" }}). " +
                        "لم أعد الاستنساخ كي لا أمسّ ما عُدّل فيه؛ تابع العمل داخل المجلد نفسه. " +
                        "نسخة جديدة نظيفة فقط عند الحاجة: github_clone مع refresh=true."
                }
                val zip = File(File(FileTools.root(ctx.context), "downloads"), "$repo.zip")
                val file = GitHubClient.downloadRepoZip(token, owner, repo, args.optString("ref"), zip)
                val target = args.optString("target").ifBlank { "repos/$owner/$repo" }
                // الاستخراج فوق مجلد قديم يترك فيه ملفات حُذفت/نُقلت في المستودع (مثل ما بعد تقسيم الحزم)،
                // فيراها الدفع «ملفات جديدة» (185 ملفاً) ويسبّب كلاسات مكررة. نُخلي المجلد أولاً بنسخة احتياطية.
                var cleanNote = ""
                if (args.optBoolean("clean", true)) {
                    val dir = resolveWorkspace(ctx, target)
                    val wsRoot = FileTools.root(ctx.context).canonicalFile
                    if (dir != wsRoot && dir.isDirectory && (dir.list()?.isNotEmpty() == true)) {
                        val backups = File(wsRoot, ".lion-backup").also { it.mkdirs() }
                        backups.listFiles { f -> f.name.startsWith("clone-$repo-") }
                            ?.sortedBy { it.name }?.dropLast(1)?.forEach { it.deleteRecursively() }
                        val stamp = java.text.SimpleDateFormat("MMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
                        val backup = File(backups, "clone-$repo-$stamp")
                        val moved = dir.renameTo(backup) ||
                            (runCatching { dir.copyRecursively(backup, overwrite = true) }.getOrDefault(false) && dir.deleteRecursively())
                        if (moved) cleanNote = "\nℹ️ كان المجلد موجوداً: نُقلت نسخته السابقة إلى .lion-backup/${backup.name} " +
                            "(إن كانت فيها تعديلات غير مدفوعة فانسخها منها)، والنسخة الجديدة نظيفة تطابق المستودع."
                    }
                }
                val count = FileTools.extractZip(
                    ctx.context,
                    FileTools.relative(ctx.context, file),
                    target,
                    args.optBoolean("overwrite", true),
                    stripRoot = true
                )
                CloneMarker.write(resolveWorkspace(ctx, target), "$owner/$repo", args.optString("ref"))
                "✅ نُسخ $owner/$repo إلى $target ($count ملفاً)$cleanNote"
            }
            "github_commit_files" -> {
                val (owner, repo) = repoOf(ctx, args)
                val files = linkedMapOf<String, String>()
                args.optJSONArray("files")?.let { array ->
                    for (index in 0 until array.length()) {
                        val o = array.optJSONObject(index) ?: continue
                        val path = o.optString("path").trim()
                        if (path.isNotBlank()) files[path] = o.optString("content")
                    }
                }
                args.optJSONObject("files")?.let { obj ->
                    obj.keys().forEach { key -> files[key] = obj.optString(key) }
                }
                val deletions = (args.optJSONArray("delete") ?: args.optJSONArray("deletions"))?.let { array ->
                    (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
                }.orEmpty()
                if (files.isEmpty() && deletions.isEmpty()) throw IllegalArgumentException("حدد files أو delete")
                files.forEach { (p, c) -> ContentGuard.problem(p, null, c)?.let { throw IllegalArgumentException(it) } }
                val prep = BranchFlow.prepare(ctx, token, owner, repo, args.optString("branch"))
                val sha = GitHubClient.commitFiles(
                    token, owner, repo, prep.branch,
                    args.optString("message", "تحديث من Lion AI"),
                    files, deletions
                )
                listOf("✅ أُنشئ commit ${sha.take(8)} (${files.size} ملف، ${deletions.size} حذف)", prep.note,
                    BranchFlow.afterWrite(ctx, token, owner, repo, prep.branch))
                    .filter { it.isNotBlank() }.joinToString("\n")
            }
            "github_bootstrap_project" -> {
                val name = req(args, "name")
                val repo = GitHubClient.createRepo(
                    token, name, args.optString("description"),
                    args.optBoolean("private", true), true,
                    args.optString("gitignore"), args.optString("license")
                )
                val (owner, repoName) = GitHubClient.parseFullName(repo.fullName)
                val base = args.optString("base").ifBlank { repo.defaultBranch }
                val branch = args.optString("branch").trim().ifBlank { base }
                if (branch != base) {
                    GitHubClient.createBranch(token, owner, repoName, branch, base)
                }
                val files = linkedMapOf<String, String>()
                args.optJSONArray("files")?.let { array ->
                    for (index in 0 until array.length()) {
                        val o = array.optJSONObject(index) ?: continue
                        val path = o.optString("path").trim()
                        if (path.isNotBlank()) files[path] = o.optString("content")
                    }
                }
                args.optJSONObject("files")?.let { obj ->
                    obj.keys().forEach { key -> files[key] = obj.optString(key) }
                }
                val commit = if (files.isEmpty()) "" else GitHubClient.commitFiles(
                    token, owner, repoName, branch,
                    args.optString("message", "مشروع أولي من Lion AI"), files
                )
                var prUrl = ""
                if (args.optBoolean("open_pr", false) && branch != base) {
                    prUrl = GitHubClient.createPull(
                        token, owner, repoName,
                        args.optString("pr_title", "تهيئة المشروع"),
                        branch, base,
                        args.optString("pr_body", "أُنشئ تلقائياً بواسطة Lion AI.")
                    ).htmlUrl
                }
                buildString {
                    append("✅ أُنشئ المشروع ").append(repo.fullName).append('\n')
                    append("الفرع الأساسي: ").append(base)
                    if (branch != base) append(" | فرع العمل: ").append(branch)
                    append('\n')
                    if (files.isNotEmpty()) {
                        append("الملفات الأولية: ").append(files.size)
                        if (commit.isNotBlank()) append(" (commit ").append(commit.take(8)).append(")")
                        append('\n')
                    }
                    if (prUrl.isNotBlank()) append("PR: ").append(prUrl).append('\n')
                    append(repo.htmlUrl)
                }
            }
            "github_create_repo_from_template" -> {
                val (templateOwner, templateRepo) = GitHubClient.parseFullName(req(args, "template"))
                val repo = GitHubClient.createRepoFromTemplate(
                    token, templateOwner, templateRepo, req(args, "name"),
                    args.optString("description"), args.optBoolean("private", true),
                    args.optBoolean("include_all_branches", false)
                )
                "✅ أُنشئ ${repo.fullName} من القالب $templateOwner/$templateRepo\n${repo.htmlUrl}"
            }

            "github_push_workspace" -> {
                val (owner, repo) = repoOf(ctx, args)
                val path = args.optString("path").trim().ifBlank { "repos/$owner/$repo" }
                val dir = resolveWorkspace(ctx, path)
                if (!dir.isDirectory) throw IllegalArgumentException("المسار ليس مجلداً: $path")
                if (File(dir, "repos").isDirectory) {
                    throw IllegalArgumentException(
                        "⛔ هذا جذر مساحة العمل ويحوي مشاريع أخرى (repos/…). حدّد مجلد المستودع نفسه، مثل repos/$owner/$repo."
                    )
                }
                val dry = args.optBoolean("dry_run", false)
                // التجربة تقارن بالفرع الذي سيُكتب عليه فعلاً (فرع العمل النشط) لا بالافتراضي، وإلا خرجت أرقامها مضللة.
                val prep = if (dry) BranchFlow.Prep(args.optString("branch").ifBlank { BranchFlow.current(ctx.prefs, ctx, owner, repo) }, "")
                    else BranchFlow.prepare(ctx, token, owner, repo, args.optString("branch"))
                val pushed = GitHubClient.commitWorkspace(
                    token, owner, repo,
                    branch = prep.branch,
                    message = args.optString("message", "تحديث من Lion AI"),
                    localRoot = dir,
                    deleteMissing = args.optBoolean("delete_missing", false),
                    dryRun = dry,
                    confirmLarge = args.optBoolean("confirm_large", false)
                )
                if (dry) pushed else listOf(pushed, prep.note, BranchFlow.afterWrite(ctx, token, owner, repo, prep.branch))
                    .filter { it.isNotBlank() }.joinToString("\n")
            }
            "github_get_run" -> {
                val (owner, repo) = repoOf(ctx, args)
                var runId = args.optLong("run_id", 0L)
                if (runId <= 0L) {
                    // run_id اختياري: نأخذ أحدث عملية (على الفرع إن حُدد) بدل رفض النداء وإدخال النموذج في حلقة استكشاف.
                    runId = GitHubClient.listWorkflowRuns(token, owner, repo, 5, branch = args.optString("branch").trim())
                        .firstOrNull()?.id ?: 0L
                    if (runId <= 0L) throw IllegalArgumentException("لا توجد عمليات بناء لهذا المستودع")
                }
                val run = GitHubClient.getWorkflowRun(token, owner, repo, runId)
                runSummary(run) + "\n" + GitHubClient.listRunJobs(token, owner, repo, run.id)
                    .joinToString("\n") { "• ${it.name}: ${it.status}/${it.conclusion}" }
            }
            "github_wait_run" -> {
                val (owner, repo) = repoOf(ctx, args)
                val timeout = int(args, "timeout_sec", 420).coerceIn(30, 900)
                val interval = int(args, "interval_sec", 10).coerceIn(5, 60)
                val branch = args.optString("branch").ifBlank { BranchFlow.current(ctx.prefs, ctx, owner, repo) }
                val requestedId = args.optLong("run_id", 0L)
                val explicitWorkflow = args.optLong("workflow_id", 0L)
                val candidates = if (requestedId <= 0 && explicitWorkflow <= 0) {
                    buildWorkflows(runCatching { GitHubClient.listWorkflows(token, owner, repo) }.getOrDefault(emptyList()))
                } else emptyList()
                // LION-WAITWF-201: عدة workflows بناء ليست خطأً يرمى به الاستثناء — كان require هنا
                // يفشل النداء فيكمل المزود بحلقة قراءة workflows وقرارات تخمين. نُلحق بأحدث عملية على
                // الفرع (نفس سلوك github_get_run) ونخبر المزود بالملاحظة بدل رفض النداء.
                val workflowId = explicitWorkflow.takeIf { it > 0 } ?: candidates.singleOrNull()?.first
                val multiWorkflowNote = if (candidates.size > 1)
                    "\nℹ️ توجد عدة workflows بناء؛ أُلحق بأحدث عملية على الفرع ${branch.ifBlank { "الافتراضي" }}. " +
                        "حدّد workflow_id أو run_id إن أردت دقة أعلى.\n" else ""
                val started = System.currentTimeMillis()
                // الجولة 7: التطبيق يمرر زمن دفعه الفعلي (after_epoch) فلا يفوت البناء المرتبط بالدفع إن تأخر الانتظار.
                val afterMs = if (args.has("after_epoch")) args.optLong("after_epoch", 0L) else started - 120_000
                var run: GitHubClient.WorkflowRun? = if (requestedId > 0) {
                    GitHubClient.getWorkflowRun(token, owner, repo, requestedId)
                } else {
                    null
                }
                // LION-WAITFIX-758: الفلترة الزمنية الصمّاء كانت سبب «فشل متابعة عمل الوكيل للبناء»:
                // after_epoch من ساعة الجهاز يقارن createdAt من ساعة خادم GitHub — أي انحراف للأمام
                // يجعل أحدث عملية (بناء دفعّنا فعلاً) «أقدم من النافذة»، فظنّ الوكيل أنه لا بناء
                // وتوقف أو أعاد الدفع. selectBuildRun أدناه تلحق بأحدث عملية نشطة أو حديثة بدل الفشل.
                var attachedByFallback = false
                if (run == null) {
                    while (run == null && System.currentTimeMillis() - started < 90_000) {
                        val picked = selectBuildRun(
                            GitHubClient.listWorkflowRuns(
                                token, owner, repo, perPage = 15, workflowId = workflowId, branch = branch
                            ),
                            afterMs,
                            System.currentTimeMillis()
                        )
                        run = picked?.first
                        attachedByFallback = picked?.second == true
                        if (run == null) kotlinx.coroutines.delay(5_000)
                    }
                }
                val waitNote = (if (attachedByFallback) "\nℹ️ لم تطابق الفلترة الزمنية أي عملية (انحراف ساعة الجهاز عن خادم GitHub غالباً)، " +
                    "فقُرنا بأحدث عملية على الفرع — تأكد أنها مرتبطة بدفعّك الأخير قبل إعلان النتيجة.\n" else "") + multiWorkflowNote
                val target = run ?: throw IllegalStateException(
                    "لم أجد عملية بناء حديثة على الفرع ${branch.ifBlank { "الافتراضي" }} بعد الدفع. " +
                        "تذكّر: ملفات build.yml عادة تشغّل البناء على الفرع الأساسي وطلبات السحب فقط، " +
                        "ففروع العمل مثل bench/ لا تُبنى تلقائياً. " +
                        "افحص مشغّلات on: في .github/workflows/build.yml، " +
                        "أو أطلق البناء يدوياً بـgithub_dispatch (يتطلب workflow_dispatch في build.yml)، " +
                        "أو أنشئ Pull Request ليُبنى تلقائياً."
                )
                var current = target
                while (current.status != "completed" && System.currentTimeMillis() - started < timeout * 1000L) {
                    kotlinx.coroutines.delay(interval * 1000L)
                    current = GitHubClient.getWorkflowRun(token, owner, repo, current.id)
                }
                if (current.status != "completed") {
                    return "⏳ البناء #${current.number} ما زال ${current.status}.\n${runSummary(current)}" + waitNote
                }
                val artifacts = runCatching {
                    GitHubClient.listArtifacts(token, owner, repo, current.id)
                }.getOrDefault(emptyList())
                if (current.conclusion == "success") {
                    val minutes = (System.currentTimeMillis() - started) / 1000
                    var delivered = ""
                    artifacts.firstOrNull { !it.expired }?.let { art ->
                        runCatching {
                            val safe = art.name.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").take(80).ifBlank { "artifact" }
                            val target = File(File(FileTools.root(ctx.context), "downloads"), if (safe.contains('.')) safe else "$safe.zip")
                            val file = GitHubClient.downloadArtifact(token, owner, repo, art.id, target)
                            delivered = "\nنُزّل المخرج «${art.name}» (${FileTools.formatSize(file.length())}) وهو جاهز للتنزيل:\n" +
                                FileDelivery.marker(FileTools.relative(ctx.context, file))
                        }.onFailure { delivered = "\n⚠️ نجح البناء لكن تعذّر تنزيل المخرج تلقائياً (${it.message?.take(80)}). استخدم github_download_artifact id=${art.id}." }
                    }
                    return buildString {
                        append("✅ نجح workflow «${current.name}» #${current.number} خلال ${minutes} ثانية تقريباً.\n")
                        append("صفحة البناء: ").append(current.htmlUrl).append('\n')
                        if (attachedByFallback) append(waitNote)
                        append("🌿 الفرع: ").append(current.branch).append(" · الإصدار: ").append(current.headSha.take(7))
                        append(" · ").append(current.createdAt)
                        append(delivered)
                        if (artifacts.isEmpty()) append("\nلم ينتج هذا البناء ملفات للتنزيل.")
                        append("\n\nقدّم للمستخدم الآن: ما نجح، رابط البناء أعلاه، وبطاقة التنزيل إن وُجدت. لا تلصق محتوى الملف.")
                    }
                }
                val jobs = GitHubClient.listRunJobs(token, owner, repo, current.id)
                val failed = jobs.filter { it.conclusion !in setOf("success", "skipped", "neutral", "") }
                val logs = failed.take(3).joinToString("\n\n") { job ->
                    val text = runCatching { GitHubClient.jobLogTail(token, owner, repo, job.id, 500_000) }
                        .getOrElse { "تعذر جلب سجل المهمة: ${it.message.orEmpty().take(150)}" }
                    val report = BuildDiagnose.analyze(text)
                    val details = (report.errors + report.failedTests + report.testEvidence).take(15).joinToString("\n")
                    "===== ${job.name} (${job.conclusion}) =====\n" +
                        if (details.isNotBlank()) details else text.takeLast(8_000)
                }
                buildString {
                    append("❌ فشل البناء #${current.number} (${current.conclusion}). run_id=${current.id}\n")
                    append("🔗 ").append(current.htmlUrl).append('\n')
                    if (attachedByFallback || multiWorkflowNote.isNotBlank()) append(waitNote)
                    append(runSummary(current)).append('\n')
                    append(failed.joinToString("\n") { "• ${it.name}: ${it.conclusion}" })
                    if (logs.isNotBlank()) append("\n\nسجل الفشل:\n").append(logs.take(16_000))
                    append("\n\nشخّص العملية نفسها بـ build_diagnose run_id=${current.id}، وأصلح السبب المثبت (الأدلة الحرفية expected/actual). ")
                    append("إن غاب الدليل اذكر ذلك ولا تكرر المحاولات عشوائياً.")
                }
            }
            "github_run_logs" -> {
                val (owner, repo) = repoOf(ctx, args)
                val runId = args.optLong("run_id")
                val max = int(args, "max_chars", 12_000).coerceIn(2_000, 16_000)
                val jobs = GitHubClient.listRunJobs(token, owner, repo, runId)
                if (jobs.isEmpty()) "لا وظائف لهذه العملية."
                else jobs.joinToString("\n\n") { job ->
                    "===== ${job.name}: ${job.status}/${job.conclusion} =====\n" +
                        GitHubClient.failureDigest(token, owner, repo, job.id, max, max)
                }.take(16_000)
            }
            "github_compare" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.compare(token, owner, repo, req(args, "base"), req(args, "head"))
            }
            "github_pr_files" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.pullFiles(token, owner, repo, args.optInt("number"))
            }
            "github_merge_pr" -> {
                val (owner, repo) = repoOf(ctx, args)
                BranchFlow.mergeGate(ctx, token, owner, repo, args.optInt("number"))?.let { return it }
                GitHubClient.mergePull(
                    token, owner, repo, args.optInt("number"),
                    args.optString("commit_title"), args.optString("method", "merge")
                ).also { BranchFlow.afterMerge(ctx, owner, repo) }
            }
            "github_review_pr" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.reviewPull(
                    token, owner, repo, args.optInt("number"),
                    args.optString("event", "COMMENT"), args.optString("body")
                )
            }
            "github_close_issue" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.closeIssue(token, owner, repo, args.optInt("number"))
            }
            "github_get_pr" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.getPull(token, owner, repo, args.optInt("number"))
            }
            "github_pr_checks" -> {
                val (owner, repo) = repoOf(ctx, args)
                val number = args.optInt("number", 0)
                val ref = args.optString("ref").trim().ifBlank { GitHubClient.pullHeadSha(token, owner, repo, number) }
                if (ref.isBlank()) throw IllegalArgumentException("تعذّر تحديد المرجع: تأكد من رقم الـPR أو مرّر ref")
                GitHubClient.checkRuns(token, owner, repo, ref)
            }
            "github_get_commit" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.getCommit(token, owner, repo, req(args, "ref"))
            }
            "github_list_comments" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.commentsText(token, owner, repo, args.optInt("number"))
            }
            "github_list_releases" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.listReleases(token, owner, repo)
            }
            "github_rerun_failed" -> {
                val (owner, repo) = repoOf(ctx, args)
                var runId = args.optLong("run_id", 0L)
                if (runId <= 0L) {
                    runId = GitHubClient.listWorkflowRuns(token, owner, repo, 15, branch = args.optString("branch").trim())
                        .firstOrNull { it.conclusion == "failure" }?.id ?: 0L
                    if (runId <= 0L) throw IllegalArgumentException("لا توجد عملية فاشلة لإعادة تشغيلها")
                }
                GitHubClient.rerunFailedJobs(token, owner, repo, runId)
                "✅ أُعيد تشغيل المهام الفاشلة في العملية $runId. تابعها بـ github_wait_run run_id=$runId"
            }
            "github_update_pr" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.updatePull(
                    token, owner, repo, args.optInt("number"),
                    title = args.optString("title").trim(),
                    body = if (args.has("body") && args.optString("body").isNotBlank()) args.optString("body") else null,
                    state = args.optString("state").trim().lowercase(),
                    base = args.optString("base").trim()
                )
            }
            "github_update_issue" -> {
                val (owner, repo) = repoOf(ctx, args)
                fun list(key: String): List<String>? {
                    val array = args.optJSONArray(key)
                    if (array != null) return (0 until array.length()).mapNotNull { array.optString(it).trim().takeIf { v -> v.isNotBlank() } }
                    return args.optString(key).trim().takeIf { it.isNotBlank() }?.split(',')?.map { it.trim() }
                }
                GitHubClient.updateIssue(
                    token, owner, repo, args.optInt("number"),
                    title = args.optString("title").trim(),
                    body = if (args.has("body") && args.optString("body").isNotBlank()) args.optString("body") else null,
                    state = args.optString("state").trim().lowercase(),
                    labels = list("labels"),
                    assignees = list("assignees")
                )
            }
            "github_cleanup_runs" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.cleanupRuns(
                    token, owner, repo,
                    keep = int(args, "keep", 20).coerceIn(0, 500),
                    olderThanDays = int(args, "older_than_days", 14).coerceIn(0, 3650),
                    dryRun = args.optBoolean("dry_run", true)
                )
            }
            "github_list_tags" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.listTags(token, owner, repo).joinToString("\n").ifBlank { "لا وسوم." }
            }
            "github_create_tag" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.createTag(token, owner, repo, req(args, "name"), args.optString("from"))
            }
            "github_create_release" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.createRelease(
                    token, owner, repo, req(args, "tag"), args.optString("name"),
                    args.optString("body"), args.optBoolean("draft", false), args.optBoolean("prerelease", false)
                )
            }
            "github_delete_branch" -> {
                val (owner, repo) = repoOf(ctx, args)
                val branch = req(args, "branch")
                GitHubClient.deleteBranch(token, owner, repo, branch)
                "✅ حُذف الفرع $branch"
            }
            "github_delete_branches" -> {
                val (owner, repo) = repoOf(ctx, args)
                fun names(key: String): List<String> {
                    val array = args.optJSONArray(key) ?: return args.optString(key).trim()
                        .takeIf { it.isNotBlank() }?.split(',')?.map { it.trim() }.orEmpty()
                    return (0 until array.length()).mapNotNull { index ->
                        array.optString(index).trim().takeIf { it.isNotBlank() }
                    }
                }
                val branches = names("branches") + names("branch")
                val keep = names("keep") + names("protected")
                val prefix = args.optString("prefix").trim()
                val pattern = args.optString("pattern").ifBlank { args.optString("regex") }.trim()
                if (branches.isEmpty() && prefix.isBlank() && pattern.isBlank()) {
                    throw IllegalArgumentException("حدد أسماء الفروع في branches، أو بادئة prefix، أو نمطاً pattern")
                }
                val dryRun = args.optBoolean("dry_run", false) || args.optBoolean("dryRun", false)
                val results = GitHubClient.deleteBranches(
                    token, owner, repo, branches, prefix, pattern, keep, dryRun
                )
                if (results.isEmpty()) "لا توجد فروع مطابقة للحذف."
                else buildString {
                    val deleted = results.count { it.deleted }
                    append(if (dryRun) "تجربة جافة (لم يُحذف شيء): " else "نتيجة الحذف: ")
                        .append("$deleted حُذف من ").append(results.size).append(" فرعاً\n")
                    results.forEach { item ->
                        append(if (item.deleted) "• ✅ " else "• ⏭️ ").append(item.branch)
                        if (item.note.isNotBlank()) append(" — ").append(item.note)
                        append('\n')
                    }
                    if (dryRun) append("\nأعد التنفيذ بـ dry_run=false للحذف الفعلي.")
                }.trim()
            }
            else -> null
        }
    }
