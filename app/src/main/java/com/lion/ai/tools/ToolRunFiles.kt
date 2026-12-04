package com.lion.ai.tools
import com.lion.ai.core.ContentGuard
import com.lion.ai.core.ContextBuilder
import com.lion.ai.core.UnifiedDiff
import com.lion.ai.knowledge.ProjectIndex
import com.lion.ai.data.FileDelivery
import com.lion.ai.ui.TextEdit
import com.lion.ai.core.orNullLogged
import org.json.JSONObject

// أدوات الملفات والصور وPDF — انتُزعت من موزّع AiTools.run الأصلي كدالة امتدادية على الكائن نفسه
// للحفاظ على سلوك التنفيذ حرفياً (الوصول إلى نفس الدوال المساعدة عبر المستقبِل).
// تعيد null إذا لم يكن الاسم من أدواتها، فيكمل الموزّع الرئيسي بالتسلسل.

internal suspend fun AiTools.aiRunFiles(
    ctx: ToolContext,
    name: String,
    args: JSONObject
): String? = when (name) {
            "file_search" -> {
                val options = FileSearch.Options(
                    regex = args.optBoolean("regex", false),
                    wholeWord = args.optBoolean("whole_word", false),
                    caseSensitive = args.optBoolean("case_sensitive", false),
                    glob = args.optString("glob"),
                    context = int(args, "context", 0).coerceIn(0, 5),
                    filesOnly = args.optBoolean("files_only", false),
                    maxResults = int(args, "max_results", 50).coerceIn(1, 200)
                )
                val query = req(args, "query")
                FileSearch.format(query, options, FileTools.searchReport(ctx.context, query, args.optString("path"), options))
            }
            "file_read", "read_file" -> {
                val path = req(args, "path")
                // قراءة مجلد بدل فشلها: إرجاع قائمة محتوياته كتلميح يوفّر خطوات على المزود الضعيف.
                val dirHint = runCatching { resolveWorkspace(ctx, path) }.orNullLogged("ToolRunFiles")
                    ?.takeIf { it.isDirectory }
                    ?.let { dir ->
                        val entries = FileTools.list(ctx.context, path).take(40)
                        val names = if (entries.isEmpty()) "(مجلد فارغ)" else entries.joinToString("\n") { e ->
                            (if (e.directory) "📁 " else "📄 ") + e.path + if (e.directory) "/" else " (${e.size}B)"
                        }
                        buildString {
                            append("📁 هذا مجلد وليس ملفاً: ").append(FileTools.relative(ctx.context, dir)).append('\n')
                            append("محتوياته المباشرة:\n").append(names).append('\n')
                            append("حدّد ملفاً من القائمة واقرأه بـfile_read، أو استخدم file_tree لرؤية الشجرة كاملة.")
                        }
                    }
                if (dirHint != null) dirHint else {
                    val info = FileTools.read(ctx.context, path)
                    if (info.binary) binaryOrMedia(ctx, info.path, info.size.toLong()) else
                        ContextBuilder.pageLines(
                            info.path + (if (info.truncated) " [الملف أكبر من 1MB: المتاح أول جزء منه فقط]" else ""),
                            info.text, args.optInt("start_line", 0), args.optInt("end_line", 0),
                            args.optInt("max_chars", 20_000).coerceIn(2_000, 60_000), "file_read path=${info.path}"
                        )
                }
            }
            // بحث هجين عربي/إنجليزي يعيد مقاطع مع path:line — البديل الذكي عن file_search للأسئلة
            // الدلالية («أين يُستخدم…»، «لماذا يفشل…»)، ومصدر المقتطفات التي تُحقن في تعليمات lion-1.
            "code_search" -> ProjectIndex.search(
                req(args, "query"),
                int(args, "top", 6).coerceIn(1, 15),
                int(args, "max_chars", 4_000).coerceIn(500, 12_000)
            )
            "repo_map" -> {
                val all = FileTools.walk(ctx.context, args.optString("path"), 5000).filter { !it.directory && RepoMap.supports(it.path) }
                if (all.isEmpty()) "لا توجد ملفات شيفرة مدعومة (kt/java/py/js/ts) في هذا المسار." else {
                    val entries = all.take(int(args, "max_files", 200).coerceIn(1, 1000)).mapNotNull { f ->
                        runCatching {
                            val info = FileTools.read(ctx.context, f.path, 400_000)
                            if (info.binary) null else RepoMap.Entry(f.path, info.text.lines().size, RepoMap.signatures(f.path, info.text))
                        }.getOrNull()
                    }
                    RepoMap.render(entries, int(args, "max_chars", 12_000).coerceIn(2_000, 40_000))
                }
            }
            "file_read_many" -> {
                val paths = stringList(args.optJSONArray("paths"))
                if (paths.isEmpty()) throw IllegalArgumentException("أرسل paths كمصفوفة مسارات")
                val max = int(args, "max_chars", 6000).coerceIn(500, 20_000)
                paths.take(12).joinToString("\n\n") { path ->
                    runCatching {
                        val info = FileTools.read(ctx.context, path)
                        "=== ${info.path} (${info.size} بايت${if (info.truncated) "، مقتطع" else ""}) ===\n" +
                            if (info.binary) "[ملف ثنائي]" else ContextBuilder.pageLines(info.path, info.text, 0, 0, max + 2000, "file_read path=${info.path}")
                    }.getOrElse { "=== $path ===\n❌ ${it.message ?: it.javaClass.simpleName}" }
                }
            }
            "file_stat" -> {
                val path = args.optString("path").ifBlank { "" }
                val file = resolveWorkspace(ctx, path)
                if (!file.exists()) throw IllegalArgumentException("المسار غير موجود: $path")
                if (file.isDirectory) {
                    val entries = FileTools.walk(ctx.context, path, maxFiles = 5000)
                    val total = entries.sumOf { it.size }
                    val byExt = entries.groupBy { it.path.substringAfterLast('.', "").lowercase().ifBlank { "بدون امتداد" } }
                        .entries.sortedByDescending { group -> group.value.sumOf { it.size } }.take(8)
                    buildString {
                        append("📁 ").append(FileTools.relative(ctx.context, file)).append('\n')
                        append("الملفات: ").append(entries.size).append('\n')
                        append("الحجم: ").append(FileTools.formatSize(total)).append('\n')
                        append("الامتدادات: ").append(byExt.joinToString("، ") { "${it.key} (${it.value.size})" })
                    }
                } else {
                    val info = FileTools.read(ctx.context, FileTools.relative(ctx.context, file), 2_000_000)
                    val lines = if (info.binary) 0 else info.text.lineSequence().count()
                    buildString {
                        append("📄 ").append(info.path).append('\n')
                        append("النوع: ").append(FileTools.fileType(info.path)).append('\n')
                        FileTools.language(info.path)?.let { append("اللغة: ").append(it).append('\n') }
                        append("الحجم: ").append(FileTools.formatSize(info.size)).append('\n')
                        append("الأسطر: ").append(lines).append('\n')
                        append("ثنائي: ").append(if (info.binary) "نعم" else "لا").append('\n')
                        append("آخر تعديل: ").append(java.time.Instant.ofEpochMilli(file.lastModified()))
                    }
                }
            }
            "file_write", "write_file" -> {
                val path = req(args, "path")
                val content = args.optString("content")
                val existing = runCatching { FileTools.read(ctx.context, path, maxBytes = 4_000_000) }.getOrNull()
                    ?.takeIf { !it.binary }?.text
                ContentGuard.require(path, existing, content, args.optBoolean("allow_shrink", false))
                val entry = FileTools.write(ctx.context, path, content)
                "✅ كُتب ${entry.path} (${entry.size} بايت)"
            }
            "file_delete" -> {
                val ok = FileTools.delete(ctx.context, req(args, "path"), args.optBoolean("recursive", false))
                if (ok) "✅ حُذف" else "لم يوجد الملف"
            }
            "file_mkdir" -> {
                FileTools.mkdir(ctx.context, req(args, "path"))
                "✅ أُنشئ المجلد"
            }
            "file_zip_list" -> {
                val file = resolveWorkspace(ctx, req(args, "path"))
                FileTools.zipList(file).joinToString("\n") { (if (it.directory) "📁 " else "📄 ") + it.path }
            }
            "file_zip_read" -> {
                val file = resolveWorkspace(ctx, req(args, "path"))
                FileTools.zipRead(file, req(args, "entry")).take(14_000)
            }
            "file_zip_create" -> {
                val sources = args.optJSONArray("sources")?.let { array ->
                    (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
                }.orEmpty()
                val entry = FileTools.zipCreate(ctx.context, req(args, "target"), sources)
                "✅ أُنشئ ${entry.path} (${entry.size} بايت)"
            }
            "boot_info" -> BootImageTools.info(ctx.context, req(args, "path"))
            "boot_unpack" -> BootImageTools.unpack(ctx.context, req(args, "path"), args.optString("out_dir"))
            "boot_repack" -> {
                val msg = BootImageTools.repack(ctx.context, req(args, "dir"), args.optString("target"))
                val rel = FileTools.relative(ctx.context, resolveWorkspace(ctx, args.optString("target").ifBlank { "deliverables/boot-new.img" }))
                msg + "\n" + FileDelivery.marker(rel)
            }
            "image_info" -> ImageTools.info(ctx.context, req(args, "path"))
            "image_read" -> ImageTools.read(ctx, args)
            "video_read" -> VideoTools.read(ctx, args)
            "image_edit" -> ImageEdit.run(ctx, args)
            "video_trim" -> VideoEdit.trim(ctx, args)
            "pdf_info" -> PdfTools.info(ctx.context, req(args, "path"))
            "pdf_read" -> PdfTools.read(ctx.context, req(args, "path"), args.optString("pages"), int(args, "max_chars", 12000).coerceIn(500, 30_000))
            "pdf_merge" -> {
                val msg = PdfTools.merge(ctx.context, stringList(args.optJSONArray("paths")), args.optString("target"))
                val rel = FileTools.relative(ctx.context, resolveWorkspace(ctx, args.optString("target").ifBlank { "deliverables/output.pdf" }.let { if (it.lowercase().endsWith(".pdf")) it else "$it.pdf" }))
                msg + "\n" + FileDelivery.marker(rel)
            }
            "pdf_split" -> {
                val msg = PdfTools.split(ctx.context, req(args, "path"), req(args, "pages"), args.optString("target"))
                val rel = FileTools.relative(ctx.context, resolveWorkspace(ctx, args.optString("target").ifBlank { "deliverables/output.pdf" }.let { if (it.lowercase().endsWith(".pdf")) it else "$it.pdf" }))
                msg + "\n" + FileDelivery.marker(rel)
            }
            "pdf_create" -> {
                val msg = PdfTools.create(ctx.context, req(args, "text"), args.optString("target"))
                val rel = FileTools.relative(ctx.context, resolveWorkspace(ctx, args.optString("target").ifBlank { "deliverables/output.pdf" }.let { if (it.lowercase().endsWith(".pdf")) it else "$it.pdf" }))
                msg + "\n" + FileDelivery.marker(rel)
            }
            "file_present" -> {
                val path = req(args, "path")
                val target = resolveWorkspace(ctx, path)
                if (!target.exists()) throw IllegalArgumentException("غير موجود: $path")
                val rel = FileTools.relative(ctx.context, target)
                if (rel.isBlank() || rel == ".") throw IllegalArgumentException("حدّد ملفاً أو مجلداً فرعياً محدداً")
                val deliver = if (target.isDirectory) {
                    FileTools.zipCreate(ctx.context, "deliverables/" + target.name + ".zip", listOf(rel)).path
                } else {
                    rel
                }
                "✅ جاهز للتنزيل: $deliver\n" + FileDelivery.marker(deliver)
            }
            "file_unzip" -> {
                val count = FileTools.extractZip(
                    ctx.context, req(args, "path"), args.optString("target"),
                    args.optBoolean("overwrite", false)
                )
                "✅ استُخرج $count ملفاً"
            }
            "file_append" -> {
                val entry = FileTools.append(ctx.context, req(args, "path"), args.optString("content"))
                "✅ أُضيف إلى ${entry.path} (${entry.size} بايت)"
            }
            "file_move" -> {
                val entry = FileTools.move(
                    ctx.context, req(args, "from"), req(args, "to"), args.optBoolean("overwrite", false)
                )
                "✅ نُقل إلى ${entry.path}"
            }
            "file_copy" -> {
                val entry = FileTools.copy(
                    ctx.context, req(args, "from"), req(args, "to"), args.optBoolean("overwrite", false)
                )
                "✅ نُسخ إلى ${entry.path}"
            }
            "file_tree" -> {
                // نمشي كل الملفات لنحسب الأعداد بدقة، ونعرض منها فقط max_files (فلا يخمّن النموذج العدد).
                val all = FileTools.walk(ctx.context, args.optString("path"), 5000)
                val shown = all.take(int(args, "max_files", 300).coerceIn(1, 5000))
                if (all.isEmpty()) "المجلد فارغ."
                else shown.joinToString("\n") { (if (it.directory) "📁 " else "📄 ") + it.path + if (!it.directory) " (${it.size})" else "" } +
                    treeFooter(all.map { it.path to it.directory }, shown.size, args.optString("count_suffix"))
            }
            "file_checksum" -> {
                val path = req(args, "path")
                val value = FileTools.checksum(ctx.context, path, args.optString("algorithm", "sha256"))
                "🔐 ${args.optString("algorithm", "sha256").uppercase()} $path\n$value"
            }
            "file_verify" -> IntegrityTools.verify(
                ctx.context,
                args.optString("path"),
                args.optString("algorithm", "sha256"),
                args.optString("baseline"),
                int(args, "max_files", 5000).coerceIn(1, 5000)
            )
            "file_integrity_save" -> IntegrityTools.saveBaseline(
                ctx.context,
                args.optString("path"),
                args.optString("output", "integrity-baseline.json"),
                args.optString("algorithm", "sha256"),
                int(args, "max_files", 5000).coerceIn(1, 5000)
            )
            "file_diff" -> FileTools.diff(
                ctx.context, req(args, "first"), req(args, "second")
            ).take(16_000)

            "file_edit" -> {
                val path = req(args, "path")
                val info = FileTools.read(ctx.context, path, maxBytes = 4_000_000)
                if (info.binary) throw IllegalArgumentException("الملف ثنائي ولا يمكن تعديله نصياً")
                if (!args.has("new")) throw IllegalArgumentException("الحقل new مطلوب (نص فارغ للحذف).")
                val edited = TextEdit.replace(info.text, req(args, "old"), args.optString("new", ""), args.optBoolean("replace_all", false))
                if (args.optBoolean("backup", true)) {
                    runCatching { FileTools.write(ctx.context, ".lion-backup/" + path.replace('/', '_') + ".bak", info.text) }
                }
                FileTools.write(ctx.context, path, edited.text)
                "✅ عُدِّل $path — ${edited.count} موضع"
            }
            "file_apply_patch" -> {
                val path = req(args, "path")
                val info = FileTools.read(ctx.context, path, maxBytes = 4_000_000)
                if (info.binary) throw IllegalArgumentException("الملف ثنائي ولا يمكن تعديله نصياً")
                val applied = try {
                    UnifiedDiff.apply(info.text, req(args, "patch"))
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException((e.message ?: "فشل الـ patch") +
                        "\nلا تكرر patch: استخدم file_edit بنص الموضع الحالي حرفياً (old) والجديد (new)، بعد قراءة الملف بنطاق الأسطر.")
                }
                if (args.optBoolean("backup", true)) {
                    runCatching {
                        FileTools.write(ctx.context, ".lion-backup/" + path.replace('/', '_') + ".bak", info.text)
                    }
                }
                FileTools.write(ctx.context, path, applied.text)
                "✅ طُبّق الـ patch على $path — +${applied.added}/-${applied.removed} (${applied.hunks} hunk)"
            }
            "file_list", "list_dir" -> {
                val entries = FileTools.list(ctx.context, args.optString("path"))
                if (entries.isEmpty()) "المساحة فارغة." else entries.joinToString("\n") {
                    (if (it.directory) "📁 " else "📄 ") + it.path + if (!it.directory) " (${it.size} بايت)" else ""
                }
            }
            else -> null
        }

/** ملف ثنائي: الصور والفيديو تُقرأ بأداتها المناسبة بدل طريق مسدود، وغيرها يبقى وصفاً مختصراً. */
private fun binaryOrMedia(ctx: ToolContext, path: String, size: Long): String = when (com.lion.ai.core.MediaGuide.kindOf(path)) {
    "image" -> "🖼️ ملف صورة — قُرئ بـ image_read:\n" + ImageTools.read(ctx, org.json.JSONObject().put("path", path))
    "video" -> "🎞️ ملف فيديو — قُرئ بـ video_read:\n" + VideoTools.read(ctx, org.json.JSONObject().put("path", path))
    else -> "$path — ملف ثنائي ($size بايت)"
}
