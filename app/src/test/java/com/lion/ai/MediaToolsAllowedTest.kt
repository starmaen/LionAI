package com.lion.ai

import com.lion.ai.tools.ShellTools
import org.junit.Assert.assertTrue
import org.junit.Test

/** LION-MEDIA-TOOLS: أوامر الوسائط يجب أن تكون مسموحة وإلا فشل yt-dlp/ffmpeg حتى بعد التثبيت. */
class MediaToolsAllowedTest {
    @Test
    fun mediaCommandsAreAllowed() {
        listOf("ffmpeg", "ffprobe", "yt-dlp").forEach { assertTrue("$it must be allowed", it in ShellTools.ALLOWED) }
    }
}
