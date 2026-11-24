package com.lion.ai

import com.lion.ai.core.SelfTestWords
import org.junit.Assert.assertEquals
import org.junit.Test

class SelfTestWordsTest {

    // اختبار: "مرحبا بالعالم" يساوي 2
    @Test
    fun testHelloWorld() {
        val text = "مرحبا بالعالم"
        assertEquals(2, SelfTestWords.countWords(text))
    }

    // اختبار: "   " (مسافات فقط) يساوي 0
    @Test
    fun testSpacesOnly() {
        val text = "   "
        assertEquals(0, SelfTestWords.countWords(text))
    }
}
