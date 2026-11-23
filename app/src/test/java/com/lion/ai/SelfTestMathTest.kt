package com.lion.ai

import org.junit.jupiter.api.Test
import com.lion.ai.core.SelfTestMath
import kotlin.test.assertEquals

class SelfTestMathTest {
    
    @Test
    fun testAddAll() {
        assertEquals(6, SelfTestMath.addAll(listOf(1, 2, 3)))
    }
    
    @Test
    fun testAddAllEmpty() {
        assertEquals(0, SelfTestMath.addAll(emptyList()))
    }
}