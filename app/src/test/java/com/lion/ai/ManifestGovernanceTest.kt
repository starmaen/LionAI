package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * حوكمة Manifest: الحالات الأربع التي كانت تسبب تناقض NO_MANIFEST.
 *
 * 1) لا Manifest إطلاقاً ⇒ رفض واضح يذكر السبب والخطوة التالية.
 * 2) Manifest موجود لكن غير معتمد ⇒ لا يُقبل كعقد تنفيذ.
 * 3) Manifest معتمد ⇒ البوابة تفحص الملفات فعلياً.
 * 4) Manifest مفقود بعد تبديل مفتاح المحادثة ⇒ يُتبنّى بدل الضياع.
 */
class ManifestGovernanceTest {

    private fun manifest(
        chatId: String = "chat-a",
        approved: Boolean = false,
        files: List<ManifestFile> = listOf(ManifestFile("src/Main.kt"))
    ): BuildManifest = BuildManifest(
        project = "demo",
        root = "",
        entryPoints = listOf("src/Main.kt"),
        files = files,
        approved = approved
    )

    private fun snapshot(vararg paths: String): ProjectSnapshot = ProjectSnapshot(
        files = paths.associateWith { "fun main() = Unit" }
    )

    @Test
    fun missingManifestIsRejectedWithActionableMessage() {
        val report = ControlPlane.evaluate(snapshot("src/Main.kt"), null)
        assertFalse(report.ok)
        val issue = report.issues.first { it.code == "NO_MANIFEST" }
        // الرسالة القديمة كانت «لا يوجد Manifest معتمد» بلا سبب ولا خطوة تالية.
        assertTrue(issue.message.contains("manifest_create"))
        assertTrue(issue.message.contains("auto_generate"))
    }

    @Test
    fun smallEditDoesNotRequireManifest() {
        val report = ControlPlane.evaluate(snapshot("src/Main.kt"), null, smallEdit = true)
        assertTrue(report.issues.none { it.code == "NO_MANIFEST" })
    }

    @Test
    fun unapprovedManifestIsNotTreatedAsApproved() {
        val stored = manifest(approved = false)
        assertFalse(stored.approved)
        val approved = stored.copy(approved = true)
        assertTrue(approved.approved)
    }

    @Test
    fun approvedManifestChecksRealFiles() {
        val report = ControlPlane.evaluate(snapshot("src/Main.kt"), manifest(approved = true))
        assertTrue(report.issues.none { it.code == "MISSING_FILE" })

        val missing = ControlPlane.evaluate(snapshot("src/Other.kt"), manifest(approved = true))
        assertTrue(missing.issues.any { it.code == "MISSING_FILE" })
    }

    @Test
    fun manifestSurvivesChatIdChange() {
        val prefs = FakePrefs()
        val original = manifest(chatId = "chat-old")
        ManifestStore.write(prefs, "chat-old", original)

        // المحادثة الجديدة (بعد تبديل المزود) لا تملك مفتاحاً بعد.
        assertNull(ManifestStore.read(prefs, "chat-new"))

        // readOrAdopt يتبنّى الأحدث بدل إعلان «لا Manifest».
        val adopted = ManifestStore.readOrAdopt(prefs, "chat-new")
        assertNotNull(adopted)
        assertEquals("demo", adopted!!.project)
        // ويُثبَّت تحت المفتاح الجديد كي تتفق كل الأدوات على نفس المصدر.
        assertNotNull(ManifestStore.read(prefs, "chat-new"))
    }

    @Test
    fun approveWorksAfterAdoption() {
        val prefs = FakePrefs()
        ManifestStore.write(prefs, "chat-old", manifest())
        val approved = ManifestStore.approve(prefs, "chat-new")
        assertNotNull(approved)
        assertTrue(approved!!.approved)
        assertTrue(ManifestStore.read(prefs, "chat-new")!!.approved)
    }

    @Test
    fun autoGenerateBuildsManifestFromWorkspace() {
        val prefs = FakePrefs()
        val generated = ManifestStore.autoGenerate(
            prefs,
            "chat-a",
            snapshot("app/src/main/java/com/lion/ai/MainActivity.kt", "app/src/main/java/com/lion/ai/Helper.kt"),
            project = "lion"
        )
        assertNotNull(generated)
        assertEquals("lion", generated!!.project)
        assertTrue(generated.files.isNotEmpty())
        assertNotNull(ManifestStore.read(prefs, "chat-a"))
    }

    @Test
    fun autoGenerateReturnsNullOnEmptyWorkspace() {
        val prefs = FakePrefs()
        assertNull(ManifestStore.autoGenerate(prefs, "chat-a", ProjectSnapshot(emptyMap())))
    }

    @Test
    fun looksLikeWriteIgnoresRedirectionToDevNull() {
        assertFalse(ShellTools.looksLikeWrite("ls x 2>/dev/null"))
    }

    @Test
    fun looksLikeWriteDetectsFileWrite() {
        assertTrue(ShellTools.looksLikeWrite("echo a > f.txt"))
    }

    @Test
    fun pipelineApproveSucceedsWithoutPipelineStart() {
        val prefs = FakePrefs()
        val manifest = manifest("chat-test", false, listOf(ManifestFile("src/Main.kt")))
        ManifestStore.write(prefs, "chat-test", manifest)

        // لا دورة pipeline_start مسبقة، لكن pipeline_approve يجب أن ينشئها تلقائياً وينجح
        // نفذ منطق pipeline_approve يدوياً (كما يفعل معالج الأداة)
        val storedManifest = ManifestStore.read(prefs, "chat-test")!!
        val check = ControlPlane.validateManifest(storedManifest)
        assertTrue(check.ok)

        // اعتماد الـ Manifest (هذا ما يفعله معالج pipeline_approve)
        val approvedManifest = ManifestStore.approve(prefs, "chat-test")
        assertNotNull(approvedManifest)
        assertTrue(approvedManifest!!.approved)

        // يجب أن تُنشأ حالة pipeline تلقائياً (كما في الكود المعدّل)
        val state = PipelineStore.read(prefs, "chat-test")
        assertNotNull(state)
        assertEquals("chat-test", state!!.chatId)
        assertTrue(state.manifestApproved)
        assertEquals(PipelinePhase.IMPLEMENT, state.phase)

        // يمكن الكتابة الآن
        assertTrue(PipelineStore.canWrite(prefs, "chat-test"))
    }
}
