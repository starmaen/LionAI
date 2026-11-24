package com.lion.ai

import com.lion.ai.tools.FileSearch
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileSearchTest {
    private fun tree(): File {
        val root = Files.createTempDirectory("fs").toFile()
        File(root, "app/src").mkdirs(); File(root, "build/out").mkdirs(); File(root, "node_modules/x").mkdirs()
        File(root, "app/src/Main.kt").writeText("package a\nclass MainAgent {\n    fun run() = 1\n}\nobject Other\n")
        File(root, "app/src/notes.md").writeText("class MainAgent mentioned in docs\n")
        File(root, "build/out/Gen.kt").writeText("class MainAgent generated\n")
        File(root, "node_modules/x/lib.js").writeText("class MainAgent vendored\n")
        return root
    }
    private fun run(root: File, q: String, o: FileSearch.Options = FileSearch.Options()) =
        FileSearch.run(root, root, { it.relativeTo(root).path.replace('\\', '/') }, q, o)

    @Test fun skipsBuildAndVendorDirs() {
        val r = run(tree(), "MainAgent")
        assertTrue(r.hits.none { it.path.startsWith("build/") || it.path.startsWith("node_modules/") })
        assertEquals(2, r.matches)
    }

    @Test fun globFiltersByExtension() {
        val r = run(tree(), "MainAgent", FileSearch.Options(glob = "*.kt"))
        assertEquals(listOf("app/src/Main.kt"), r.hits.map { it.path }.distinct())
    }

    @Test fun alternationAndRegexWork() {
        val root = tree()
        assertEquals(2, run(root, "MainAgent|Other", FileSearch.Options(glob = "*.kt")).matches)
        val def = run(root, "(class|object)\\s+\\w+", FileSearch.Options(regex = true, glob = "*.kt"))
        assertEquals(2, def.matches)
    }

    @Test fun wholeWordAvoidsPartialMatches() {
        val root = tree()
        // «Agent» جزء من MainAgent فقط (لا في اسم أي ملف): كلمة كاملة لا تطابقه، والبحث العادي يطابقه.
        assertEquals(0, run(root, "Agent", FileSearch.Options(wholeWord = true, glob = "*.kt")).matches)
        assertTrue(run(root, "Agent", FileSearch.Options(glob = "*.kt")).matches > 0)
        assertTrue(run(root, "MainAgent", FileSearch.Options(wholeWord = true, glob = "*.kt")).matches > 0)
    }

    @Test fun contextLinesAreMarkedAndLimitIsReported() {
        val root = tree()
        val r = run(root, "MainAgent", FileSearch.Options(glob = "*.kt", context = 1))
        assertTrue(r.hits.any { it.isContext })
        val limited = run(root, "a", FileSearch.Options(maxResults = 1))
        assertTrue(limited.limitHit)
        assertTrue(FileSearch.format("a", FileSearch.Options(maxResults = 1), limited).contains("بلغ البحث حد النتائج"))
    }

    @Test fun emptyResultExplainsAlternatives() {
        val root = tree()
        val r = run(root, "zzzNothing")
        val text = FileSearch.format("zzzNothing", FileSearch.Options(), r)
        assertTrue(text.contains("لا نتائج") && text.contains("regex=true"))
        assertFalse(text.contains("•"))
    }

    @Test(expected = IllegalArgumentException::class) fun invalidRegexIsAClearError() {
        run(tree(), "(unclosed", FileSearch.Options(regex = true))
    }
}
