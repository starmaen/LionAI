package com.lion.ai.agent

import android.content.SharedPreferences
import com.lion.ai.tools.AiTools
import com.lion.ai.tools.McpClient

/**
 * جواب حقيقي لسؤال «هل الأدوات موجودة وهل تصل إليها؟». يُبنى من إعدادات التطبيق الفعلية لا من النموذج،
 * فلا يعود جواب مهمة قديمة ولا تُفتح دورة أدوات لسؤال جوابه نعم/لا.
 */
object ToolsStatusReply {
    // أدوات/MCP/GitHub بالعربية والإنجليزية: أسئلة القدرة عنها تُجاب حتمياً من الإعدادات
    // بدل أن يجيب النموذج من ذاكرته «لا أملك أدوات» (الشاكية الأشهر في بلاغات المستخدمين).
    private val TOOLS_WORD = Regex(
        "(?<![\\p{L}])(?:ال)?(?:ادوات|اداه)(?![\\p{L}])|" +
            "(?<![\\p{L}])tools?(?![\\p{L}])|" +
            "(?<![\\p{L}])mcp(?![\\p{L}])|" +
            "(?<![\\p{L}])github(?![\\p{L}])|" +
            "(?<![\\p{L}])غيت\\s?هاب(?![\\p{L}])|" +
            "(?<![\\p{L}])جيت\\s?هاب(?![\\p{L}])"
    )

    // أسئلة بنوع QUESTION (ما/كيف/أين…) لا تصيبها إلا إذا سألت عن التوفر/الوصول صراحة،
    // كي لا يلتقط «كيف أضيف توكن GitHub؟» جواباً عن حالة الأدوات.
    // ملاحظة: TextNorm يحوّل «ة» إلى «ه» («المتاحة» → «المتاه»)، فالكلمات مكتوبة بصيغتها المطبعية.
    private val AVAILABILITY = Regex(
        "موجود|متاح|متاه|متوفر|مفعله|تعمل|شغاله|الوصول|يمكن الوصول|تستطيع الوصول|" +
            "have access|is available|are available|enabled|can access|accessible"
    )

    fun asksAboutTools(text: String): Boolean {
        val norm = TextNorm.forMatch(text)
        val about = UserIntent.classify(text) == UserIntent.Kind.CAPABILITY || UserIntent.isConversationMeta(text)
        return (about || (UserIntent.classify(text) == UserIntent.Kind.QUESTION && AVAILABILITY.containsMatchIn(norm))) &&
            TOOLS_WORD.containsMatchIn(norm)
    }

    fun forText(text: String, mode: ChatMode, prefs: SharedPreferences): String? =
        if (asksAboutTools(text)) build(text, mode, prefs) else null

    private fun build(text: String, mode: ChatMode, prefs: SharedPreferences): String {
        val profile = ContextProfiles.of(mode, prefs, text)
        val on = AiTools.agentEnabled(prefs) && profile.allowTools
        val servers = runCatching { McpClient.servers(prefs) }.getOrDefault(emptyList())
        val enabledServers = servers.count { it.enabled }
        return buildString {
            if (on) {
                append("نعم، الأدوات موجودة ومفعّلة في هذه المحادثة (").append(mode.label).append(").\n")
                append("• المجموعات المتاحة الآن: ").append(profile.groups.joinToString("، ") { it.name }).append('\n')
                if (mode != ChatMode.CODE) append("• في الوضع العام تُحمَّل بقية المجموعات عند الحاجة.\n")
                append("• الكتابة والتعديل: ").append(if (profile.allowWrite) "مسموحة" else "متوقفة (قراءة فقط)").append('\n')
                append("• GitHub: ").append(if (AiTools.githubReady(prefs)) "مربوط وجاهز" else "غير مربوط (يلزم توكن في الإعدادات)").append('\n')
                append("• خوادم MCP: ").append(enabledServers).append(" مفعّلة من ").append(servers.size)
                    .append(" مسجّلة (تُحمَّل أدواتها تلقائياً في وضع الأدوات).\n")
            } else {
                append("لا، الأدوات غير مفعّلة الآن.\n")
                append("• إما أنها متوقفة في إعدادات أدوات المطور، أو أن هذا الوضع لا يسمح بها: ")
                append("فعّل «الأدوات في كل الأوضاع» أو انتقل إلى وضع «المطوّر».\n")
                append("• GitHub: ").append(if (AiTools.githubReady(prefs)) "مربوط وجاهز" else "غير مربوط (يلزم توكن في الإعدادات)").append('\n')
                append("• خوادم MCP: ").append(enabledServers).append(" مفعّلة من ").append(servers.size).append(" مسجّلة.\n")
            }
            append("هذا فحص لإعدادات التطبيق الفعلية ولم أشغّل أي أداة بعد. اكتب «افحص الأدوات» وأجري اختباراً حقيقياً.")
        }
    }
}
