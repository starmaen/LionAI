package com.lion.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.ArgCoercion

class ArgCoercionTest {
    @Test
    fun coercesNumbersBooleansArraysAndObjectsToSignatureTypes() {
        val example = JSONObject("""{"lines":10,"deep":true,"tags":["a"],"opts":{"x":1},"path":"f.kt"}""")
        val args = JSONObject("""{"lines":"42","deep":"true","tags":"[\"a\",\"b\"]","opts":"{\"x\":2}","path":"f.kt"}""")
        ArgCoercion.coerce(args, example)
        assertEquals(42L, args.optLong("lines"))
        assertEquals(true, args.optBoolean("deep"))
        assertEquals(2, args.optJSONArray("tags").length())
        assertEquals(2, args.optJSONObject("opts").optInt("x"))
        assertEquals("f.kt", args.optString("path"))
    }

    @Test
    fun coercesDecimalNumbersAndRejectsUnparseableValues() {
        val example = JSONObject("""{"ratio":0.5,"deep":true}""")
        val args = JSONObject("""{"ratio":"3.5","deep":"maybe"}""")
        ArgCoercion.coerce(args, example)
        assertEquals(3.5, args.optDouble("ratio"), 0.0001)
        // «maybe» ليست قيمة منطقية مفهومة: تبقى كما وصلت ولا تُفسَّر قسراً.
        assertEquals("maybe", args.optString("deep"))
    }

    @Test
    fun ignoresNullExampleAndNonStringValues() {
        val args = JSONObject("""{"lines":7}""")
        ArgCoercion.coerce(args, null)
        ArgCoercion.coerce(args, JSONObject())
        assertEquals(7, args.optInt("lines"))
    }
}
