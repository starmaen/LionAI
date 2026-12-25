package com.lion.ai

import com.lion.ai.media.MediaAutoBlock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/** مؤقت: يتحقق من مسار التطبيق على الشبكة الحقيقية، ثم يُحذف. */
class TmpLiveSongTest {
    @Test fun realSongSearch() = runBlocking {
        val built = MediaAutoBlock.buildFull(FakePrefs(linkedMapOf()), "اعطني اغنية نعناعة لمحمد منير")
        assertTrue(built.picks.toString(), built.picks.any { it.fromYouTube && "نعناع" in it.title })
    }
}
