package com.lion.ai.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** منطق Termux الخالص: تحليل الروابط الرمزية، صلاحيات التنفيذ، واختيار إصدار bootstrap. */
class TermuxEnvTest {
    private val sha = "a".repeat(64)
    private val zipUrl = "https://github.com/termux/termux-packages/releases/download/t/bootstrap-aarch64.zip"

    @Test
    fun aptCacheAndResolvConfArePreparedAndBound() {
        val base = java.nio.file.Files.createTempDirectory("termux").toFile()
        try {
            val binds = prepareTermuxExtraBinds(base)
            assertTrue(java.io.File(base, "cache/apt/archives/partial").isDirectory)
            assertTrue(binds.any { it.endsWith(":/data/data/com.termux/cache") })
            assertTrue(binds.any { it.endsWith(":/etc/resolv.conf") })
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun prootFlagsCarrySysvipcForPostgres() {
        // PostgreSQL لا يعمل داخل proot بلا محاكاة SysV IPC، وinitdb يتوقف بلا نهاية.
        assertTrue(termuxProotFlags(true).contains("--sysvipc"))
        assertFalse(termuxProotFlags(false).contains("--sysvipc"))
        assertTrue(termuxProotFlags(true).contains("--link2symlink"))
        assertTrue(termuxProotFlags(true).contains("--kill-on-exit"))
    }

    @Test
    fun symlinkLineIsParsedAndDotSlashRemoved() {
        val link = parseTermuxSymlink("dash←./bin/sh")
        assertNotNull(link)
        assertEquals("dash", link!!.target)
        assertEquals("bin/sh", link.path)
    }

    @Test
    fun malformedOrEscapingSymlinkLinesAreRejected() {
        assertNull(parseTermuxSymlink(""))
        assertNull(parseTermuxSymlink("no-arrow-here"))
        assertNull(parseTermuxSymlink("a←b←c"))
        assertNull(parseTermuxSymlink("x←../../outside"))
    }

    @Test
    fun onlyTermuxExecutablePathsGetExecBit() {
        assertTrue(isTermuxExecutable("bin/apt"))
        assertTrue(isTermuxExecutable("libexec/installed-tests"))
        assertTrue(isTermuxExecutable("lib/apt/methods/https"))
        assertFalse(isTermuxExecutable("etc/apt/sources.list"))
        assertFalse(isTermuxExecutable("share/doc/README"))
    }

    @Test
    fun releasePickerSkipsNonBootstrapDraftsAndMissingDigests() {
        val json = """[
          {"tag_name":"v1.0","assets":[]},
          {"tag_name":"bootstrap-2026.08.30-r1+apt.android-7","draft":true,
           "assets":[{"name":"bootstrap-aarch64.zip","browser_download_url":"$zipUrl","digest":"sha256:$sha"}]},
          {"tag_name":"bootstrap-2026.08.23-r1+apt.android-7","draft":false,"prerelease":false,"body":"",
           "assets":[{"name":"bootstrap-arm.zip","browser_download_url":"$zipUrl","digest":"sha256:$sha"},
                     {"name":"bootstrap-aarch64.zip","browser_download_url":"$zipUrl","digest":"sha256:$sha"}]}
        ]"""
        val picked = parseBootstrapRelease(json)
        assertNotNull(picked)
        assertEquals("bootstrap-2026.08.23-r1+apt.android-7", picked!!.tag)
        assertEquals(sha, picked.sha256)
        assertEquals(zipUrl, picked.url)
    }

    @Test
    fun releasePickerFallsBackToChecksumInReleaseBody() {
        val json = """[{"tag_name":"bootstrap-2026.08.23-r1+apt.android-7",
          "body":"SHA-256: $sha bootstrap-aarch64.zip",
          "assets":[{"name":"bootstrap-aarch64.zip","browser_download_url":"$zipUrl"}]}]"""
        assertEquals(sha, parseBootstrapRelease(json)?.sha256)
    }

    @Test
    fun releasePickerRefusesAssetsWithoutChecksumOrHttps() {
        val noSum = """[{"tag_name":"bootstrap-2026.08.23-r1+apt.android-7","body":"",
          "assets":[{"name":"bootstrap-aarch64.zip","browser_download_url":"$zipUrl"}]}]"""
        assertNull(parseBootstrapRelease(noSum))
        val http = """[{"tag_name":"bootstrap-2026.08.23-r1+apt.android-7",
          "assets":[{"name":"bootstrap-aarch64.zip","browser_download_url":"http://x/y.zip","digest":"sha256:$sha"}]}]"""
        assertNull(parseBootstrapRelease(http))
        assertNull(parseBootstrapRelease("not json"))
    }
}
