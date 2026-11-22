package com.lion.ai

import android.content.Context
import java.io.File
import java.util.UUID

/** تشغيل آمن نسبياً لمقتطفات المحادثة داخل Alpine ومساحة العمل فقط، بمهلة قصيرة. */
object CodeRunner {
    internal data class Plan(val extension: String, val command: String)

    internal fun plan(language: String): Plan? = when (language.trim().lowercase()) {
        "js", "javascript", "node" -> Plan("js", "node")
        "ts", "typescript" -> Plan("ts", "node")
        "sh", "bash", "shell" -> Plan("sh", "/bin/busybox sh")
        "sql", "sqlite", "sqlite3" -> Plan("sql", "sqlite3 -header -column :memory: <")
        else -> null
    }

    /** لغة التشغيل من امتداد الملف؛ فارغة إن لم تُعرف. */
    internal fun languageOf(path: String): String = when (path.trim().substringAfterLast('.', "").lowercase()) {
        "js", "mjs", "cjs" -> "javascript"
        "ts" -> "typescript"
        "sh", "bash" -> "shell"
        "sql" -> "sql"
        else -> ""
    }

    private fun shQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** تشغيل ملف موجود في مساحة العمل في مكانه (مسارات require والقراءة النسبية تعمل كما يتوقع النموذج). */
    fun runFile(context: Context, path: String, language: String = "", timeoutSec: Int = 30): ShellResult {
        val file = try {
            FileTools.file(context, path)
        } catch (e: IllegalArgumentException) {
            return ShellResult(false, e.message ?: "مسار غير صالح", 1, 0)
        }
        if (!file.isFile) return ShellResult(false, "الملف غير موجود في مساحة العمل: $path", 1, 0)
        val lang = language.ifBlank { languageOf(file.name) }
        val plan = plan(lang) ?: return ShellResult(
            false, "تعذّر تحديد لغة التشغيل من الامتداد؛ مرّر «language» (javascript/typescript/shell/sql).", 126, 0
        )
        if (!LinuxEnv.ready(context)) return ShellResult(false, "فعّل بيئة Linux أولاً.", 1, 0)
        val guest = "/workspace/" + FileTools.relative(context, file).replace('\\', '/')
        val result = LinuxEnv.run(context, "${plan.command} ${shQuote(guest)}", timeoutSec.coerceIn(5, 30), FileTools.root(context))
        return result.copy(output = "=== ${lang.lowercase()} • exit ${result.exitCode} • $path ===\n" + result.output)
    }

    fun run(context: Context, language: String, code: String, timeoutSec: Int = 30): ShellResult {
        val plan = plan(language) ?: return ShellResult(
            false, "التشغيل مدعوم لـ JavaScript/TypeScript وShell/Bash وSQL/SQLite.", 126, 0
        )
        if (!LinuxEnv.ready(context)) return ShellResult(false, "فعّل بيئة Linux أولاً.", 1, 0)
        if (code.isBlank()) return ShellResult(false, "كتلة الكود فارغة.", 1, 0)
        if (code.length > 300_000) return ShellResult(false, "المقتطف أكبر من 300KB.", 1, 0)

        val id = UUID.randomUUID().toString().replace("-", "")
        // السكربت المؤقت في جذر مساحة العمل (اسم محجوز مخفي) كي يحلّ require('./مجلد/ملف.js') من /workspace
        // وليس من مجلد مؤقت فيفشل «Cannot find module».
        val name = ".lion-run-$id.${plan.extension}"
        val file = File(FileTools.root(context), name)
        return try {
            file.writeText(code)
            val guest = "/workspace/$name"
            val command = "${plan.command} $guest"
            val result = LinuxEnv.run(context, command, timeoutSec.coerceIn(5, 30), FileTools.root(context))
            result.copy(output = "=== ${language.lowercase()} • exit ${result.exitCode} ===\n" + result.output)
        } catch (e: Exception) {
            ShellResult(false, "تعذر تشغيل المقتطف: ${e.message ?: e.javaClass.simpleName}", 1, 0)
        } finally {
            file.delete()
        }
    }
}
