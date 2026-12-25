package com.lion.ai

import com.lion.ai.media.MediaAutoBlock
import com.lion.ai.media.StreamEngine
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/** مؤقت: يتحقق من مسار التطبيق على الشبكة الحقيقية، ثم يُحذف. */
class TmpLiveSongTest {
    @Test fun realSongSearch() = runBlocking {
        val built = MediaAutoBlock.buildFull(FakePrefs(linkedMapOf()), "اعطني اغنية نعناعة لمحمد منير")
        assertTrue(built.picks.toString(), built.picks.any { it.fromYouTube && "نعناع" in it.title })
    }

    @Test fun realChannelSearchPlays() = runBlocking {
        val root: File = Files.createTempDirectory("iptv").toFile()
        val found = StreamEngine.Iptv.search(root, "الجزيرة", 6)
        assertTrue("no channels", found.any { "jazeera" in it.name.lowercase() })
        assertTrue("none streams: $found", found.any { StreamEngine.resolve(it.url, 15_000).ok })
    }
}
