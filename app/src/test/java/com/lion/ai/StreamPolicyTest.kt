package com.lion.ai

import com.lion.ai.media.StreamPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamPolicyTest {
    @Test fun officialHostsPass() {
        assertTrue(StreamPolicy.isOfficialHost("https://www.youtube.com/watch?v=x"))
        assertTrue(StreamPolicy.isOfficialHost("https://live.aljazeera.net/x"))
        assertTrue(StreamPolicy.isOfficialHost("https://archive.org/details/x"))
    }

    @Test fun unknownHostsAndGarbageAreRefused() {
        assertFalse(StreamPolicy.isOfficialHost("https://streamhls.to/e/abc"))
        assertFalse(StreamPolicy.isOfficialHost("https://365scores.com"))
        assertFalse(StreamPolicy.isOfficialHost("not a url"))
        assertTrue(StreamPolicy.refusal("https://streamhls.to/e/abc").contains("streamhls.to"))
    }
}
