package com.lion.ai

import com.lion.ai.data.ImageAttachment
import com.lion.ai.tools.ImageToText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VisionFallbackTest {
    private val image = ImageAttachment("a.png", "image/png", "QUJD")
    private val ok = 200 to """{"choices":[{"message":{"content":"وصف"}}]}"""
    private val calls = mutableListOf<Pair<String, String>>()

    @Before fun setUp() = ImageToText.resetState()

    @After fun tearDown() = ImageToText.resetState()

    private fun respond(reply: (String) -> Pair<Int, String>) {
        ImageToText.transport = { url, key, _ ->
            calls.add(url to key)
            reply(url)
        }
    }

    private fun describe() =
        ImageToText.describe(FakePrefs(linkedMapOf("api_key_pollinations" to "pk")), image, "")

    @Test fun pollinationsKeyIsUsed() {
        respond { ok }
        assertEquals("وصف", describe())
        assertTrue(calls.single().first.startsWith("https://gen.pollinations.ai/"))
        assertEquals("pk", calls.single().second)
    }

    @Test fun failsOverToKeylessService() {
        respond { if ("pollinations" in it) 401 to "" else ok }
        assertEquals("وصف", describe())
        assertEquals("", calls.last().second)
        assertNull(ImageToText.lastFailure)
    }

    @Test fun reportsEveryFailureByName() {
        respond { 403 to "" }
        assertNull(describe())
        val why = ImageToText.lastFailure.orEmpty()
        assertTrue("pollinations: HTTP 403" in why)
        assertTrue("ovh-free/" in why)
    }
}
