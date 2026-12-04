package com.lion.ai

import com.lion.ai.media.MediaKit
import com.lion.ai.tools.AiTools
import com.lion.ai.tools.ToolPhase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-MEDIA-REGISTRY: أدوات الوسائط الجديدة جزء من السجل الموحّد، وتخضع لنفس بوابات الصلاحيات
 * والمراحل. هذا الاختبار يفشل قبل CI إن أُضيفت أداة ناقصة التوقيع أو خاطئة الوسم أو غابت عن
 * قائمة المزود الضعيف.
 */
class MediaToolRegistryTest {

    private val mediaTools = listOf(
        "media_capabilities", "media_library", "media_present", "media_search", "media_probe",
        "media_info", "media_fetch", "media_download", "media_convert", "media_extract_audio", "media_do"
    )

    @Test
    fun everyMediaToolIsRegisteredWithSignatureAndDescription() {
        mediaTools.forEach { name ->
            val def = AiTools.byName[name]
            assertNotNull("أداة وسائط غير مسجلة: $name", def)
            assertTrue("توقيع فارغ: $name", def!!.signature.isNotBlank())
            assertTrue("وصف فارغ: $name", def.description.isNotBlank())
        }
    }

    @Test
    fun writeToolsAreFlaggedAndReadersAreNot() {
        listOf("media_download", "media_convert", "media_extract_audio", "media_fetch", "media_do").forEach { name ->
            assertTrue("أداة وسائط تكتب الملفات لكن write=false: $name", AiTools.byName[name]!!.write)
        }
        listOf("media_capabilities", "media_library", "media_present", "media_probe", "media_info", "media_search").forEach { name ->
            assertFalse("أداة قراءة موسومة بالكتابة: $name", AiTools.byName[name]!!.write)
        }
    }

    @Test
    fun requiredArgumentsAreDeclaredForValidation() {
        val expected = mapOf(
            "media_present" to "url",
            "media_search" to "query",
            "media_probe" to "url",
            "media_info" to "path",
            "media_fetch" to "url",
            "media_download" to "url",
            "media_convert" to "path",
            "media_extract_audio" to "path",
            "media_do" to "op"
        )
        expected.forEach { (tool, key) ->
            val keys = AiTools.REQUIRED_STRINGS[tool] ?: AiTools.REQUIRED_PRESENT[tool]
            assertNotNull("لا تحقق من الوسيط المطلوب للأداة $tool", keys)
            assertTrue("الوسيط $key غير مذكور في جدول التحقق للأداة $tool", keys!!.contains(key))
        }
    }

    @Test
    fun mediaToolsStayVisibleToWeakProviders() {
        // المزود الضعيف يرى قائمة مختصرة: يجب أن تبقى البديهيات الثلاث دائماً.
        assertTrue("media_present غائبة عن قائمة TOPK_ALWAYS", "media_present" in AiTools.TOPK_ALWAYS)
        assertTrue("media_do غائبة عن قائمة TOPK_ALWAYS", "media_do" in AiTools.TOPK_ALWAYS)
        assertTrue("media_capabilities غائبة عن قائمة TOPK_ALWAYS", "media_capabilities" in AiTools.TOPK_ALWAYS)
    }

    @Test
    fun everyKitOperationHasARegisteredTool() {
        val known = AiTools.knownToolNames()
        MediaKit.Op.values().forEach { op ->
            assertTrue("عملية بلا أداة مسجلة: ${op.id}", MediaKit.availableTools(op, known).isNotEmpty())
        }
    }

    @Test
    fun phaseAssignmentTreatsMediaWritesAsEdits() {
        // أدوات الوسائط التي تكتب في media/ تُعدّ تعديلاً في دورة الكود مثل بقية أدوات الملفات.
        assertEqualsMediaPhase("media_convert")
        assertEqualsMediaPhase("media_extract_audio")
        assertEqualsMediaPhase("media_download")
    }

    private fun assertEqualsMediaPhase(tool: String) {
        assertTrue(
            "أداة الوسائط $tool لا تُصنَّف مرحلة تعديل",
            AiTools.phaseOf(tool) == ToolPhase.EDIT
        )
    }
}
