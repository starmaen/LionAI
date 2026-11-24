package com.lion.ai.tools
import com.lion.ai.agent.AgentSessions
import com.lion.ai.agent.BuildDiagnose
import com.lion.ai.agent.BranchFlow
import com.lion.ai.connectors.GitHubClient
import com.lion.ai.data.DependencyAudit
import com.lion.ai.data.LibraryAudit
import com.lion.ai.data.ManifestStore
import com.lion.ai.data.WorkspaceSnapshot
import com.lion.ai.web.WebTools
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

// أدوات الكود والجودة والمساعدات — انتُزعت من موزّع AiTools.run الأصلي كدالة امتدادية على الكائن نفسه
// للحفاظ على سلوك التنفيذ حرفياً (الوصول إلى نفس الدوال المساعدة عبر المستقبِل).
// تعيد null إذا لم يكن الاسم من أدواتها، فيكمل الموزّع الرئيسي بالتسلسل.

internal suspend fun AiTools.aiRunCode(
    ctx: ToolContext,
    name: String,
    args: JSONObject
): String? {
    val token = token(ctx.prefs)
    return when (name) {
            "secret_scan" -> SecurityTools.scan(ctx.context, args.optString("path"))
            "code_analyze" -> {
                val name = args.optString("name", "code.txt")
                CodeAnalyzer.report(CodeAnalyzer.analyze(name, req(args, "code")))
            }
            "code_analyze_file" -> {
                val path = req(args, "path")
                val info = FileTools.read(ctx.context, path)
                if (info.binary) "الملف ثنائي" else CodeAnalyzer.report(CodeAnalyzer.analyze(path, info.text))
            }
            "code_patch" -> {
                val path = req(args, "path")
                val find = req(args, "find")
                val replace = args.optString("replace")
                val info = FileTools.read(ctx.context, path, maxBytes = 4_000_000)
                if (info.binary) throw IllegalArgumentException("الملف ثنائي ولا يمكن تعديله نصياً")
                val occurrences = Regex.escape(find).let { Regex(it) }.findAll(info.text).count()
                if (occurrences == 0) throw IllegalArgumentException("لم أجد النص المطلوب في $path")
                val updated = if (args.optBoolean("all", false)) info.text.replace(find, replace)
                else info.text.replaceFirst(find, replace)
                runCatching {
                    FileTools.write(ctx.context, ".lion-backup/" + path.replace('/', '_') + ".bak", info.text)
                }
                FileTools.write(ctx.context, path, updated)
                "✅ عُدّل $path ($occurrences موضع) — احتُفظ بنسخة احتياطية"
            }
            "code_review" -> {
                val entries = FileTools.walk(ctx.context, args.optString("path"), int(args, "max_files", 30).coerceIn(1, 100))
                val files = entries.asSequence()
                    .filter { CodeAnalyzer.languageFor(it.path) != "غير معروف" }
                    .mapNotNull { entry ->
                        runCatching {
                            val info = FileTools.read(ctx.context, entry.path)
                            if (info.binary) null else entry.path to info.text
                        }.getOrNull()
                    }
                    .toList()
                if (files.isEmpty()) "لا ملفات كود للمراجعة."
                else CodeAnalyzer.projectReport(files) + "\n\nراجع أيضاً: الأسرار المكشوفة، الاعتماديات غير المثبتة، وعدم معالجة الأخطاء."
            }
            "code_translate" -> {
                val path = args.optString("path")
                val inline = args.optString("text")
                val source = when {
                    path.isNotBlank() -> {
                        val info = FileTools.read(ctx.context, path, 200_000)
                        if (info.binary) return "⚠️ لا يمكن ترجمة ملف ثنائي: $path"
                        info.text
                    }
                    inline.isNotBlank() -> inline
                    else -> return "⚠️ حدّد مسار ملف (path) أو كوداً مباشراً (text)."
                }
                val sourceName = path.substringAfterLast('/').ifBlank {
                    args.optString("name", "inline.txt")
                }
                val target = args.optString("to")
                val code = CodeTranslator.translate(
                    ctx, source, sourceName, target, args.optString("notes")
                )
                if (code.startsWith("⚠️")) code
                else """${CodeTranslator.languageOf(sourceName)} → ${CodeTranslator.canonical(target)}

```
$code
```"""
            }
            "code_translate_save" -> {
                val path = args.optString("path")
                val inline = args.optString("text")
                val source = when {
                    path.isNotBlank() -> {
                        val info = FileTools.read(ctx.context, path, 200_000)
                        if (info.binary) return "⚠️ لا يمكن ترجمة ملف ثنائي: $path"
                        info.text
                    }
                    inline.isNotBlank() -> inline
                    else -> return "⚠️ حدّد مسار ملف (path) أو كوداً مباشراً (text)."
                }
                val sourceName = path.substringAfterLast('/').ifBlank {
                    args.optString("name", "inline.txt")
                }
                val target = args.optString("to")
                val out = args.optString("out").ifBlank { CodeTranslator.outputPath(path, target) }
                if (path.isNotBlank() && out == path) {
                    return "⚠️ مسار الناتج مطابق للمصدر. حدّد out مختلفاً لحماية الملف الأصلي."
                }
                val code = CodeTranslator.translate(
                    ctx, source, sourceName, target, args.optString("notes")
                )
                if (code.startsWith("⚠️")) code
                else {
                    val entry = FileTools.write(ctx.context, out, code.trimEnd() + "\n")
                    "✅ ترجمت ${CodeTranslator.canonical(target)} وحفظت ${entry.path} (${entry.size} بايت). " +
                        "راجعه ثم استخدم code_analyze_file للتحقق."
                }
            }
            "dependency_audit" -> DependencyAudit.audit(
                ctx.context,
                args.optString("path"),
                args.optBoolean("online", true),
                int(args, "max_files", 5000).coerceIn(1, 5000)
            )
            "library_versions" -> {
                val name = args.optString("name")
                if (name.isNotBlank()) {
                    LibraryAudit.lookupText(
                        args.optString("ecosystem", "npm"),
                        name,
                        args.optString("current_version"),
                        args.optBoolean("online", true)
                    )
                } else {
                    LibraryAudit.audit(
                        ctx.context,
                        args.optString("path"),
                        int(args, "max", 12),
                        args.optBoolean("online", true)
                    )
                }
            }
            "build_diagnose" -> {
                val text = args.optString("text")
                val file = args.optString("file")
                val raw = when {
                    text.isNotBlank() -> text
                    file.isNotBlank() -> FileTools.read(ctx.context, file, 3_000_000).text
                    else -> {
                        val (owner, repo) = repoOf(ctx, args)
                        var runId = args.optLong("run_id", 0L)
                        if (runId <= 0L) {
                            val branch = args.optString("branch").ifBlank { BranchFlow.current(ctx.prefs, ctx, owner, repo) }
                            val runs = GitHubClient.listWorkflowRuns(token, owner, repo, 30, branch = branch)
                            runId = runs.firstOrNull { it.conclusion == "failure" }?.id ?: 0L
                        }
                        if (runId <= 0L) throw IllegalArgumentException("لم أجد عملية فاشلة لهذا الفرع؛ حدّد branch أو run_id من صفحة البناء.")
                        val jobs = GitHubClient.listRunJobs(token, owner, repo, runId)
                        val failing = jobs.filter { it.conclusion == "failure" }.ifEmpty { jobs }
                        // الأخطاء في ذيل سجل Gradle: نقرأ آخر 500KB فقط ونكتفي بثلاث مهام فاشلة كي لا تنتهي المهلة.
                        failing.take(3).joinToString("\n") { job ->
                            runCatching { GitHubClient.jobLogTail(token, owner, repo, job.id, 500_000) }
                                .getOrDefault("")
                                .ifBlank {
                                    runCatching { GitHubClient.jobAnnotations(token, owner, repo, job.id) }
                                        .getOrDefault(emptyList())
                                        .joinToString("\n") { a ->
                                            "${a.path.orEmpty()}:${a.startLine ?: 0} — ${a.title.orEmpty()} ${a.message.orEmpty()}".trim()
                                        }
                                }
                        }
                    }
                }
                BuildDiagnose.report(ctx.context, raw)
            }
            "code_doctor" -> CodeDoctor.report(
                ctx.context,
                ctx.prefs,
                args.optString("path"),
                ctx.chatId,
                args.optBoolean("online", false),
                int(args, "max_files", 3000).coerceIn(1, 5000)
            )
            "code_project_analyze" -> {
                val root = FileTools.walk(ctx.context, args.optString("path"), maxFiles = 1500)
                val max = int(args, "max_files", 80).coerceIn(1, 300)
                val files = root.asSequence()
                    .filter { CodeAnalyzer.languageFor(it.path) != "غير معروف" }
                    .take(max)
                    .mapNotNull { entry ->
                        runCatching {
                            val info = FileTools.read(ctx.context, entry.path)
                            if (info.binary) null else entry.path to info.text
                        }.getOrNull()
                    }
                    .toList()
                if (files.isEmpty()) "لا ملفات كود قابلة للتحليل." else CodeAnalyzer.projectReport(files)
            }

            "util_json" -> {
                val raw = req(args, "text").trim()
                val indent = int(args, "indent", 2).coerceIn(0, 8)
                runCatching {
                    if (raw.startsWith("[")) org.json.JSONArray(raw).toString(indent)
                    else JSONObject(raw).toString(indent)
                }.getOrElse { "❌ JSON غير صالح: ${it.message}" }
            }
            "util_base64" -> {
                val text = req(args, "text")
                if (args.optString("mode", "encode") == "decode") {
                    runCatching { String(android.util.Base64.decode(text, android.util.Base64.DEFAULT), Charsets.UTF_8) }
                        .getOrElse { "❌ Base64 غير صالح" }
                } else {
                    android.util.Base64.encodeToString(text.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                }
            }
            "util_hash" -> {
                val algorithm = when (args.optString("algorithm", "sha256").lowercase()) {
                    "md5" -> "MD5"
                    "sha1", "sha-1" -> "SHA-1"
                    else -> "SHA-256"
                }
                val digest = MessageDigest.getInstance(algorithm)
                digest.digest(req(args, "text").toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
            }
            "util_url" -> {
                val text = req(args, "text")
                if (args.optString("mode", "encode") == "decode") {
                    WebTools.decodeUrl(text)
                } else {
                    java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
                }
            }
            "util_regex" -> {
                val regex = Regex(req(args, "pattern"), if (args.optBoolean("ignore_case", false)) setOf(RegexOption.IGNORE_CASE) else emptySet())
                val matches = regex.findAll(req(args, "text")).take(100).toList()
                if (matches.isEmpty()) "لا نتائج." else matches.joinToString("\n") { match ->
                    "• ${match.value}" + runCatching { " (${match.range.first}..${match.range.last})" }.getOrDefault("")
                }
            }
            "util_uuid" -> UUID.randomUUID().toString()
            "util_timestamp" -> {
                val now = System.currentTimeMillis()
                "Unix ms: $now\nUnix s: ${now / 1000}\nISO: ${java.time.Instant.ofEpochMilli(now)}"
            }
            "util_jwt" -> {
                val token = req(args, "token").removePrefix("Bearer ").trim()
                val parts = token.split('.')
                if (parts.size < 2) throw IllegalArgumentException("JWT غير صالح")
                fun decode(part: String): String = String(
                    java.util.Base64.getUrlDecoder().decode(part + "=".repeat((4 - part.length % 4) % 4)),
                    Charsets.UTF_8
                )
                val header = decode(parts[0])
                val payload = decode(parts[1])
                val exp = runCatching { JSONObject(payload).optLong("exp", 0L) }.getOrDefault(0L)
                val expiry = if (exp > 0) java.time.Instant.ofEpochSecond(exp).toString() else "غير محدد"
                "Header:\n$header\n\nPayload:\n$payload\n\nExpiry: $expiry"
            }
            "util_cron" -> {
                val cron = req(args, "cron").trim().split(Regex("\\s+"))
                if (cron.size != 5) throw IllegalArgumentException("Cron يجب أن يكون 5 حقول")
                val next = com.lion.ai.tools.UtilTools.nextCron(cron)
                "التعبير: ${cron.joinToString(" ")}\n" + com.lion.ai.tools.UtilTools.describeCron(cron) +
                    if (next != null) "\nأقرب تنفيذ (تقريبي): $next" else ""
            }
            "util_diff" -> com.lion.ai.tools.UtilTools.diffText(req(args, "first"), req(args, "second")).take(16_000)
            "util_csv" -> com.lion.ai.tools.UtilTools.csv(req(args, "text"), args.optString("query"))
            "util_slug" -> req(args, "text")
                .lowercase()
                .replace(Regex("[^\\p{L}\\p{N}]+"), "-")
                .trim('-')
                .take(80)
                .ifBlank { "item" }
            "util_color" -> com.lion.ai.tools.UtilTools.color(req(args, "color"))
            "util_regex_replace" -> {
                val options = if (args.optBoolean("ignore_case", false)) setOf(RegexOption.IGNORE_CASE) else emptySet()
                Regex(req(args, "pattern"), options)
                    .replace(req(args, "text"), args.optString("replacement"))
                    .take(16_000)
            }
            "gate_run" -> {
                requireChat(ctx)
                ManifestStore.gate(ctx.prefs, ctx.chatId, args.optString("root")).text()
            }
            "root_reachability" -> {
                val snapshot = WorkspaceSnapshot.of(ctx.context, args.optString("root"))
                val manifest = ManifestStore.read(ctx.prefs, ctx.chatId)
                val entries = ControlPlane.buildEntryPoints(snapshot, manifest)
                val result = ControlPlane.reachability(snapshot, entries)
                buildString {
                    append("🌳 Root Reachability — مصادر: ").append(result.totalSource)
                    append(" | واصل: ").append(result.reachable.size)
                    append(" | يتيم: ").append(result.orphans.size).append('\n')
                    append("نقاط الدخول: ").append(result.entryPoints.joinToString("، ").ifBlank { "لم أجد نقطة دخول" }).append('\n')
                    if (result.orphans.isEmpty()) append("✅ لا ملفات يتيمة.")
                    else result.orphans.forEach { append("❌ يتيم: ").append(it).append('\n') }
                }
            }
            "gate_sign_tests" -> {
                requireChat(ctx)
                val snapshot = WorkspaceSnapshot.of(ctx.context, args.optString("root"))
                val tests = snapshot.files.keys.filter { ControlPlane.isTest(it) }
                if (tests.isEmpty()) return "⚠️ لا ملفات اختبار في المشروع؛ لا شيء لتوقيعه."
                val signatures = ManifestStore.signTests(ctx.prefs, ctx.chatId, snapshot)
                "✅ وُقّعت ${signatures.size} ملف اختبار بـ HMAC-SHA256. أي تعديل لاحق غير موقّع سيكشفه gate_verify_tests."
            }
            "gate_verify_tests" -> {
                requireChat(ctx)
                val signatures = ManifestStore.signatures(ctx.prefs, ctx.chatId)
                if (signatures.isEmpty()) return "⚠️ لا توجد بصمات اختبار محفوظة. استخدم gate_sign_tests بعد تثبيت الاختبارات."
                val snapshot = WorkspaceSnapshot.of(ctx.context, args.optString("root"))
                val issues = ControlPlane.verifySignatures(snapshot, signatures, ManifestStore.hmacKey(ctx.prefs))
                if (issues.isEmpty()) "✅ سلامة الاختبارات سليمة — لم يُكتشف عبث HMAC."
                else issues.joinToString("\n") { it.lineText() }
            }
            "task_resolve_uncertain" -> {
                // بديل صريح عن إعادة التشغيل الأعمى: الوكيل يعلن نتيجة التحقق الفعلي بعد قراءة الحالة.
                // without it، تبقى المحاولات «غير المؤكدة» محجوبة إلى الأبد فتتوقف المهمة.
                requireChat(ctx)
                val session = AgentSessions.of(ctx.prefs, ctx.chatId)
                val resolved = session.continuity.resolveUncertain(args.optString("path"))
                "✅ حُلّت $resolved عملية كانت غير مؤكدة بعد التحقق الفعلي. يمكن الآن تنفيذ التعديل المقصود أو إعلان الاكتمال."
            }

            // ===== DAG pipeline =====
            else -> null
        }
    }
