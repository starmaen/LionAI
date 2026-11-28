package com.lion.ai.agent
import java.util.concurrent.ConcurrentHashMap

/**
 * مقاطعة المستخدم أثناء عمل الوكيل.
 *
 * - أمر إيقاف صريح («توقف»، «قف»، «stop»…): إيقاف فوري للمحادثة كلها، يشمل ضغط زر الإيقاف في صفحة الموقع.
 * - ملاحظة/سؤال/تصحيح عادي: **لا يتوقف العمل**. تُحفظ الرسالة وتُقرأ عند أقرب نقطة آمنة بين خطوتين (فلا تُقطع
 *   كتابة ملف أو بناء أو دفع في منتصفها)، وتُدرج في طلب الخطوة التالية مع تعليمات: أجب سطراً جانبياً (أو عدّل الخطة)
 *   ثم تابع فوراً دون انتظار «أكمل». إن انتهى التشغيل قبل قراءتها تُرسل كرسالة تالية.
 */
object AgentInterrupt {
    private val requested = ConcurrentHashMap<String, Boolean>()
    private val queued = ConcurrentHashMap<String, String>()

    private val STOP = Regex(
        "^[\\s\\p{P}]*(?:(?:من\\s*فضلك|لو\\s*سمحت|رجاء[اً]?|الآن|الان|فورا|فوراً|يا\\s*\\p{L}+)\\s*)*" +
            "(?:توقف(?:ي|وا)?|اوقف(?:ه|ها|ك)?|أوقف(?:ه|ها|ك)?|قف|كفى|كفي|يكفي|بس|خلاص|لا\\s*تكمل|لاتكمل|لا\\s*تتابع|" +
            "لا\\s*تنفذ|لاتنفذ|لا\\s*تعدل|لاتعدل|إلغاء|الغاء|الغ[ِ]?|الغي|ألغ|ألغي|stop|halt|cancel|abort|enough|wait|hold\\s*on)" +
            "(?:\\s+(?:الان|الآن|فورا|فوراً|هنا|عن\\s*العمل|العمل|التنفيذ|now|please|it))*[\\s\\p{P}]*$",
        RegexOption.IGNORE_CASE
    )

