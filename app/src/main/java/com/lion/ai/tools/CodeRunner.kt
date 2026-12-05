package com.lion.ai.tools
import android.content.Context
import java.io.File
import java.util.UUID
import com.lion.ai.data.LinuxEnv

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

    /** نوع فحص الصياغة المتاح لامتداد الملف: json / node / sh، أو null إن لم يكن قابلاً للفحص هنا. */
    internal fun syntaxKind(path: String): String? = when (path.trim().substringAfterLast('.', "").lowercase()) {
        "json" -> "json"
        "js", "mjs", "cjs" -> "node"
        "sh", "bash" -> "sh"
        else -> null
    }

    private fun jsonCheck(file: File): ShellResult = try {
        val text = file.readText().trim()
        if (text.startsWith("[")) org.json.JSONArray(text) else org.json.JSONObject(text)
        ShellResult(true, "JSON قابل للتحليل", 0, 0)
    } catch (e: org.json.JSONException) {
        ShellResult(false, "JSON غير صالح: ${e.message}", 1, 0)
    }

    /** فحص صياغة حقيقي وسريع لملف محلي (node --check / sh -n / JSON)؛ null = لا يُفحص هنا (نوع آخر أو غير موجود). */
    fun syntaxCheck(context: Context, path: String): ShellResult? {
        val kind = syntaxKind(path) ?: return null
        val file = try {
            FileTools.file(context, path)
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (!file.isFile) return null
        if (kind == "json") return jsonCheck(file)
        if (!LinuxEnv.ready(context)) return null
        val guest = "/workspace/" + FileTools.relative(context, file).replace('\\', '/')
        val command = if (kind == "sh") "/bin/busybox sh -n" else "node --check"
        return LinuxEnv.run(context, "$command ${shQuote(guest)}", 20, FileTools.root(context))
    }

    /**
     * فحص صياغة لمقتطف كود دون تنفيذه (node --check / sh -n / ast.parse / JSON).
     * يعيد null إن كانت اللغة غير قابلة للفحص هنا أو بيئة Linux/المفسّر غير متوفرة — فلا يُعدّ ذلك نجاحاً ولا فشلاً.
     */
    fun checkSnippet(context: Context, language: String, code: String): ShellResult? {
        val lang = language.trim().lowercase()
        if (code.isBlank() || code.length > 200_000) return null
        if (lang == "json") {
            return try {
                val t = code.trim()
                if (t.startsWith("[")) org.json.JSONArray(t) else org.json.JSONObject(t)
                ShellResult(true, "JSON قابل للتحليل", 0, 0)
            } catch (e: org.json.JSONException) {
                ShellResult(false, "JSON غير صالح: ${e.message}", 1, 0)
            }
        }
        val (ext, command) = when (lang) {
            "js", "javascript", "node", "mjs" -> "js" to "node --check"
            "sh", "bash", "shell" -> "sh" to "/bin/busybox sh -n"
            "py", "python", "python3" -> "py" to "python3 -c 'import ast,sys; ast.parse(open(sys.argv[1]).read())'"
            else -> return null
        }
        if (!LinuxEnv.ready(context)) return null
        if (ext == "py" && !LinuxEnv.run(context, "command -v python3", 10).ok) return null
        if (ext == "js" && !LinuxEnv.run(context, "command -v node", 10).ok) return null
        val name = ".lion-chk-${UUID.randomUUID().toString().replace("-", "")}.$ext"
        val file = File(FileTools.root(context), name)
        return try {
            file.writeText(code)
            LinuxEnv.run(context, "$command /workspace/$name", 20, FileTools.root(context))
        } catch (e: Exception) {
            null
        } finally {
            runCatching { file.delete() }
        }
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
