package com.lion.ai.tools

/**
 * يحوّل رسالة خطأ MCP إلى تشخيص وخطوة تالية صريحة (على نمط GitHubErrorHint)،
 * فيعرف الوكيل والمستخدم سبب الفشل الفعلي بدل تكرار المحاولة نفسها.
 * يُلحق بنص الخطأ في نتيجة الأداة.
 */
object McpErrorHint {
    fun explain(message: String): String {
        val m = message.lowercase()
        return when {
            // محاولة إضافة خادم stdio كرابط مباشر
            "يجب أن يبدأ بـ http" in m || "must start with http" in m ->
                "خوادم الأوامر (stdio مثل npx) لا تعمل كرابط مباشر. إما أضف الخادم من الدليل البعيد (mcp_catalog)، " +
                    "أو شغّله عبر قسم «خوادم MCP المحلية» الذي يحوّله إلى HTTP بـ supergateway داخل Termux."
            // توكن مفقود أو مرفوض
            "http 401" in m || "unauthorized" in m ->
                "الخادم يطلب تفويضاً. إن كان يدعم OAuth فاضغط «فحص» في إعدادات الخوادم البعيدة وسيفتح التطبيق المتصفح تلقائياً لإكمال الدخول " +
                    "(يدعم الاكتشاف القياسي وPKCE والتسجيل الديناميكي). وإن كان توكناً ثابتاً فأعد mcp_add_server مع حقل token " +
                    "(لـ GitHub: توكن بنطاق repo). تأكد أيضاً أن الخادم البعيد يستخدم https:// لا http://."
            "http 403" in m || "forbidden" in m ->
                "رفض الخادم المصادقة. الخوادم مثل github تتطلب Personal Access Token: أعد mcp_add_server مع حقل token " +
                    "(لـ GitHub: توكن بنطاق repo). تأكد أيضاً أن الخادم البعيد يستخدم https:// لا http://."
            // نقطة نهاية خاطئة
            "http 404" in m || "not found" in m ->
                "الرابط غير موجود على هذا المضيف. أغلب الخوادم البعيدة تستخدم مساراً محدداً — مثلاً نقطة نهاية GitHub الرسمية " +
                    "هي https://api.githubcopilot.com/mcp. تحقق من الرابط في mcp_catalog ثم أعد إضافة الخادم."
            // انتهاء مهلة
            "انتهت مهلة" in m || "timeout" in m ->
                "الخادم بطيء أو مشغول (أول تشغيل لخوادم npx قد يحتاج تنزيل الحزم). انتظر قليلاً ثم mcp_ping مرة واحدة قبل الاستسلام."
            // جلسة منتهية
            "انتهت جلسة" in m || "invalid session" in m || "انتهت الجلسة" in m ->
                "انتهت جلسة Streamable HTTP. يعاد إنشاؤها تلقائياً؛ إن تكرر الخطأ فأعد mcp_ping لإعادة التهيئة من الصفر."
            // الخادم لا يتحدث Streamable HTTP
            "لم أجد رد json-rpc" in m || "no matching json-rpc" in m || "رد فارغ" in m ->
                "الخادم لم يرد بـ JSON-RPC على Streamable HTTP. قد يكون خادم SSE قديماً أو خادم stdio. " +
                    "إن كان أمراً محلياً فاستخدم قسم «خوادم MCP المحلية» (supergateway)، وإن كان رابطاً فتأكد أنه خادم MCP حديث."
            // رفض JSON-RPC مع رمز
            "json-rpc" in m && ("3260" in m || "404" in m) ->
                "الطريقة غير مدعومة في هذا الخادم أو الإصدار متفاوت؛ راجع رسالة الخادم الحرفية قبل إعادة المحاولة."
            else -> ""
        }
    }

    /** يلحق التلميح بالنص فقط عند وجوده، ويساوي الطول حتى لا يتضخم رد الأداة. */
    fun decorate(message: String, limit: Int = 800): String {
        val hint = explain(message)
        val base = message.take(limit)
        return if (hint.isBlank()) base else "$base\n$hint"
    }
}
