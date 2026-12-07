package com.lion.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.tools.AiTools
import com.lion.ai.tools.ToolGroup

/**
 * LION-TOOL-FIX-4: تفعيل المجموعات في [AiTools.groupsFor] يعتمد تعابير نمطية مضبوطة
 * يدوياً على نص المستخدم (عربي/إنجليزي). توحيدها الكامل ليشتق من سجل الأدوات يخاطر
 * بتغيير المجموعات الفعّالة عملياً بلا داعٍ، لذا يثبّت هذا الاختبار السلوك الحالي
 * على مدخلات ممثِّلة لكل مجموعة كي يكشف أي انحراف صامت لاحقاً.
 */
class ToolGroupActivationTest {
    private fun prefs(): FakePrefs = FakePrefs().apply {
        edit().putBoolean("agent_tools", true).apply()
    }

    @Test fun devBuildRequestActivatesCodeShellQualityControlAndFiles() {
        val g = AiTools.groupsFor("أصلح البناء وابنِ APK", prefs())
        setOf(
            ToolGroup.CODE, ToolGroup.SHELL, ToolGroup.QUALITY,
            ToolGroup.CONTROL, ToolGroup.FILES, ToolGroup.META
        ).forEach { assertTrue("missing $it", it in g) }
    }

    @Test fun githubStaysOffWithoutTokenEvenForBuildRequests() {
        // لا توكن في FakePrefs: لا يجوز أن تنشط مجموعة GitHub بحالها الفارغة.
        assertFalse(ToolGroup.GITHUB in AiTools.groupsFor("أصلح البناء وابنِ APK", prefs()))
    }

    @Test fun webLinkActivatesWebGroup() {
        val g = AiTools.groupsFor("اجلب محتوى https://example.com/page", prefs())
        assertTrue(ToolGroup.WEB in g)
        assertTrue(ToolGroup.META in g)
    }

    @Test fun fileMentionActivatesFilesGroup() {
        assertTrue(ToolGroup.FILES in AiTools.groupsFor("احفظ ملف notes.txt من فضلك", prefs()))
    }

    @Test fun sqlMentionActivatesDatabaseGroup() {
        assertTrue(ToolGroup.DATABASE in AiTools.groupsFor("نفذ استعلام SQL على قاعدة البيانات", prefs()))
    }

    @Test fun commsWordsActivateCommsGroup() {
        assertTrue(ToolGroup.COMMS in AiTools.groupsFor("أرسل رسالة على واتساب", prefs()))
    }

    @Test fun connectorMentionActivatesConnectorsGroup() {
        assertTrue(ToolGroup.CONNECTORS in AiTools.groupsFor("اربط حسابي في gmail", prefs()))
    }

    @Test fun memoryWordsActivateMemoryGroup() {
        assertTrue(ToolGroup.MEMORY in AiTools.groupsFor("احفظ التقدم في ذاكرة المشروع", prefs()))
    }

    @Test fun imageGenerationActivatesWebAndMediaGroups() {
        // شكوى المستخدم: «أطلب من مزود صورة مع خبر لا يستطيع رغم توفر الأرضية الكاملة» —
        // كانت كلمات الصورة/الخبر لا تفعّل مجموعة أدوات فتُحرم المزود من image_generate وweb_images.
        val g = AiTools.groupsFor("ولّد صورة أسد عند الغروب", prefs())
        assertTrue(ToolGroup.WEB in g)
        assertTrue(ToolGroup.MEDIA in g)
    }

    @Test fun liveInfoTaskExposesSelectiveMcpDiscoveryWhenServersAreEnabled() {
        val p = prefs().apply {
            edit().putString(
                "mcp_servers_v1",
                """[{"id":"weather","name":"Weather MCP","url":"https://example.test/mcp","enabled":true}]"""
            ).apply()
        }
        val groups = AiTools.groupsFor("ما حالة الطقس اليوم؟", p)
        assertTrue("الطلب الحي يفتح البحث الانتقائي في MCP", ToolGroup.MCP in groups)
        assertTrue("لا تتغير أدوات الويب الموجودة", ToolGroup.WEB in groups)
    }

    @Test fun newsImageRequestActivatesWebGroup() {
        val g = AiTools.groupsFor("أرفق صورة مع خبر اقتصادي جديد", prefs())
        assertTrue(ToolGroup.WEB in g)
        assertTrue(ToolGroup.MEDIA in g)
    }

    @Test fun englishImageWordsActivateWebGroup() {
        val g = AiTools.groupsFor("generate an image of a lion for this article", prefs())
        assertTrue(ToolGroup.WEB in g)
        assertTrue(ToolGroup.MEDIA in g)
    }

    @Test fun plainQuestionActivatesNoGroup() {
        assertTrue(AiTools.groupsFor("ما هي عاصمة فرنسا؟", prefs()).isEmpty())
    }

    @Test fun disabledAgentToolsActivatesNoGroup() {
        val p = FakePrefs()
        p.edit().putBoolean("agent_tools", false).apply()
        assertTrue(AiTools.groupsFor("أصلح البناء وابنِ APK", p).isEmpty())
    }
}
