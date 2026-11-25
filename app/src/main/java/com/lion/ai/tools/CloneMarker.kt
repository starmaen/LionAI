package com.lion.ai.tools

import org.json.JSONObject
import java.io.File

/**
 * بصمة استنساخ على القرص داخل مجلد المشروع المستنسخ (`.lion-clone.json`).
 *
 * المشكلة التي تعالجها: حالة «تم الاستنساخ» كانت في ذاكرة الحلقة وحدها (PhaseTracker)، فتُنسى عند كل رسالة
 * جديدة في المحادثة نفسها؛ فيرفض الوكيل أول تعديل بحجة «لا تعدّل قبل الاستنساخ» ويعيد github_clone، والاستنساخ
 * ينقل المجلد الحالي (وفيه تعديلات غير مدفوعة) إلى النسخ الاحتياطية — فيتكرر الاستنساخ ويضيع العمل.
 * البصمة تجعل الحقيقة هي القرص: المجلد المستنسخ يبقى معروفاً عبر الجولات والمحادثات وإعادة تشغيل التطبيق.
 * منطق نقي (java.io فقط) فيُختبر بوحدة اختبار عادية.
 */
object CloneMarker {
    const val NAME = ".lion-clone.json"

    /** يكتب البصمة في جذر النسخة. أي فشل في الكتابة لا يوقف الاستنساخ نفسه. */
    fun write(dir: File, repo: String, ref: String, now: Long = System.currentTimeMillis()) {
        runCatching {
            File(dir, NAME).writeText(
                JSONObject().put("repo", repo).put("ref", ref).put("at", now).toString(),
                Charsets.UTF_8
            )
        }
    }

    fun read(dir: File): JSONObject? = runCatching {
        val f = File(dir, NAME)
        if (f.isFile) JSONObject(f.readText(Charsets.UTF_8)) else null
    }.getOrNull()

    fun exists(dir: File): Boolean = File(dir, NAME).isFile

    /** هل [file] (ملف أو مجلد) داخل نسخة مستنسخة تحت [root]؟ يصعد من الملف إلى الجذر بحثاً عن البصمة. */
    fun insideClone(root: File, file: File): Boolean {
        val top = runCatching { root.canonicalFile }.getOrNull() ?: return false
        var cur: File? = runCatching { file.canonicalFile }.getOrNull() ?: return false
        var guard = 0
        while (cur != null && cur != top && cur.path.startsWith(top.path) && guard++ < 40) {
            if (exists(cur)) return true
            cur = cur.parentFile
        }
        return false
    }

    /**
     * بعد دمج ناجح: تُسقَط بصمات نسخ [fullName] ليبدأ الاستنساخ التالي من الفرع الافتراضي المحدّث
     * (بدل أن يبقى الوكيل على نسخة قديمة). يبحث بعمق محدود تحت `repos/` فقط.
     */
    fun invalidate(root: File, fullName: String): Int {
        val repos = File(root, "repos")
        if (!repos.isDirectory) return 0
        var removed = 0
        fun walk(dir: File, depth: Int) {
            if (depth > 4) return
            val marker = File(dir, NAME)
            if (marker.isFile && read(dir)?.optString("repo").equals(fullName, ignoreCase = true)) {
                if (marker.delete()) removed++
                return
            }
            dir.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }?.forEach { walk(it, depth + 1) }
        }
        walk(repos, 0)
        return removed
    }
}
