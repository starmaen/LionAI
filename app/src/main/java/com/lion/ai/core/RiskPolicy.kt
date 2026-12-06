package com.lion.ai.core
import com.lion.ai.agent.ToolCall
import com.lion.ai.tools.AiTools
/**
 * سياسة المفاصل الخطرة: عمل ديناميكي مرن داخل حدود طلب المستخدم وإذنه.
 *
 * - الأوامر الواضحة تُنفَّذ مباشرة (لا بطاقة على كل خطوة).
 * - العملية الخطرة (حذف/استبدال/دفع مدمّر/أمر صدفة مدمّر/مسار توقيع) تُنفَّذ دون سؤال فقط إذا كان المستخدم
 *   سمّى هدفها صراحةً في طلبه («احذف الفرع X»)؛ وإلا تُعرض بطاقة قرار واحدة تُوضّح الفكرة وتنتظر موافقته.
 * - موافقة المستخدم تخصّ هذه العملية بعينها ولا تعمّم على بقية المهمة.
 */
internal object RiskPolicy {
    data class Risk(val key: String, val label: String, val targets: List<String>)

    private val SENSITIVE_PATH = Regex("(?i)(keystore|\\.jks|\\.keystore|\\.env\\b|secrets?|signing|id_rsa|\\.pem)")

    // أوامر القراءة/الفحص تُمرَّر تلقائياً (لا بطاقة عليها): القائمة أدناه حصرية للمدمِّر الفعلي،
    // مع استثناء الفخاخ الشائعة: توجيه > /dev/null، وsudo داخل نص بحث، وgit clean -n الجاف، وأنبوب bash -n للتدقيق.
    private val READ_ONLY_SHELL = Regex(
        "(?i)(^|\\||&&|;)\\s*(ls|cat|head|tail|grep|rg|find|echo|pwd|wc|sort|uniq|diff|which|command|file|stat|du|df|git\\s+(status|log|diff|branch|show)|whoami|uname|env)\\b"
    )
    private val DESTRUCTIVE_SHELL = Regex(
        "(?i)(\\brm\\s+-[a-z]*[rf]|\\bgit\\s+push\\b.*(--force|-f\\b)|\\bgit\\s+reset\\s+--hard|" +
            "\\bgit\\s+clean\\s+(?=[^;&|]*(?:-[a-z]*[fdx]|--force))|\\bchmod\\s+-R|\\bmkfs|\\bdd\\s+if=|" +
            "(?:^|&&|;|\\|)\\s*sudo\\b|\\|\\s*(?:sh|bash)\\b(?!\\s+-n\\b)|>\\s*/dev/(?!null))"
    )

    fun assess(call: ToolCall): Risk? {
        val a = call.args
        fun s(k: String) = a.optString(k).trim()
        val path = s("path").ifBlank { s("from") }
        val (label, targets) = when (call.name) {
            "file_delete" -> ("حذف ${s("path")}" + if (a.optBoolean("recursive")) " بكل محتوياته" else "") to listOf(s("path"))
            "file_move" ->
                if (a.optBoolean("overwrite")) ("نقل ${s("from")} إلى ${s("to")} مع استبدال الموجود" to listOf(s("from"), s("to"))) else (null to emptyList())
            "github_delete_file" -> ("حذف الملف ${s("path")} من المستودع" to listOf(s("path")))
            "github_delete_branch" -> ("حذف الفرع ${s("branch")}" to listOf(s("branch")))
            "github_delete_branches" -> ("حذف عدة فروع من المستودع" to listOf(a.optString("branches")))
            // الدمج في الفرع الأساسي قرار المستخدم: لا يُنفَّذ تلقائياً بعد نجاح البناء ما لم يطلبه صراحة.
            "github_merge_pr" -> ("دمج Pull Request #${a.opt("number") ?: ""} في الفرع الأساسي" to emptyList())
            "github_push_workspace" ->
                if (a.optBoolean("delete_missing") || a.optBoolean("confirm_large"))
                    ("رفع مجلد كامل إلى المستودع" +
                        (if (a.optBoolean("delete_missing")) " مع حذف ما ليس موجوداً محلياً" else "") +
                        (if (a.optBoolean("confirm_large")) " (دفعة كبيرة)" else "")) to listOf(s("path"), s("repo"))
                else (null to emptyList())
            "shell_exec", "execute_command", "termux_run" -> {
                val cmd = s("command")
                // القائمة البيضاء لأوامر القراءة تُمرَّر مباشرة حتى لو تضمنت كلمة تُراقب (مثل sudo داخل نص grep).
                if (READ_ONLY_SHELL.containsMatchIn(cmd) && !DESTRUCTIVE_SHELL.containsMatchIn(cmd)) (null to emptyList())
                else if (DESTRUCTIVE_SHELL.containsMatchIn(cmd)) ("أمر صدفة قد يكون مدمّراً: ${cmd.take(160)}" to listOf(cmd))
                else (null to emptyList())
            }
            "web_api" ->
                if (AiTools.isMutation(call)) ("طلب ${s("method").uppercase()} خارجي إلى ${s("url").take(80)}" to listOf(s("url"))) else (null to emptyList())
            else -> (null to emptyList())
        }
        val sensitive = AiTools.isMutation(call) && path.isNotBlank() && SENSITIVE_PATH.containsMatchIn(path)
        if (label == null && !sensitive) return null
        val finalLabel = label ?: "تعديل مسار حساس (توقيع/أسرار): $path"
        val tg = if (label == null) listOf(path) else targets
        // مفتاح ثابت للفرع (المستودع@الفرع): لا يتغيّر مع ترتيب معاملات النموذج فلا تتكرر البطاقة لنفس العملية.
        val keyTail = if (call.name == "github_delete_branch") s("repo") + "@" + s("branch")
        else (finalLabel + "|" + tg.joinToString("|")).replace(Regex("\\s+"), " ").trim().lowercase().hashCode().toString(16)
        return Risk(call.name + "|" + keyTail, finalLabel, tg.filter { it.isNotBlank() })
    }

