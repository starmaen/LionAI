package com.lion.ai

import kotlin.test.assertEquals

class SelfTestWordsTest {

    // اختبار: "مرحبا بالعالم" يساوي 2
    @org.junit.Test
    fun testHelloWorld() {
        val text = "مرحبا بالعالم"
        assertEquals(2, com.lion.ai.SelfTestWords.countWords(text))
    }

    // اختبار: "   " (مسافات فقط) يساوي 0
    @org.junit.Test
    fun testSpacesOnly() {
        val text = "   "
        assertEquals(0, com.lion.ai.SelfTestWords.countWords(text))
    }
}
