package com.lion.ai.agent

/**
 * توجيه الطلب إلى أصله قبل فتح دورة الأدوات: أمر تنفيذ لحظي أم مهمة تطوير (SDLC).
 *
 * المشكلة التي يحلها: الوكيل كان يضع خطة عمل وبنوداً (استنساخ، فرع، PR، بناء) حتى لطلب
 * «نفّذ curl» أو «شغّل سكربت جاهز»، لأن بوابتي الخطة تعتبران كل أداة كتابة (وshell_exec
 * مصنّفة write=true) تعديلاً مشروعياً يستوجب todo_write، ولأن مُقترح الخطة يولّد سير عمل
 * Git كاملاً عند مجرد ذكر كلمة مثل «مستودع» أو «بناء».
 *
 * القاعدة العلمية للفصل:
 *  - أمر تنفيذ (طرفية/شبكة/سكربت/API): تنفيذ مباشر بأداة shell_exec أو web_api،
 *    بلا خطة وبلا أي أداة Git أو كتابة ملفات.
 *  - مهمة تطوير (تعديل ملفات المشروع أو مستودع): أدوات الملفات/Git وفق خطة عند الحاجة.
 */
internal object ExecRouting {

    /**
     * أدوات تنفيذ/عرض لحظية: عملها لا يعدّل ملفات المشروع أو المستودع،
     * فبوابة الخطة (todo_write) لا تحجبها — تظل خاضعة لبطاقات الخطر والإذن الاعتيادية.
     */
    val PLAN_EXEMPT_TOOLS = setOf(
        // التنفيذ والبناء اللحظي
        "shell_exec", "execute_command", "code_run", "termux_run", "termux_status", "shell_which",
        // الويب واستدعاءات HTTP (الجسور المحلية)
        "web_api", "web_search", "web_fetch", "web_images", "web_research",
        // الوسائط: بحث وعرض وتحويل وتوليد
        "media_present", "media_search", "media_fetch", "media_do", "media_convert",
        "media_extract_audio", "media_library", "media_capabilities",
        "image_generate", "image_edit", "image_read", "video_read", "video_trim",
        // بطاقة تسليم الملف للمستخدم (عرض لا تعديل)
        "file_present"
    )

    private const val P = "(?<![\\p{L}])(?:و|ف)?"

    /** فعل تنفيذ صريح (على النص المطبَّع: بلا تشكيل، أ/إ→ا). */
    private val EXEC_VERB = Regex(
        P + "(?:نفذ|انفذ|شغل|جرب|اضبط|طبق|مرر|run|exec|execute|curl|wget)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /** شكل أمر طرفية: كتلة كود، وسيط `$`، أو أمر معروف باسمه. */
    private val COMMAND_SHAPE = Regex(
        "```|" +
            "(?:^|[\\s(])\\$\\s|" +
            "(?<![\\p{L}])(?:curl|wget|ping|ls|ll|cat|echo|head|tail|grep|awk|sed|chmod|chown|df|du|top|ps|uname|uptime|" +
            "npm|npx|pnpm|yarn|pip|pip3|apt|apt-get|dpkg|pkg|termux|gradle|make|cmake|gcc|java|javac|python|node|deno|bun|" +
            "git|docker|ssh|scp|ffmpeg|yt-dlp|sudo|am|pm)(?![\\p{L}])|" +
            "(?<![\\p{L}])https?://\\S+",
        RegexOption.IGNORE_CASE
    )

    /** ذكر صريح للطرفية أو الجسر المحلي. */
    private val TERMINAL_MENTION = Regex(
        "طرفيه|تيرمكس|termux|سطر\\s*الاوامر|الصدفه|الشل|shell|terminal|الجسر|bridge",
        RegexOption.IGNORE_CASE
    )

    /** كتلة shell صريحة أو أمر يبدأ بـ`$` دون فعل تنفيذ صريح. */
    private val SHELL_BLOCK = Regex(
        "(?:^|\\n)```(?:sh|bash|shell|console|terminal)\\b|(?:^|\\n)\\s*\\$\\s+\\S+",
        RegexOption.IGNORE_CASE
    )

    /** نية سير عمل Git فعلي: رفع/دفع/كوميت/فرع/PR/دمج/استنساخ — أدق من مجرد ذكر «مستودع». */
    private val GIT_WORKFLOW = Regex(
        "(?i)(ارفع\\s+(?:ال)?(?:تعديلات|الملفات|الكود)|ادفع|رفع\\s+الى\\s+(?:ال)?(?:مستودع|ريبو|github)|" +
            "كوميت|commit|push|pull\\s*request|\\bPR\\b|بول\\s*ريكوست|ادمج|الدمج|merge\\b|استنسخ|clone\\b|" +
            "انشئ\\s*فرع|انشاء\\s*فرع|فرع\\s*عمل|فرع\\s*جديد|create\\s*(?:a\\s*)?(?:work\\s*)?branch|" +
            "github|غيت\\s?هاب|جيت\\s?هاب)"
    )

    /** هل الطلب أمر تنفيذ لحظي (طرفية/شبكة/سكربت/جسر محلي) لا مهمة تطوير؟ */
    fun isExecutionRequest(text: String): Boolean {
        val t = text.trim()
        if (t.length < 4) return false
        val n = TextNorm.forMatch(t)
        if (SHELL_BLOCK.containsMatchIn(t)) return true
        if (UserIntent.isCapabilityQuestion(t)) return false
        return EXEC_VERB.containsMatchIn(n) && (COMMAND_SHAPE.containsMatchIn(n) || TERMINAL_MENTION.containsMatchIn(n))
    }

    /** هل الطلب يريد سير عمل Git فعلي (رفع/فرع/PR/دمج/استنساخ)؟ يُستخدم لاقتراح خطة Git الصحيحة فقط. */
    fun wantsGitWorkflow(text: String): Boolean = GIT_WORKFLOW.containsMatchIn(text)

    /** قاعدة منع التأليف (Hallucination): تُحقن في سياق النموذج بعد أول فشل أداة في المهمة. */
    const val NO_FABRICATION =
        "⚠️ قاعدة ملزمة: فشلت أداة واحدة على الأقل في هذه المهمة (خطأ أو مهلة أو رمز HTTP مثل 400/500). " +
            "اعرض رسالة الخطأ كما وصلت نصاً للمستخدم، ويُمنع منعاً باتاً تأليف أي نتيجة أو افتراض نجاح لم يتحقق " +
            "بنتيجة أداة فعلية. لا تحاول الإصلاح عبر استنساخ مستودعات أو إنشاء فروع أو كتابة كود بديل إلا إذا طلب المستخدم ذلك صراحةً."
}
