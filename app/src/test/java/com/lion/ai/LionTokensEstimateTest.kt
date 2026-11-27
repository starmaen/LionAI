package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.providers.LionTokens

/**
 * LION-AGENT-FIX-4: تقدير الرموز للعربية/النص المختلط = عدد الأحرف ÷ 2.5
 * (كان ÷2.2 فيُضخّم التقدير ويضيّق ميزانية السياق). نقطة التقدير الوحيدة هي
 * LionTokens.estimate وكل مواضع الميزانية (LionContext.historyBudget/fit و
 * LionToolPicker.pick) تمر عبرها.
 */
class LionTokensEstimateTest {

    @Test
    fun arabicTextIsEstimatedAtCharsDividedByTwoPointFive() {
        val text = "أبجد هوز حطي" // 10 أحرف عربية + 2 مسافة
        // عربي: 10/2.5 = 4.0، غير عربي: 2/3.8 = 0.53 => ceil(4.53) = 5، +1 = 6
        assertEquals(6, LionTokens.estimate(text))
    }

    @Test
    fun pureArabicDividesByTwoPointFiveNotTwoPointTwo() {
        val arabicOnly = "سلامعليكم" // 9 أحرف عربية بلا فواصل
        // 9/2.5 = 3.6 => ceil = 4، +1 = 5 (القديم 9/2.2 = 4.09 => ceil 5، +1 = 6)
        assertEquals(5, LionTokens.estimate(arabicOnly))
        val long = "اكتببرنامجاتطويلهعربيه" // 22 حرفاً عربياً
        // 22/2.5 = 8.8 => ceil = 9، +1 = 10؛ والقديم كان 22/2.2 = 10 => 11
        assertEquals(10, LionTokens.estimate(long))
    }

    @Test
    fun mixedAndEmptyTextsRemainDeterministic() {
        assertEquals(0, LionTokens.estimate(""))
        val mixed = "Hello مرحبا" // 5 لاتينية + مسافة + 5 عربية
        // لاتيني: 6/3.8 = 1.58، عربي: 5/2.5 = 2.0 => ceil(3.58) = 4، +1 = 5
        assertEquals(5, LionTokens.estimate(mixed))
        // التقدير حتمي: النص نفسه يعطي الرقم نفسه
        assertEquals(LionTokens.estimate(mixed), LionTokens.estimate(mixed))
        // حساب الأدوار يضيف ثابت 4 لكل دور
        val turns = listOf(
            com.lion.ai.providers.ChatTurn("user", "مرحبا"),
            com.lion.ai.providers.ChatTurn("assistant", "أهلاً")
        )
        assertTrue(LionTokens.estimate(turns) >= 8)
    }
}
