package com.lion.ai

import com.lion.ai.media.StreamKit
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelNameTest {
    @Test fun arabicNamesMatchLatinLists() {
        val list = StreamKit.parseM3u("#EXTM3U\n#EXTINF:-1,Al Jazeera\nhttps://a.example/j.m3u8\n#EXTINF:-1,Al Ekhbariya\nhttps://a.example/e.m3u8\n")
        assertEquals("Al Jazeera", StreamKit.findChannels(list, "الجزيرة").single().name)
    }
}