    /** المستخدم سمّى هدف العملية صراحةً (اسم الملف/الفرع/المسار) في طلبه نفسه. */
    private val DELETE_VERB = Regex("(?:حذف|احذف|ازل|أزل|إزالة|ازاله|امسح|مسح|remove|delete)")

    // الدمج المنهيّ عنه («لا تدمج») لا يُجاز بلا بطاقة، و«المتصفح المدمج» لا يُعدّ طلباً: المنطق في MergeIntent.
    internal fun userAskedToMerge(request: String): Boolean = MergeIntent.permits(request)

    private val BRANCH_DELETE_VERB = Regex("(?:حذف|احذف|خذف|ازل|أزل|إزالة|ازاله|امسح|مسح|نظف|نظّف|تنظيف|remove|delete|clean)", RegexOption.IGNORE_CASE)
    private val BRANCH_WORD = Regex("(?:فرع|فروع|branch)", RegexOption.IGNORE_CASE)
    private val MANY_BRANCHES = Regex(
        "(?:فروع|الفروع|جميع|كل\\s|الجانبي|الباقي|ما\\s?عدا|سوى|except|branches|all\\s+branch|other\\s+branch|side\\s+branch)",
        RegexOption.IGNORE_CASE
    )
    private val PROTECTED_BRANCH = Regex("(?i)(?:^|[^\\p{L}\\p{N}_./-])(?:main|master)(?![\\p{L}\\p{N}_-])")
    private fun isBranchDelete(key: String) = key.startsWith("github_delete_branch|") || key.startsWith("github_delete_branches|")

    /** الفرع الأساسي (main/master) لا يُحذف تلقائياً مهما كان الطلب: يُسأل عنه منفرداً. ذكره في «ابقِ main» ليس تسمية له للحذف. */
    fun isProtected(risk: Risk): Boolean = isBranchDelete(risk.key) && risk.targets.any { PROTECTED_BRANCH.containsMatchIn(it) }

    fun requestNames(risk: Risk, userRequest: String): Boolean {
        val req = userRequest.lowercase()
        if (req.isBlank()) return false
        if (risk.key.startsWith("github_merge_pr|")) return userAskedToMerge(req)
        if (isBranchDelete(risk.key)) {
            if (isProtected(risk)) return false
            // «احذف الفروع الجانبية وأبقِ main»: أمر تنفيذي صريح لحذف مجموعة فروع، وليس بحاجة لتسمية كل فرع.
            if (BRANCH_DELETE_VERB.containsMatchIn(req) && BRANCH_WORD.containsMatchIn(req) && MANY_BRANCHES.containsMatchIn(req)) return true
        }
        // طلب حذف صريح يُجيز حذف ملف/مقطع من المشروع (غير الفروع/المستودعات/الأسرار): لا بطاقة على كل خطوة.
        if (DELETE_VERB.containsMatchIn(req) && (risk.key.startsWith("file_delete|") || risk.key.startsWith("github_delete_file|")) &&
            !risk.label.contains("بكل محتوياته") && !SENSITIVE_PATH.containsMatchIn(risk.label)) return true
        return risk.targets.any { t ->
            val tl = t.lowercase().trim()
            tl.length >= 3 && (req.contains(tl) || req.contains(tl.substringAfterLast('/')))
        }
    }
}
