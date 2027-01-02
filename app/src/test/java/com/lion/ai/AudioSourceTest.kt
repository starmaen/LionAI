package com.lion.ai

import com.lion.ai.media.AudioSource
import com.lion.ai.media.MediaAct
import com.lion.ai.media.MediaAct.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioSourceTest {
    @Test
    fun songNameIsExtracted() {
        assertEquals("فيروز نسم علينا الهوى", AudioSource.query("ادمج الصورة مع اغنية فيروز نسم علينا الهوى"))
        assertEquals("فيروز", AudioSource.query("ادمج صوت فيروز مع الصورة"))
        assertEquals("وديع الصافي", AudioSource.query("استخرج صوت وديع الصافي من يوتيوب"))
    }

    @Test
    fun attachedFileRequestsHaveNoSongName() {
        assertNull(AudioSource.query("ادمج الصوت مع الصورة"))
        assertNull(AudioSource.query("استخرج الصوت من الفيديو"))
        assertNull(AudioSource.query("استخرج الصوت من الفيديو المرفق"))
    }

    @Test
    fun linksAreDirectCommands() {
        val text = "استخرج الصوت من https://youtu.be/abc123"
        assertEquals("https://youtu.be/abc123", AudioSource.url(text))
        assertEquals(Kind.EXTRACT_AUDIO, MediaAct.kind(text))
        assertEquals(Kind.EXTRACT_AUDIO, MediaAct.kind("نزل اغنية فيروز"))
        assertNull(MediaAct.kind("شغل اغنية فيروز"))
    }
}
