package com.lion.ai.tools

import com.lion.ai.data.DependencyAudit
import com.lion.ai.web.DocsLookup
import com.lion.ai.web.ResearchKit
import org.json.JSONObject

// أدوات التوثيق والحزم والبحث المعمّق — تُوزَّع بالنمط نفسه لـ ToolRunConnectors.
// تعيد null إذا لم تكن من أدواتها، فيكمل الموزّع الرئيسي بالتسلسل.

internal suspend fun AiTools.aiRunWebDocs(
    ctx: ToolContext,
    name: String,
    args: JSONObject
): String? = when (name) {
    "docs_lookup" -> DocsLookup.lookup(
        ctx.context,
        req(args, "query"),
        args.optString("url"),
        int(args, "max_chars", 6_000)
    )
    "package_info" -> DocsLookup.packageInfo(req(args, "ecosystem"), req(args, "name"))
        "web_research" -> DocsLookup.research(
        req(args, "query"),
        int(args, "pages", 3),
        int(args, "max_chars", 3_000)
    )
    "research_search" -> ResearchKit.search(
        req(args, "query"),
        args.optString("source", "auto"),
        int(args, "limit", 5),
        args.optString("lang")
    )
    "dependency_audit" -> DependencyAudit.audit(
        ctx.context,
        args.optString("path"),
        args.optBoolean("online", true),
        int(args, "max_files", 5_000)
    )
    else -> null
}
