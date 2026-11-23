package com.lion.ai

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals

class SelfTestMathTest {
    @Test
    fun testAddAll() {
        val math = SelfTestMath()
        assertEquals(6, math.addAll(listOf(1, 2, 3)))
        assertEquals(0, math.addAll(emptyList()))
    }
}