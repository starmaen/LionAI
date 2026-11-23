package com.lion.ai.agent
import org.json.JSONObject

/**
 * إصلاح نقل المعاملات المبتورة: نماذج ضعيفة ترسل استدعاء الأداة بلا args أو بـ args فارغ
 * بعد فكّ JSON مقطوع. الإصلاح العام: تُكمل المعاملات من آخر استدعاء ناجح لنفس الأداة،
 * ولا يُطبَّق على أدوات الكتابة/التعديل إطلاقاً (لا إعادة تنفيذ صامتة لأثر جانبي).
 */
internal object ArgRepair {
    internal const val UNPARSED = "_unparsed_arguments"

    /** هل وصل الاستدعاء بلا معاملات نافعة؟ (فارغ تماماً، أو مفتاح _unparsed_arguments فقط). */
    fun isEmptyArgs(args: JSONObject): Boolean =
        args.length() == 0 || (args.length() == 1 && args.has(UNPARSED))

    /**
     * نقل معاملات آخر استدعاء ناجح إلى استدعاء وصل فارغاً.
     * يعيد true إذا حُملت المعاملات فعلاً، وfalse إذا رُفض النقل (مصدر فارغ أو هدف ليس فارغاً).
     */
    fun carryArgs(target: JSONObject, source: JSONObject): Boolean {
        if (!isEmptyArgs(target)) return false
        if (source.length() == 0) return false
        target.remove(UNPARSED)
        source.keys().forEach { key -> target.put(key, source.get(key)) }
        return true
    }
}
