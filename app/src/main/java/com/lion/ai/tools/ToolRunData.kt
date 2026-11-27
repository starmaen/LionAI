package com.lion.ai.tools
import org.json.JSONObject

// أدوات قواعد البيانات وFirebase — انتُزعت من موزّع AiTools.run الأصلي كدالة امتدادية على الكائن نفسه
// للحفاظ على سلوك التنفيذ حرفياً (الوصول إلى نفس الدوال المساعدة عبر المستقبِل).
// تعيد null إذا لم يكن الاسم من أدواتها، فيكمل الموزّع الرئيسي بالتسلسل.

internal suspend fun AiTools.aiRunData(
    ctx: ToolContext,
    name: String,
    args: JSONObject
): String? = when (name) {
            "db_list" -> DatabaseTools.list(ctx.context).joinToString("\n") { "• $it" }.ifBlank { "لا توجد قواعد بيانات." }
            "db_schema" -> DatabaseTools.schema(ctx.context, req(args, "db"))
            "db_query" -> {
                // LION-DB-SPLIT-1: أداة قراءة خالصة — أي فعل كتابة يُوجّه صراحة إلى db_execute
                // (التي تخضع لبوابات الكتابة) بدل الاعتماد على حالة خاصة في isMutation.
                val sql = req(args, "sql")
                val verb = sql.trim().substringBefore(' ').lowercase()
                if (verb !in setOf("select", "pragma", "explain", "with")) {
                    throw IllegalArgumentException(
                        "db_query للقراءة فقط (SELECT/PRAGMA/EXPLAIN/WITH). لتنفيذ الكتابة استخدم أداة db_execute"
                    )
                }
                DatabaseTools.query(ctx.context, req(args, "db"), sql, int(args, "max_rows", 200))
            }
            "db_execute" -> {
                // أداة كتابة (write=true): تخضع تلقائياً لـ«السماح بالكتابة» ومنح الكتابة للمهمة
                // وبطاقات الخطر قبل وصولها هنا.
                val sql = req(args, "sql")
                DatabaseTools.query(ctx.context, req(args, "db"), sql, int(args, "max_rows", 200))
                    .ifBlank { "✅ نُفّذ الأمر دون صفوف نتيجة (أمر كتابة)." }
            }
            "db_import_json" -> DatabaseTools.importJson(
                ctx.context, req(args, "db"), req(args, "table"), req(args, "json"), args.optBoolean("replace", false)
            )
            "db_export_json" -> DatabaseTools.exportJson(ctx.context, req(args, "db"), req(args, "table"))
            "db_delete" -> {
                val ok = DatabaseTools.delete(ctx.context, req(args, "db"))
                if (ok) "✅ حُذفت قاعدة البيانات" else "لم توجد"
            }

            "firebase_status" -> FirebaseTools.status(ctx.prefs)
            "firestore_get" -> FirebaseTools.get(
                ctx.prefs,
                args.optString("project"),
                req(args, "path"),
                args.optString("token")
            )
            "firestore_query" -> FirebaseTools.query(
                ctx.prefs,
                args.optString("project"),
                req(args, "collection"),
                int(args, "limit", 20),
                args.optString("page_token"),
                args.optString("token")
            )
            "firestore_set" -> {
                if (!ctx.allowWrite) throw IllegalArgumentException("الكتابة معطّلة. فعّل «السماح بالكتابة» أولاً.")
                val data = runCatching { JSONObject(req(args, "data")) }.getOrElse {
                    args.optJSONObject("data") ?: throw IllegalArgumentException("مرّر data ككائن JSON")
                }
                FirebaseTools.set(
                    ctx.prefs,
                    args.optString("project"),
                    req(args, "path"),
                    data,
                    args.optBoolean("merge", true),
                    args.optString("token")
                )
            }
            "storage_list" -> FirebaseTools.storageList(
                ctx.prefs,
                args.optString("bucket"),
                args.optString("prefix"),
                int(args, "limit", 20),
                args.optString("token")
            )
            else -> null
        }
