package com.lion.ai.tools

import com.lion.ai.web.MediaPages
import org.json.JSONObject

/** أداة `media_web`: أي مزود عادي يولّد أو يعدّل عبر صفحة وسائط ربطها المستخدم. */
object MediaWeb {
    fun run(ctx: ToolContext, args: JSONObject): String {
        val prompt = args.optString("prompt").trim()
        require(prompt.isNotEmpty()) { "حدّد prompt: وصف المطلوب" }
        val site = args.optString("site").trim()
        val linked = MediaPages.linked(ctx.prefs, args.optString("kind").trim())
        val page = linked.firstOrNull {
            site.isBlank() || it.id == site || it.shortName.contains(site, ignoreCase = true)
        } ?: error(
            "لا توجد صفحة وسائط مفعّلة مطابقة. اطلب من المستخدم اختيار صفحة من «مزودات الوسائط» ← «مزود الوسائط»."
        )
        val path = args.optString("file").trim()
        val files = if (path.isEmpty()) emptyList() else MediaPages.uploads(ctx.context, null, listOf(path))
        return MediaPages.run(ctx.prefs, page.id, prompt, files) +
            "\n(الصق أسطر العرض أعلاه كما هي في ردك ليراها المستخدم.)"
    }
}
