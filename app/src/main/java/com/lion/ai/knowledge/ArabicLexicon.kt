package com.lion.ai.knowledge

import com.lion.ai.agent.TextNorm

/**
 * طبقة عربية خفيفة لتحسين استرجاع lion-1 — «القاموس» الذي يحتاجه فعلاً، لا محلّل صرفي كامل.
 *
 * لماذا:
 *  النموذج المحلي 1.5B لا يستطيع «فهم» سؤال عربي بصيغ مختلفة ثم ربطه بملف إنجليزي المصطلح.
 *  الأرخص والأدق: تطبيع متساوٍ للطرفين (سؤال/نص) + مرادفات تقنية عربي↔إنجليزي + جذع خفيف
 *  بقواعد إزاحة بادئات/لواحق. هذا يرفع نسبة إصابة الاسترجاع أكثر مما يرفعها نموذج أكبر.
 *
 * ما لا نفعله هنا (بقصد):
 *  - لا محلّل صرفي (Farasa/ArabicNLP): وزن كبير، بلا عائد ملموس فوق التطبيع + الجذع الخفيف.
 *  - لا قوائم كبيرة: كل سطر هنا باليد لأنه يعني شيئاً؛ الملف يبقى بعشرات الكيلوبايت.
 *
 * القاعدة: أي دالة هنا يجب أن تكون **حتمية ورخيصة** (تُستدعى في كل استعلام ومقطع)، وأن تحافظ
 * على حدود الكلمات ليمكن مطابقة «حرف مقابل حرف» عند الحاجة.
 */
internal object ArabicLexicon {

    /** لواحق تزاد على الجذر: العربية تكتب «الدوال»، «بالمكتبة»، «والمسار»… فنطابق ما بعد الإزالة. */
    private val PREFIXES = listOf("وال", "بال", "كال", "فال", "لل", "ال", "و", "ف", "ب", "ك", "ل")

    /**
     * اللواحق مرتّبة من الأطول للأقصر حتى لا نزيل «ات» من «معلومات» ثم نتوقع مطابقة «معلوم».
     * نتوقف قبل جذع طوله < 3 حروف: تحته يصبح الحذف خطراً (يخلط بين كلمات مختلفة).
     */
    private val SUFFIXES = listOf(
        "يهات", "اتها", "ونها", "انهما", "تين", "يها", "وها", "هما", "كما", "ات", "ون", "ين",
        "ان", "ها", "هم", "كن", "نا", "ها", "ه", "ي", "ة", "ه", "ك"
    )

    /** مرادفات تقنية متبادلة عربي ↔ إنجليزي (الطرفان يُقارنان بعد التطبيع). */
    private val SYNONYMS: Map<String, String> = mapOf(
        "تراجع" to "fallback", "احتياط" to "fallback", "بديل" to "fallback",
        "مسارات" to "route", "كتله" to "block", "تعليمات" to "prompt", "موجه" to "prompt",
        "يحفظ" to "save", "محفوظ" to "saved", "يستدعي" to "call", "نداء" to "call",
        "ملف" to "file", "ملفات" to "file", "مجلد" to "dir", "مجلدات" to "dir", "مسار" to "path",
        "داله" to "function", "دوال" to "function", "وسيط" to "param", "وسائط" to "param",
        "مكتبه" to "library", "حزمه" to "package", "اعتماديه" to "dependency", "اعتماديات" to "dependency",
        "اختبار" to "test", "اختبارات" to "test", "بناء" to "build", "ترجمه" to "compile",
        "خطا" to "error", "اخطاء" to "error", "تحذير" to "warning", "محرك" to "engine",
        "مزود" to "provider", "نموذج" to "model", "وكيل" to "agent", "ادوات" to "tool",
        "سجل" to "log", "قاعده" to "database", "قواعد" to "database", "جدول" to "table",
        "خادم" to "server", "خوادم" to "server", "شبكه" to "network", "تنزيل" to "download",
        "تحميل" to "download", "رفع" to "upload", "بحث" to "search", "فهرس" to "index",
        "نسخه" to "version", "اصدار" to "version", "تعديل" to "edit", "تحديث" to "update",
        "واجهه" to "ui", "شاشه" to "screen", "زر" to "button", "قائمه" to "list",
        "صوره" to "image", "فيديو" to "video", "صوت" to "audio", "صلاحيه" to "permission",
        "يفشل" to "fail", "فشل" to "fail", "فاشل" to "fail", "ينجح" to "success",
        "يستخدم" to "use", "استخدام" to "use", "يعمل" to "work", "يقرا" to "read", "يكتب" to "write",
        "يبني" to "build", "بناء" to "build", "تشغيل" to "run", "يشرح" to "explain",
        "امان" to "security", "تشفير" to "encrypt", "مفتاح" to "key", "توكن" to "token"
    )

    /**
     * مرادفات متعددة الكلمات — تُطابق **كلمات كاملة** لا نصوصاً جزئية.
     * سبب التصحيح: استبدال «فشل البناء» نصياً كان يطابق ذيل «يـفشل البناء» فيترك رمزاً مشوّهاً
     * «يbuild failed»، فيفشل البحث بصمت. المطابقة على مستوى الكلمة تمنع هذا الصنف من الأخطاء.
     */
    private val PHRASES: Map<String, String> = mapOf(
        "ملفات يتيمه" to "orphan files",
        "كيف يعمل" to "how works",
        "ما هي" to "what is", "ما هو" to "what is", "ما معني" to "what is", "ما معنى" to "what is",
        "سبب الفشل" to "failure cause", "فشل البناء" to "build failed",
        "دوال غير مستخدمه" to "unused functions"
    )