    /** هل الرسالة أمر إيقاف صريح (قصير وخالٍ من أي طلب آخر)؟ */
    fun isStopCommand(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.length > 48) return false
        return STOP.containsMatchIn(t)
    }

    private val revoked = ConcurrentHashMap<String, Boolean>()

    /**
     * رفض فعلي لإجراء («لا تعدل»، «لاترفع»، «لا تتابع»…). الصيغة تشترط حرف المضارعة «ت» بعد «لا»
     * وحدّ كلمة بعد الفعل: كان النمط القديم يطابق «لا مسار» و«لا دفع للرسوم» و«المشكلة لا تحدث»
     * فيُفسَّر كلام عادي من المستخدم أمر إيقاف ويُلغى إذن الكتابة وتتوقف المهمة بلا سبب.
     */
    private val DENY_ACTION = Regex(
        "(?:^|[\\s،,.:؛;])(?:قلت\\s+|اقول\\s+)?لا\\s*ت(?:رفع|عدل|نفذ|كمل|تابع|كتب|غير|حذف|دفع|مس|لمس|بدل|نشئ|نشا|ضف|ضيف|دمج|مرر|اكمل|استمر|واصل|ادفع|ارفع)" +
            "(?:ها|هم|ه|ني|نا|وا|ي)?(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )
    private fun norm(t: String) = t.replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه')

    // رفض محدد الهدف لا يعني «أوقف كل شيء»: «لا تدمج» أو «لا تعدل ملف X» يُمرَّر ملاحظةً ويتابع الوكيل بقية العمل.
    // كان أي مطابقة تُلغي إذن الكتابة للمحادثة كلها فيتعطل الدفع وإصلاح البناء بعد ملاحظة عابرة.
    private val FILE_TOKEN = Regex("[\\p{L}\\p{N}_./-]+\\.[A-Za-z][A-Za-z0-9]{0,5}(?![\\p{L}])|/")
    private val TARGET_NOUN = setOf("ملف", "مجلد", "فرع", "file", "folder", "branch", "dir")
    private val QUANTIFIER = setOf("اي", "كل", "جميع", "any", "all")
    private val SENTENCE_END = Regex("\\.(?=\\s|$)|[،,؛;:!؟?\\n]")

    /** المطابقة [m] رفض لهدف بعينه: فعل الدمج، أو اسم ملف/مسار، أو «ملف/فرع» متبوعاً باسم (لا «أي ملف»). */
    private fun isScoped(t: String, m: MatchResult): Boolean {
        if (m.value.contains("دمج")) return true
        val rest = t.substring(m.range.last + 1).split(SENTENCE_END, limit = 2)[0]
        if (FILE_TOKEN.containsMatchIn(rest)) return true
        val tokens = rest.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return tokens.indices.any { i ->
            tokens[i].lowercase() in TARGET_NOUN && i + 1 < tokens.size && (i == 0 || tokens[i - 1].lowercase() !in QUANTIFIER)
        }
    }

    private fun globalDenial(t: String): Boolean = DENY_ACTION.findAll(t).any { !isScoped(t, it) }

    /** رفض شامل لتعديل/متابعة بأي صياغة («لا تعدل»، «لاترفع تعديلات»، «قلت لا تعدل أي شيء»…) في أي موضع من الرسالة. */
    fun deniesChanges(text: String): Boolean {
        val t = norm(text.trim())
        return t.isNotEmpty() && (isStopCommand(t) || globalDenial(t))
    }

    /** إيقاف فوري: أمر إيقاف صريح، أو رفض شامل قصير للتعديل/المتابعة. */
    fun isHardStop(text: String): Boolean {
        val t = norm(text.trim())
        return isStopCommand(t) || (t.length <= 90 && globalDenial(t))
    }

    /** إلغاء إذن الكتابة فوراً أثناء التشغيل (يُفحص قبل كل أداة تعديل). */
    fun revokeWrite(chatId: String) { if (chatId.isNotBlank()) revoked[chatId] = true }
    fun consumeRevoke(chatId: String): Boolean = chatId.isNotBlank() && revoked.remove(chatId) == true

    // ملاحظات المستخدم أثناء العمل (لا توقف المهمة): تُقرأ عند أقرب نقطة آمنة.
    private val injected = ConcurrentHashMap<String, String>()

    private val QUESTION_START = Regex(
        "^(?:هل|ما|ماذا|لماذا|ليش|كيف|متى|اين|كم|what|why|how|when|where|who|which|is|are|can|do|does)(?:\\s|$)",
        RegexOption.IGNORE_CASE
    )

    /** سؤال جانبي (يُجاب عنه بسطر ثم يُتابع العمل) أم ملاحظة/تصحيح (يُؤخذ بالاعتبار ثم يُتابع). */
    fun looksLikeQuestion(note: String): Boolean {
        val t = norm(note.trim())
        return t.contains('?') || t.contains('؟') || QUESTION_START.containsMatchIn(t)
    }

    /** يحفظ ملاحظة لا توقف العمل؛ عدة ملاحظات متتالية تُدمج بترتيبها. */
    fun inject(chatId: String, note: String) {
        if (chatId.isBlank() || note.isBlank()) return
        injected.merge(chatId, note.trim()) { old, added -> (old + "\n" + added).takeLast(4000) }
    }

    fun hasInjected(chatId: String): Boolean = chatId.isNotBlank() && injected.containsKey(chatId)

    /** يستهلك الملاحظات المحفوظة مرة واحدة. */
    fun takeInjected(chatId: String): String? = if (chatId.isBlank()) null else injected.remove(chatId)

    /** النص الذي يُلحق بطلب الخطوة التالية للمزود: يقرأ الملاحظة ثم يتابع المهمة دون توقف. */
    fun envelope(note: String): String {
        val first = if (looksLikeQuestion(note)) {
            "هذا سؤال جانبي: أجب عنه في سطر أو سطرين في بداية ردّك التالي، ثم تابع المهمة في الرد نفسه."
        } else {
            "هذه ملاحظة أو تصحيح: خذها بالاعتبار؛ وإن غيّرت الاتجاه فعدّل الخطة ثم تابع."
        }
        return "[[ملاحظة من المستخدم أثناء العمل — لم يطلب الإيقاف]]\n«${note.trim()}»\n" +
            first + " لا تتوقف ولا تنتظر كلمة «أكمل»، ولا تُعد خطوات أنجزتها. " +
            "إن نفت الملاحظة خطوة معيّنة صراحة فلا تنفّذها، وإلا فأكمل المهمة من النقطة نفسها."
    }

    fun request(chatId: String, message: String) {
        queued[chatId] = (queued[chatId]?.let { "$it\n" }.orEmpty() + message).take(4000)
        requested[chatId] = true
    }

    /** يستهلك طلب التوقف مرة واحدة. */
    fun consume(chatId: String): Boolean = requested.remove(chatId) == true

    /** هل هناك طلب توقف معلّق؟ (فحص دون استهلاك، قبل تنفيذ أداة أو معالجة رد). */
    fun isPending(chatId: String): Boolean = chatId.isNotBlank() && requested[chatId] == true

    fun takeQueued(chatId: String): String? = queued.remove(chatId)

    fun hasQueued(chatId: String): Boolean = queued.containsKey(chatId)

    /** عند الإيقاف الصريح لا تبقى مقاطعة قديمة تُنفَّذ لاحقاً. */
    fun clear(chatId: String) {
        requested.remove(chatId)
        queued.remove(chatId)
        revoked.remove(chatId)
        injected.remove(chatId)
    }
}
