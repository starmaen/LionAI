package com.lion.ai.agent
import org.json.JSONObject

/**
 * تصحيح أنواع المعاملات وفق توقيع الأداة (مخطط JSON مشتق من مثال التوقيع):
 * نماذج ضعيفة ترسل الأرقام والقيم المنطقية والمصفوفات والكائنات كنصوص؛ نحوّل ما
 * يُحلَّل بشكل نظيف فقط إلى النوع المستهدف، ولا نلمس القيم التي لا تطابق النوع.
 */
internal object ArgCoercion {
    fun coerce(args: JSONObject, example: JSONObject?) {
        if (example == null || example.length() == 0) return
        example.keys().forEach { key ->
            val raw = args.opt(key)
            if (raw !is String) return@forEach
            val trimmed = raw.trim()
            when (example.opt(key)) {
                is Number -> {
                    trimmed.toLongOrNull()?.let { args.put(key, it) }
                        ?: trimmed.toDoubleOrNull()?.let { args.put(key, it) }
                }
                is Boolean -> when (trimmed.lowercase()) {
                    "true" -> args.put(key, true)
                    "false" -> args.put(key, false)
                }
                is org.json.JSONArray -> if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                    runCatching { org.json.JSONArray(trimmed) }.getOrNull()?.let { args.put(key, it) }
                }
                is JSONObject -> if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                    runCatching { JSONObject(trimmed) }.getOrNull()?.let { args.put(key, it) }
                }
            }
        }
    }
}