    /** تطبيع موحّد: همزات/تاء/ألف مقصورة/تشكيل/تطويل/أرقام عربية → حروف لاتينية صغيرة. */
    fun normalize(text: String): String {
        val base = TextNorm.arabic(text)
            .filterNot { it in '\u064B'..'\u065F' || it == '\u0640' || it in BIDI }
        val sb = StringBuilder(base.length)
        for (c in base) sb.append(if (isWordChar(c)) c else ' ')
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /**
     * حدّ «حرف الكلمة»: حروف وأرقام و`_` فقط. التحقق بـ`code > 0x05FF` كان يبتلع علامة الاستفهام
     * العربية «؟» (U+061F) والعلامات الاتجاهية (U+200E/200F) داخل الرمز، فتفشل المطابقة
     * بصمت: السؤال يُرمَّز «البناء؟» والنص «البناء» فيصيران رمزين مختلفين.
     */
    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

    /** علامات اتجاه/تنسيق عربية لاتينية تُزال قبل التحليل (لا معنى لها في المطابقة). */
    private val BIDI = charArrayOf('\u200E', '\u200F', '\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\uFEFF')

    /**
     * يُحلّل نصاً إلى رموز بحث: تطبيع → مرادفات عبارات (كلمات كاملة) → مرادف كل كلمة → جذع خفيف.
     * المخرجات مختلفة (deduped) ومرتّبة كما ظهرت، ليكون التقييم مستقراً بين التشغيلات.
     */
    fun tokens(text: String, stem: Boolean = true): List<String> {
        val words = normalize(text).split(' ').filter { it.isNotEmpty() }
        val out = LinkedHashSet<String>()
        fun add(word: String) {
            if (word.length < 2 || word in STOP) return
            // المرادف يُطبَّق على الكلمة كما هي ثم يفكّ إلى كلماته (قد يكون إنجليزياً بمسافة).
            val mapped = synonym(word) ?: word
            for (part in mapped.split(' ')) {
                if (part.length < 2 || part in STOP) continue
                out += if (stem) stem(part) else part
            }
        }
        var i = 0
        while (i < words.size) {
            var matched = false
            for (n in 3 downTo 2) {
                if (i + n > words.size) continue
                val key = words.subList(i, i + n).joinToString(" ")
                val mapped = PHRASES[key] ?: PHRASES[stripArticle(key)]
                if (mapped != null) {
                    for (part in mapped.split(' ')) {
                        if (part.length >= 2 && part !in STOP) out += if (stem) stem(part) else part
                    }
                    i += n
                    matched = true
                    break
                }
            }
            if (!matched) {
                add(words[i])
                i++
            }
        }
        return out.toList()
    }

    private fun stripArticle(key: String): String =
        PREFIXES.firstOrNull { key.length - it.length >= 3 && key.startsWith(it) }
            ?.let { key.substring(it.length) } ?: key

    /**
     * مرادف الكلمة بأي صيغة وردت: كما هي، أو بعد إزالة «ال» التعريف، أو بعد الجذع.
     * سبب الوجود: «الملف» لا تطابق مفتاح «ملف» في [SYNONYMS]، فكان نصف الأسئلة العربية
     * يُسقط أهم رمز فيه (ملف → file).
     */
    internal fun synonym(word: String): String? {
        SYNONYMS[word]?.let { return it }
        val stripped = PREFIXES.firstOrNull { word.length - it.length >= 3 && word.startsWith(it) }
            ?.let { word.substring(it.length) }
        if (stripped != null) SYNONYMS[stripped]?.let { return it }
        return SYNONYMS[stem(word)]
    }

    /**
     * جذع خفيف: إزالة «ال» التعريف والبادئات ثم لاحقة واحدة طويلة، مع حدود أمان.
     * لا ندّعي أنه جذر لغوي؛ هدفه توحيد صيغ نفس الكلمة فقط (المكتبة/مكتبة/بالمكتبة → مكتب).
     */
    fun stem(word: String): String {
        if (word.length < 4 || word.any { it.code < 0x0600 }) return word  // لاتيني/قصير: لا تلمسه
        var w = word
        // «ال» أولاً لأن «وال/بال» تُخفي التعريف داخلها.
        for (p in PREFIXES) {
            if (w.length - p.length >= 3 && w.startsWith(p)) {
                w = w.substring(p.length)
                break
            }
        }
        for (s in SUFFIXES) {
            if (w.length - s.length >= 3 && w.endsWith(s)) {
                w = w.substring(0, w.length - s.length)
                break
            }
        }
        return w
    }

    /** كلمات إيقاف عربية/إنجليزية مختصرة — أطول قائمة تُضعف الدقة أكثر مما تنفع. */
    private val STOP = setOf(
        // كلمات السؤال نفسها: «أين/كيف/لماذا» تتكرر في كل سؤال ولا تميّز مقطعاً عن آخر، فتُشوّش الترتيب.
        "اين", "كيف", "لماذا", "متي", "هل", "ماذا", "وش", "اي", "منين", "ليش", "علاش",
        "where", "why", "how", "what", "which", "when", "who", "does", "do", "did",
        "في", "من", "علي", "على", "الي", "الى", "الي", "عن", "ان", "او", "ثم", "لا", "ما", "قد",
        "كما", "عند", "حتي", "هذا", "هذه", "ذلك", "هو", "هي", "هم", "كان", "كانت", "تم", "مع",
        "كل", "بعد", "قبل", "بين", "the", "and", "for", "with", "that", "this", "from", "are",
        "was", "of", "to", "in", "on", "at", "by", "as", "is", "it", "be", "or", "an", "a"
    )
}
