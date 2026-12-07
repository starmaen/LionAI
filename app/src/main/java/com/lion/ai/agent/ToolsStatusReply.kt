package com.lion.ai.agent

import android.content.SharedPreferences
import com.lion.ai.tools.AiTools

/**
 * جواب حقيقي لسؤال «هل الأدوات موجودة وهل تصل إليها؟». يُبنى من إعدادات التطبيق الفعلية لا من النموذج،
 * فلا يعود جواب مهمة قديمة ولا تُفتح دورة أدوات لسؤال جوابه نعم/لا.
 */
object ToolsStatusReply {
    private val TOOLS_WORD = Regex("(?<![\\p{L}])(?:ال)?(?:ادوات|اداه)(?![\\p{L}])")

    fun asksAboutTools(text: String): Boolean {
        val about = UserIntent.classify(text) == UserIntent.Kind.CAPABILITY || UserIntent.isConversationMeta(text)
        return about && TOOLS_WORD.containsMatchIn(TextNorm.forMatch(text))
    }

    fun forText(text: String, mode: ChatMode, prefs: SharedPreferences): String? =
        if (asksAboutTools(text)) build(text, mode, prefs) else null

    private fun build(text: String, mode: ChatMode, prefs: SharedPreferences): String {
        val profile = ContextProfiles.of(mode, prefs, text)
        val on = AiTools.agentEnabled(prefs) && profile.allowTools
        return buildString {
            if (on) {
                append("نعم، الأدوات موجودة ومفعّلة في هذه المحادثة (").append(mode.label).append(").\n")
                append("• المجموعات المتاحة الآن: ").append(profile.groups.joinToString("، ") { it.name }).append('\n')
                if (mode != ChatMode.CODE) append("• في الوضع العام تُحمَّل بقية المجموعات عند الحاجة.\n")
                append("• الكتابة والتعديل: ").append(if (profile.allowWrite) "مسموحة" else "متوقفة (قراءة فقط)").append('\n')
                append("• GitHub: ").append(if (AiTools.githubReady(prefs)) "مربوط وجاهز" else "غير مربوط (يلزم توكن في الإعدادات)").append('\n')
            } else {
                append("لا، الأدوات غير مفعّلة الآن.\n")
                append("• إما أنها متوقفة في إعدادات أدوات المطور، أو أن هذا الوضع لا يسمح بها: ")
                append("فعّل «الأدوات في كل الأوضاع» أو انتقل إلى وضع «المطوّر».\n")
            }
            append("هذا فحص لإعدادات التطبيق الفعلية ولم أشغّل أي أداة بعد. اكتب «افحص الأدوات» وأجري اختباراً حقيقياً.")
        }
    }
}
