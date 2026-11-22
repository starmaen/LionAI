package com.lion.ai

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

enum class ToolGroup(val id: String, val label: String, val icon: String) {
    GITHUB("github", "GitHub", "🐙"),
    WEB("web", "الويب", "🌐"),
    FILES("files", "الملفات", "📁"),
    DATABASE("database", "قواعد البيانات", "🗄️"),
    FIREBASE("firebase", "Firebase", "🔥"),
    CODE("code", "محلل الكود", "🔍"),
    UTIL("util", "أدوات مساعدة", "🧰"),
    CONNECTORS("connectors", "الموصلات", "🔌"),
    COMMS("comms", "الاتصالات", "💬"),
    SHELL("shell", "التنفيذ والبناء", "⚡"),
    QUALITY("quality", "بوابات الجودة", "✅"),
    CONTROL("control", "الحوكمة والمخطط", "🛡️"),
    MEMORY("memory", "الذاكرة ونقاط الاستئناف", "🧠"),
    MCP("mcp", "خوادم MCP", "🔗"),
    META("meta", "إدارة الأدوات", "🧭")
}

/**
 * مراحل دورة العمل: كل أداة تنتمي إلى وقتها ومكانها (استكشاف ← تعديل ← تحقق ← نشر).
 * تُرتَّب قائمة الأدوات في تعليمات المزود حسب المرحلة الحالية للمهمة،
 * فتراه الأدوات الأقرب لعمله الآن أولاً بدل 242 أداة بلا ترتيب منهجي.
 */
enum class ToolPhase(val label: String) {
    DISCOVERY("الاستكشاف والقراءة"),
    EDIT("التعديل والكتابة"),
    VERIFY("التحقق والفحص"),
    PUBLISH("النشر إلى GitHub"),
    SUPPORT("المرافق")
}

/**
 * [executed] = false: رُفضت الأداة قبل أي تنفيذ (وسائط ناقصة، إذن كتابة، حوكمة، أداة مجهولة) فلم يتغير شيء.
 * لا تُسجَّل عندئذٍ كعملية «غير مؤكدة»، وإلا طالب التطبيق بالتحقق من تعديل لم يحدث أصلاً.
 */
data class ToolResult(val name: String, val output: String, val ok: Boolean, val executed: Boolean = true)

data class ToolAuditEntry(
    val at: Long,
    val name: String,
    val ok: Boolean,
    val summary: String
)

/** سجل مختصر لآخر عمليات الأدوات لعرضه في شاشة أدوات المطوّر. */
object ToolAudit {
    private const val LIMIT = 60
    private val entries = ArrayDeque<ToolAuditEntry>()

    fun add(name: String, ok: Boolean, output: String) {
        synchronized(entries) {
            entries.addFirst(
                ToolAuditEntry(
                    System.currentTimeMillis(),
                    name,
                    ok,
                    output.replace(Regex("\\s+"), " ").trim().take(220)
                )
            )
            while (entries.size > LIMIT) entries.removeLast()
        }
    }

    fun recent(limit: Int = 20): List<ToolAuditEntry> = synchronized(entries) {
        entries.take(limit.coerceIn(1, LIMIT))
    }

    fun clear() = synchronized(entries) { entries.clear() }
}

class ToolContext(
    val context: Context,
    val prefs: SharedPreferences,
    val allowWrite: Boolean,
    val chatId: String = "",
    val mode: ChatMode = ChatMode.CODE,
    /** مزود الذكاء النشط وبياناته: تستخدمها أدوات الترجمة التي تحتاج نداء نموذجاً. */
    val provider: String = "",
    val model: String = "",
    val apiKey: String = "",
    val accountId: String = "",
    val writeAuthorized: Boolean = true
)

/** سجل الأدوات + بروتوكول استدعاء موحّد يعمل مع جميع مزودات API. */
object AiTools {
    private data class Def(
        val name: String,
        val group: ToolGroup,
        val signature: String,
        val description: String,
        val write: Boolean = false,
        val connector: String? = null
    )

    private val defs = listOf(
        // GitHub
        Def("github_whoami", ToolGroup.GITHUB, "{}", "حساب GitHub الحالي"),
        Def("github_list_repos", ToolGroup.GITHUB, """{"per_page":30}""", "مستودعات الحساب"),
        Def("github_get_repo", ToolGroup.GITHUB, """{"repo":"owner/name"}""", "بيانات مستودع"),
        Def("github_repo_overview", ToolGroup.GITHUB, """{"repo":"owner/name"}""", "نظرة شاملة: بيانات + لغات + README + شجرة + آخر commits"),
        Def("github_create_repo", ToolGroup.GITHUB, """{"name":"repo","description":"","private":true}""", "إنشاء مستودع جديد", true),
        Def("github_list_tree", ToolGroup.GITHUB, """{"repo":"owner/name","branch":"main","prefix":"app/src/test","count_suffix":"Test.kt","max_entries":300}""", "شجرة الملفات (prefix لتضييق المجلد، وcount_suffix يعيد عدداً محسوباً بدقة؛ لا تعدّ بنفسك)"),
        Def("github_list_dir", ToolGroup.GITHUB, """{"repo":"owner/name","path":"","branch":""}""", "محتويات مجلد"),
        Def("github_read_file", ToolGroup.GITHUB, """{"repo":"owner/name","path":"README.md","branch":"","start_line":1,"end_line":120}""", "قراءة ملف؛ مع start_line/end_line تُقرأ الأسطر المطلوبة فقط"),
        Def("github_latest_run", ToolGroup.GITHUB, """{"repo":"owner/name","branch":"","conclusion":"success"}""", "آخر عملية بناء بالحالة المطلوبة (success أو failure أو any) في استدعاء واحد مع رقمها ورابطها وcommit"),
        Def("github_write_file", ToolGroup.GITHUB, """{"repo":"owner/name","path":"file.txt","content":"...","message":"...","branch":""}""", "إنشاء أو تعديل ملف (commit)", true),
        Def("github_delete_file", ToolGroup.GITHUB, """{"repo":"owner/name","path":"file.txt","message":"...","branch":""}""", "حذف ملف", true),
        Def("github_list_branches", ToolGroup.GITHUB, """{"repo":"owner/name"}""", "الفروع"),
        Def("github_create_branch", ToolGroup.GITHUB, """{"repo":"owner/name","branch":"feature","from":"main"}""", "إنشاء فرع", true),
        Def("github_list_commits", ToolGroup.GITHUB, """{"repo":"owner/name","branch":"","path":""}""", "آخر التغييرات"),
        Def("github_list_issues", ToolGroup.GITHUB, """{"repo":"owner/name","state":"open"}""", "Issues"),
        Def("github_create_issue", ToolGroup.GITHUB, """{"repo":"owner/name","title":"...","body":"...","labels":["bug"]}""", "إنشاء Issue", true),
        Def("github_comment_issue", ToolGroup.GITHUB, """{"repo":"owner/name","number":1,"body":"..."}""", "تعليق على Issue/PR", true),
        Def("github_list_prs", ToolGroup.GITHUB, """{"repo":"owner/name","state":"open"}""", "Pull Requests"),
        Def("github_create_pr", ToolGroup.GITHUB, """{"repo":"owner/name","title":"...","head":"feature","base":"main","body":""}""", "إنشاء Pull Request", true),
        Def("github_search_repos", ToolGroup.GITHUB, """{"query":"kotlin android","per_page":10}""", "بحث المستودعات"),
        Def("github_search_code", ToolGroup.GITHUB, """{"query":"repo:owner/name keyword"}""", "بحث داخل الكود"),
        Def("github_workflow_runs", ToolGroup.GITHUB, """{"repo":"owner/name","per_page":10}""", "أحدث عمليات GitHub Actions"),
        Def("github_list_workflows", ToolGroup.GITHUB, """{"repo":"owner/name"}""", "ملفات workflows ومعرّفاتها"),
        Def("github_workflow_jobs", ToolGroup.GITHUB, """{"repo":"owner/name","run_id":123}""", "وظائف وخطوات عملية بناء"),
        Def("github_job_log", ToolGroup.GITHUB, """{"repo":"owner/name","job_id":456,"max_chars":12000}""", "سجل وظيفة بناء لمعرفة سبب الفشل"),
        Def("github_rerun", ToolGroup.GITHUB, """{"repo":"owner/name","run_id":123}""", "إعادة تشغيل عملية بناء", true),
        Def("github_cancel", ToolGroup.GITHUB, """{"repo":"owner/name","run_id":123}""", "إلغاء عملية بناء جارية", true),
        Def("github_dispatch", ToolGroup.GITHUB, """{"repo":"owner/name","workflow_id":123,"ref":"main","inputs":{}}""", "بدء workflow يدوياً (بناء الآن)", true),
        Def("github_list_artifacts", ToolGroup.GITHUB, """{"repo":"owner/name","run_id":123}""", "مخرجات البناء (APK وغيرها)"),
        Def("github_download_artifact", ToolGroup.GITHUB, """{"repo":"owner/name","artifact_id":123,"name":"LionAI.zip"}""", "تنزيل مخرج بناء إلى مساحة العمل", true),
        Def("github_clone", ToolGroup.GITHUB, """{"repo":"owner/name","ref":"main","target":"repos/owner/name"}""", "تنزيل المستودع كامل وفك ضغطه في مساحة العمل", true),
        Def("github_commit_files", ToolGroup.GITHUB, """{"repo":"owner/name","branch":"","message":"...","files":[{"path":"a.kt","content":"..."}],"delete":["old.txt"]}""", "commit واحد لعدة ملفات (تعديل/إنشاء/حذف). اترك branch فارغاً فيُستخدم فرع العمل النشط تلقائياً", true),
        Def("github_bootstrap_project", ToolGroup.GITHUB, """{"name":"my-app","description":"","private":true,"base":"main","branch":"feature/setup","files":[{"path":"README.md","content":"# ..."}],"gitignore":"Kotlin","license":"mit","open_pr":false}""", "إنشاء مشروع GitHub كامل: مستودع + ملفات أولية + فرع + Pull Request اختياري", true),
        Def("github_create_repo_from_template", ToolGroup.GITHUB, """{"template":"owner/template-repo","name":"my-app","description":"","private":true}""", "إنشاء مستودع من قالب GitHub جاهز", true),

        // Web
        Def("web_fetch", ToolGroup.WEB, """{"url":"https://...","links":true,"max_chars":12000}""", "جلب صفحة واستخراج النص والروابط والصور"),
        Def("web_search", ToolGroup.WEB, """{"query":"..."}""", "بحث ويب سريع بمصادر"),
        Def("web_api", ToolGroup.WEB, """{"url":"https://...","method":"GET","body":"","content_type":"application/json"}""", "استدعاء API وإرجاع JSON/نص"),
        Def("web_download", ToolGroup.WEB, """{"url":"https://...","name":"file.bin"}""", "تنزيل ملف إلى مساحة العمل"),

        // Files
        Def("file_list", ToolGroup.FILES, """{"path":""}""", "عرض ملفات مساحة العمل"),
        Def("file_search", ToolGroup.FILES, """{"query":"TODO","path":"","max_results":50}""", "بحث نصي في مساحة العمل (اسم/مسار/محتوى)"),
        Def("file_read", ToolGroup.FILES, """{"path":"src/Main.kt","start_line":1,"end_line":120}""", "قراءة ملف من مساحة العمل؛ الملف الكبير يُعرض على صفحات: التذييل يخبرك بآخر سطر عُرض فتابع بـ start_line التالي؛ max_chars لصفحة أكبر (حتى 60000)"),
        Def("repo_map", ToolGroup.FILES, """{"path":"","max_files":200,"max_chars":12000}""", "خريطة المشروع: الملفات مع تواقيع الأصناف والدوال فقط بلا أجسام؛ ابدأ بها ثم اقرأ نطاق أسطر محدداً"),
        Def("boot_info", ToolGroup.FILES, """{"path":"uploads/boot.img"}""", "تحليل ترويسة boot/recovery.img (إصدار، أحجام، cmdline)"),
        Def("boot_unpack", ToolGroup.FILES, """{"path":"uploads/boot.img","out_dir":"boot_unpacked"}""", "فك boot/recovery.img: kernel وramdisk (إلى مجلد) وdtb وheader.json", true),
        Def("boot_repack", ToolGroup.FILES, """{"dir":"boot_unpacked","target":"deliverables/boot-new.img"}""", "إعادة تركيب boot/recovery.img من مجلد الفك بعد التعديل (غير موقّعة)", true),
        Def("image_info", ToolGroup.FILES, """{"path":"uploads/photo.jpg"}""", "معلومات صورة أو PDF: الصيغة الحقيقية من المحتوى، الأبعاد، الحجم، اتجاه EXIF، الجهاز والتاريخ، وتحذير GPS"),
        Def("image_read", ToolGroup.FILES, """{"path":"uploads/screenshot.png","mode":"auto","question":"","more":[],"pages":"1","engine":"auto","max_chars":12000}""", "قراءة وتحليل صورة (أو صفحات PDF ممسوحة) بأي صيغة وإرجاعها كنص حتى لو كان مزودك لا يرى الصور: mode=auto|ocr|describe|ui|table|error؛ more=صور إضافية (حتى 6)؛ question لتركيز التحليل؛ engine=auto|vision|local"),
        Def("pdf_info", ToolGroup.FILES, """{"path":"uploads/a.pdf"}""", "عدد صفحات PDF وبياناته"),
        Def("pdf_read", ToolGroup.FILES, """{"path":"uploads/a.pdf","pages":"1-5","max_chars":12000}""", "قراءة نص PDF (كل الصفحات أو نطاق)"),
        Def("pdf_merge", ToolGroup.FILES, """{"paths":["uploads/a.pdf","uploads/b.pdf"],"target":"deliverables/merged.pdf"}""", "دمج عدة ملفات PDF في ملف واحد", true),
        Def("pdf_split", ToolGroup.FILES, """{"path":"uploads/a.pdf","pages":"1-3,7","target":"deliverables/part.pdf"}""", "استخراج صفحات محددة من PDF", true),
        Def("pdf_create", ToolGroup.FILES, """{"text":"...","target":"deliverables/doc.pdf"}""", "إنشاء PDF من نص (يدعم العربية)", true),
        Def("file_read_many", ToolGroup.FILES, """{"paths":["src/Main.kt","README.md"],"max_chars":6000}""", "قراءة عدة ملفات في طلب واحد"),
        Def("file_stat", ToolGroup.FILES, """{"path":"src"}""", "حجم/نوع/أسطر ملف أو إحصاء مجلد"),
        Def("file_write", ToolGroup.FILES, """{"path":"src/Main.kt","content":"..."}""", "إنشاء/تعديل ملف", true),
        Def("file_delete", ToolGroup.FILES, """{"path":"old.txt","recursive":false}""", "حذف ملف/مجلد", true),
        Def("file_mkdir", ToolGroup.FILES, """{"path":"src"}""", "إنشاء مجلد", true),
        Def("file_zip_list", ToolGroup.FILES, """{"path":"project.zip"}""", "محتويات أرشيف ZIP"),
        Def("file_zip_read", ToolGroup.FILES, """{"path":"project.zip","entry":"README.md"}""", "قراءة مدخل من ZIP"),
        Def("file_present", ToolGroup.FILES, """{"path":"dist/app.zip"}""", "تسليم ملف أو مجلد للمستخدم كبطاقة تنزيل في الشات (المجلد يُضغط ZIP تلقائياً). استدعِها بعد إنشاء أي ملف مطلوب"),
        Def("file_zip_create", ToolGroup.FILES, """{"target":"project.zip","sources":["src","README.md"]}""", "إنشاء ZIP", true),
        Def("file_unzip", ToolGroup.FILES, """{"path":"project.zip","target":"project","overwrite":false}""", "فك ضغط ZIP داخل مساحة العمل", true),
        Def("file_append", ToolGroup.FILES, """{"path":"notes.txt","content":"..."}""", "إضافة نص إلى نهاية ملف", true),
        Def("file_move", ToolGroup.FILES, """{"from":"old.txt","to":"new.txt","overwrite":false}""", "نقل/إعادة تسمية ملف أو مجلد", true),
        Def("file_copy", ToolGroup.FILES, """{"from":"a.kt","to":"b.kt","overwrite":false}""", "نسخ ملف أو مجلد", true),
        Def("file_tree", ToolGroup.FILES, """{"path":"","max_files":300,"count_suffix":".kt"}""", "شجرة ملفات المشروع (count_suffix يعيد عدداً محسوباً بدقة؛ لا تعدّ بنفسك)", ),
        Def("file_checksum", ToolGroup.FILES, """{"path":"app.apk","algorithm":"sha256"}""", "بصمة MD5/SHA1/SHA256 لملف"),
        Def("file_verify", ToolGroup.FILES, """{"path":"","algorithm":"sha256","baseline":"integrity-baseline.json","max_files":5000}""", "فحص سلامة المشروع: بصمات كل الملفات، الفارغة، المكررة، والمقارنة بخط أساس"),
        Def("file_integrity_save", ToolGroup.FILES, """{"path":"","output":"integrity-baseline.json","algorithm":"sha256"}""", "حفظ خط أساس لبصمات ملفات المشروع للتحقق لاحقاً", true),
        Def("file_diff", ToolGroup.FILES, """{"first":"old.kt","second":"new.kt"}""", "مقارنة ملفين وإظهار الفروق"),
        Def("read_file", ToolGroup.FILES, """{"path":"src/Main.kt","max_chars":12000}""", "قراءة ملف من مساحة العمل (اسم متوافق مع OpenCode)"),
        Def("write_file", ToolGroup.FILES, """{"path":"src/Main.kt","content":"..."}""", "إنشاء/تعديل ملف داخل مساحة العمل", true),
        Def("list_dir", ToolGroup.FILES, """{"path":""}""", "استعراض محتويات مجلد في مساحة العمل"),

        // Database
        Def("db_list", ToolGroup.DATABASE, "{}", "قواعد SQLite الموجودة"),
        Def("db_schema", ToolGroup.DATABASE, """{"db":"app"}""", "مخطط الجداول"),
        Def("db_query", ToolGroup.DATABASE, """{"db":"app","sql":"SELECT * FROM t LIMIT 20"}""", "تنفيذ استعلام SQL"),
        Def("db_import_json", ToolGroup.DATABASE, """{"db":"app","table":"items","json":"[{\\"name\\":\\"A\\"}]","replace":false}""", "استيراد JSON إلى جدول", true),
        Def("db_export_json", ToolGroup.DATABASE, """{"db":"app","table":"items"}""", "تصدير جدول JSON"),
        Def("db_delete", ToolGroup.DATABASE, """{"db":"old"}""", "حذف قاعدة بيانات", true),

        // Firebase عبر REST (Firestore + Storage)
        Def("firebase_status", ToolGroup.FIREBASE, "{}", "حالة إعداد Firebase (Project/API key/Token) دون كشف الأسرار"),
        Def("firestore_get", ToolGroup.FIREBASE, """{"path":"users/uid"}""", "قراءة مستند Firestore"),
        Def("firestore_query", ToolGroup.FIREBASE, """{"collection":"users","limit":20,"page_token":""}""", "سرد مستندات مجموعة Firestore"),
        Def("firestore_set", ToolGroup.FIREBASE, """{"path":"users/uid","data":{"name":"A"},"merge":true}""", "كتابة/تحديث مستند Firestore", true),
        Def("storage_list", ToolGroup.FIREBASE, """{"bucket":"my-app.appspot.com","prefix":"","limit":20}""", "سرد ملفات Firebase Storage"),
        Def("secret_scan", ToolGroup.QUALITY, """{"path":""}""", "فحص مساحة العمل بحثاً عن مفاتيح/أسرار قبل الدفع"),
        Def("site_probe", ToolGroup.WEB, """{"url":"https://example.com"}""", "فحص موقع/API: الحالة والرؤوس الأمنية ومتطلبات المصادقة"),

        // Code
        Def("code_analyze", ToolGroup.CODE, """{"name":"Main.kt","code":"..."}""", "تحليل كود نصي: مقاييس/تعقيد/TODO/اعتماديات"),
        Def("code_analyze_file", ToolGroup.CODE, """{"path":"src/Main.kt"}""", "تحليل ملف من مساحة العمل"),
        Def("code_project_analyze", ToolGroup.CODE, """{"path":"","max_files":80}""", "تحليل مشروع كامل في مساحة العمل"),
        Def("code_patch", ToolGroup.CODE, """{"path":"Main.kt","find":"...","replace":"...","all":false}""", "تعديل دقيق: استبدال نص داخل ملف (مع نسخة احتياطية)", true),
        Def("code_review", ToolGroup.CODE, """{"path":"","max_files":30}""", "مراجعة آلية سريعة للمشروع واكتشاف المخاطر"),
        Def("code_translate", ToolGroup.CODE, """{"path":"Main.kt","text":"","name":"","to":"Kotlin","notes":""}""", "ترجمة ملف/كود إلى لغة أخرى عبر النموذج النشط (معاينة دون حفظ)"),
        Def("code_translate_save", ToolGroup.CODE, """{"path":"a.py","text":"","name":"","to":"Kotlin","out":"","notes":""}""", "ترجمة كود إلى لغة أخرى وحفظ الناتج داخل مساحة العمل", true),
        Def("dependency_audit", ToolGroup.CODE, """{"path":"","online":true,"max_files":5000}""", "تدقيق المكتبات: Gradle/Maven/npm/Python/Dart/Rust/Go + ثغرات OSV + تعارض الإصدارات"),
        Def("library_versions", ToolGroup.CODE, """{"path":"","name":"react","ecosystem":"npm","current_version":"18.0.0","max":12,"online":true}""", "أحدث إصدار وترخيص للمكتبات + مقارنة المثبّت (تقفّي الترقيات)"),
        Def("build_diagnose", ToolGroup.CODE, """{"repo":"owner/name","run_id":0,"file":"","text":""}""", "تشخيص فشل البناء: يجلب سجل آخر عملية فاشلة (أو run_id أو ملف سجل أو نص) ويستخرج المهمة والسبب والأخطاء ملف:سطر مع مقتطف الكود"),
        Def("code_doctor", ToolGroup.CODE, """{"path":"","online":false,"max_files":3000}""", "تقرير جاهزية شامل: بنية، صحة كود، اختبارات، سلسلة بناء، اعتماديات، وحكم نهائي"),

        // Utilities
        Def("util_json", ToolGroup.UTIL, """{"text":"{...}","indent":2}""", "تنسيق/التحقق من JSON"),
        Def("util_base64", ToolGroup.UTIL, """{"text":"...","mode":"encode|decode"}""", "Base64"),
        Def("util_hash", ToolGroup.UTIL, """{"text":"...","algorithm":"sha256|md5|sha1"}""", "تجزئة Hash"),
        Def("util_url", ToolGroup.UTIL, """{"text":"...","mode":"encode|decode"}""", "URL encode/decode"),
        Def("util_regex", ToolGroup.UTIL, """{"pattern":"\\\\d+","text":"...","ignore_case":false}""", "اختبار تعبير نمطي"),
        Def("util_uuid", ToolGroup.UTIL, "{}", "UUID جديد"),
        Def("util_timestamp", ToolGroup.UTIL, "{}", "الوقت الحالي Unix/ISO"),
        Def("util_jwt", ToolGroup.UTIL, """{"token":"..."}""", "فك JWT وقراءة الحقول والانتهاء (بدون تحقق)"),
        Def("util_cron", ToolGroup.UTIL, """{"cron":"0 9 * * *"}""", "شرح تعبير Cron وتوقع التنفيذ القادم"),
        Def("util_diff", ToolGroup.UTIL, """{"first":"...","second":"..."}""", "مقارنة نصين وإظهار الفروق"),
        Def("util_csv", ToolGroup.UTIL, """{"text":"a,b\n1,2","query":"SELECT * LIMIT 10"}""", "تحليل CSV واستعلام بسيط"),
        Def("util_slug", ToolGroup.UTIL, """{"text":"..."}""", "إنشاء slug آمن من نص"),
        Def("util_color", ToolGroup.UTIL, """{"color":"#FFB800"}""", "تحويل لون HEX إلى RGB/HSL"),
        Def("util_regex_replace", ToolGroup.UTIL, """{"pattern":"\\d+","text":"a1b2","replacement":"#","ignore_case":false}""", "استبدال بتعبير نمطي"),

        // Connectors
        Def("connectors_status", ToolGroup.CONNECTORS, "{}", "حالة الموصلات والحسابات المربوطة"),
        Def("connectors_test", ToolGroup.CONNECTORS, "{}", "اختبار فعلي لصلاحية كل الموصلات المربوطة"),
        Def("drive_search", ToolGroup.CONNECTORS, """{"query":"تقرير","max":10}""", "بحث في ملفات Google Drive", connector = "google_drive"),
        Def("drive_open", ToolGroup.CONNECTORS, """{"url_or_id":"https://drive.google.com/drive/folders/...","max_chars":12000}""", "فتح رابط/معرّف ملف أو مجلد Drive وعرض محتواه", connector = "google_drive"),
        Def("drive_list", ToolGroup.CONNECTORS, """{"max":50,"folder_id":""}""", "أحدث ملفات Drive أو محتويات مجلد", connector = "google_drive"),
        Def("drive_read", ToolGroup.CONNECTORS, """{"file_id":"...","max_chars":12000}""", "قراءة محتوى ملف نصي من Drive", connector = "google_drive"),
        Def("drive_download", ToolGroup.CONNECTORS, """{"file_id":"...","name":"file.pdf"}""", "تنزيل ملف من Drive إلى مساحة العمل", true, "google_drive"),
        Def("drive_upload", ToolGroup.CONNECTORS, """{"name":"report.txt","path":"","content":"...","mime":"text/plain","folder_id":""}""", "رفع ملف/نص إلى Drive", true, "google_drive"),
        Def("drive_update", ToolGroup.CONNECTORS, """{"file_id":"...","content":"...","path":"","mime":"text/plain"}""", "تعديل محتوى ملف نصي موجود", true, "google_drive"),
        Def("drive_mkdir", ToolGroup.CONNECTORS, """{"name":"مجلد","folder_id":""}""", "إنشاء مجلد في Drive", true, "google_drive"),
        Def("drive_move", ToolGroup.CONNECTORS, """{"file_id":"...","folder_id":"...","name":""}""", "نقل ملف إلى مجلد آخر", true, "google_drive"),
        Def("drive_rename", ToolGroup.CONNECTORS, """{"file_id":"...","name":"الاسم الجديد"}""", "إعادة تسمية ملف", true, "google_drive"),
        Def("drive_copy", ToolGroup.CONNECTORS, """{"file_id":"...","name":"نسخة","folder_id":""}""", "نسخ ملف", true, "google_drive"),
        Def("drive_trash", ToolGroup.CONNECTORS, """{"file_id":"...","permanent":false}""", "نقل ملف إلى السلة أو حذفه نهائياً", true, "google_drive"),
        Def("drive_meta", ToolGroup.CONNECTORS, """{"file_id":"..."}""", "بيانات ملف Drive والمالك والصلاحيات", connector = "google_drive"),
        Def("gmail_search", ToolGroup.CONNECTORS, """{"query":"from:someone","max":10}""", "بحث في Gmail", connector = "gmail"),
        Def("gmail_read", ToolGroup.CONNECTORS, """{"message_id":"...","max_chars":12000}""", "قراءة رسالة بريد كاملة مع قائمة المرفقات", connector = "gmail"),
        Def("gmail_send", ToolGroup.CONNECTORS, """{"to":"a@b.com","subject":"...","body":"...","cc":"","bcc":"","html":false,"from":"","attachments":["downloads/a.pdf"],"thread_id":"","in_reply_to":""}""", "إرسال بريد إلكتروني (يدعم المرفقات والرد على محادثة)", true, "gmail"),
        Def("gmail_draft", ToolGroup.CONNECTORS, """{"to":"a@b.com","subject":"...","body":"...","cc":"","bcc":"","html":false,"from":"","attachments":[]}""", "حفظ رسالة كمسودة بدل إرسالها", true, "gmail"),
        Def("gmail_labels", ToolGroup.CONNECTORS, "{}", "تسميات Gmail ومعرّفاتها", connector = "gmail"),
        Def("gmail_modify", ToolGroup.CONNECTORS, """{"message_id":"...","add":["UNREAD"],"remove":["INBOX"]}""", "تعديل تسميات رسالة (قراءة/أرشفة/نجمة)", true, "gmail"),
        Def("gmail_trash", ToolGroup.CONNECTORS, """{"message_id":"...","permanent":false}""", "نقل رسالة إلى المهملات أو حذفها نهائياً", true, "gmail"),
        Def("gmail_attachment", ToolGroup.CONNECTORS, """{"message_id":"...","attachment_id":"...","name":"file.pdf"}""", "تنزيل مرفق Gmail إلى مساحة العمل", true, "gmail"),
        Def("gmail_profile", ToolGroup.CONNECTORS, "{}", "بيانات حساب Gmail وإحصاءات الرسائل", connector = "gmail"),
        Def("calendar_list", ToolGroup.CONNECTORS, """{"days":7,"max":20,"calendar_id":"primary"}""", "المواعيد القادمة", connector = "google_calendar"),
        Def("calendar_calendars", ToolGroup.CONNECTORS, "{}", "قائمة التقاويم ومعرّفاتها", connector = "google_calendar"),
        Def("calendar_create", ToolGroup.CONNECTORS, """{"summary":"اجتماع","start":"2026-10-27T10:00:00+03:00","end":"","description":"","location":"","timezone":"Asia/Riyadh","attendees":["a@b.com"],"calendar_id":"primary"}""", "إنشاء موعد", true, "google_calendar"),
        Def("calendar_update", ToolGroup.CONNECTORS, """{"event_id":"...","summary":"","start":"","end":"","description":"","location":"","timezone":"","calendar_id":"primary"}""", "تعديل موعد موجود", true, "google_calendar"),
        Def("calendar_delete", ToolGroup.CONNECTORS, """{"event_id":"...","calendar_id":"primary"}""", "حذف موعد", true, "google_calendar"),
        Def("calendar_quick_add", ToolGroup.CONNECTORS, """{"text":"اجتماع غداً الساعة 10"}""", "إنشاء موعد بلغة طبيعية", true, "google_calendar"),
        Def("notion_search", ToolGroup.CONNECTORS, """{"query":"...","max":10}""", "بحث في Notion", connector = "notion"),
        Def("notion_read", ToolGroup.CONNECTORS, """{"page_id":"...","max_chars":12000}""", "قراءة صفحة Notion", connector = "notion"),
        Def("notion_create", ToolGroup.CONNECTORS, """{"parent_page":"...","title":"...","content":"..."}""", "إنشاء صفحة Notion", true, "notion"),
        Def("notion_append", ToolGroup.CONNECTORS, """{"page_id":"...","content":"..."}""", "إضافة محتوى إلى صفحة Notion", true, "notion"),
        Def("slack_channels", ToolGroup.CONNECTORS, """{"max":50}""", "قنوات Slack", connector = "slack"),
        Def("slack_post", ToolGroup.CONNECTORS, """{"channel":"general","text":"..."}""", "إرسال رسالة Slack", true, "slack"),
        Def("slack_history", ToolGroup.CONNECTORS, """{"channel":"general","max":20}""", "آخر رسائل قناة Slack", connector = "slack"),
        Def("connector_get", ToolGroup.CONNECTORS, """{"path":"/items"}""", "GET من خدمة REST المخصّصة", connector = "generic"),
        Def("connector_request", ToolGroup.CONNECTORS, """{"path":"/items","method":"POST","body":"{}"}""", "طلب GET/POST/PUT/PATCH إلى خدمة REST المخصّصة", true, "generic"),

        // Developer execution loop
        Def("github_push_workspace", ToolGroup.GITHUB, """{"repo":"owner/name","path":"repos/owner/name","branch":"","message":"...","delete_missing":false,"dry_run":true,"confirm_large":false}""", "رفع مجلد المستودع (لا جذر مساحة العمل) دفعة واحدة عبر مقارنة blob. أكثر من 30 ملفاً جديداً يحتاج confirm_large=true. استعمل dry_run أولاً. اترك branch فارغاً فيُستخدم فرع العمل النشط تلقائياً", true),
        Def("github_get_run", ToolGroup.GITHUB, """{"repo":"owner/name","run_id":0,"branch":""}""", "حالة عملية بناء واحدة (اترك run_id=0 لأحدث عملية على الفرع أو المستودع)"),
        Def("github_wait_run", ToolGroup.GITHUB, """{"repo":"owner/name","branch":"","run_id":0,"timeout_sec":420}""", "انتظار انتهاء أحدث بناء على فرع العمل النشط (اترك branch فارغاً) ثم إرجاع سجل الفشل تلقائياً"),
        Def("github_run_logs", ToolGroup.GITHUB, """{"repo":"owner/name","run_id":123,"max_chars":12000}""", "سجل وظائف عملية بناء كامل (للفشل والنجاح)"),
        Def("github_compare", ToolGroup.GITHUB, """{"repo":"owner/name","base":"main","head":"feature"}""", "مقارنة فرعين: commits والملفات والفروق"),
        Def("github_pr_files", ToolGroup.GITHUB, """{"repo":"owner/name","number":1}""", "ملفات PR وتغييراتها"),
        Def("github_merge_pr", ToolGroup.GITHUB, """{"repo":"owner/name","number":1,"method":"squash","commit_title":""}""", "دمج Pull Request", true),
        Def("github_review_pr", ToolGroup.GITHUB, """{"repo":"owner/name","number":1,"event":"APPROVE|REQUEST_CHANGES|COMMENT","body":"..."}""", "مراجعة PR واعتماده أو طلب تعديلات", true),
        Def("github_close_issue", ToolGroup.GITHUB, """{"repo":"owner/name","number":1}""", "إغلاق Issue", true),
        Def("github_get_pr", ToolGroup.GITHUB, """{"repo":"owner/name","number":1}""", "تفاصيل Pull Request: الحالة وقابلية الدمج والفروع وحجم التغيير"),
        Def("github_pr_checks", ToolGroup.GITHUB, """{"repo":"owner/name","number":0,"ref":""}""", "فحوص CI لـPR (number) أو لفرع/SHA (ref): نجح/فشل/قيد التنفيذ لكل فحص"),
        Def("github_get_commit", ToolGroup.GITHUB, """{"repo":"owner/name","ref":"sha-or-branch"}""", "كوميت واحد بملفاته وإحصاءاته"),
        Def("github_list_comments", ToolGroup.GITHUB, """{"repo":"owner/name","number":1}""", "تعليقات Issue أو Pull Request"),
        Def("github_list_releases", ToolGroup.GITHUB, """{"repo":"owner/name"}""", "إصدارات المستودع (Releases)"),
        Def("github_rerun_failed", ToolGroup.GITHUB, """{"repo":"owner/name","run_id":0,"branch":""}""", "إعادة تشغيل المهام الفاشلة فقط (run_id=0: أحدث عملية فاشلة)", true),
        Def("github_update_pr", ToolGroup.GITHUB, """{"repo":"owner/name","number":1,"title":"","body":"","state":"open|closed","base":""}""", "تعديل PR: عنوان/وصف/إغلاق/إعادة فتح/فرع أساسي (الحقول الفارغة لا تتغير)", true),
        Def("github_update_issue", ToolGroup.GITHUB, """{"repo":"owner/name","number":1,"title":"","body":"","state":"open|closed","labels":[],"assignees":[]}""", "تعديل Issue: عنوان/وصف/حالة/وسوم/مسندون (الحقول الفارغة لا تتغير)", true),
        Def("github_cleanup_runs", ToolGroup.GITHUB, """{"repo":"owner/name","keep":20,"older_than_days":14,"dry_run":true}""", "صيانة: حذف عمليات البناء المكتملة القديمة (معاينة افتراضياً؛ dry_run=false للتنفيذ)", true),
        Def("github_list_tags", ToolGroup.GITHUB, """{"repo":"owner/name"}""", "وسوم الإصدارات"),
        Def("github_create_tag", ToolGroup.GITHUB, """{"repo":"owner/name","name":"v1.0.0","from":"main"}""", "إنشاء وسم إصدار", true),
        Def("github_create_release", ToolGroup.GITHUB, """{"repo":"owner/name","tag":"v1.0.0","name":"","body":"","draft":false,"prerelease":false}""", "إنشاء Release", true),
        Def("github_delete_branch", ToolGroup.GITHUB, """{"repo":"owner/name","branch":"feature"}""", "حذف فرع واحد (لا يحذف الفرع الافتراضي عادةً)", true),
        Def(
            "github_delete_branches",
            ToolGroup.GITHUB,
            """{"repo":"owner/name","branches":["feature/x","tmp/y"],"prefix":"feature/","pattern":"^tmp-.*","keep":["dev"],"dry_run":false}""",
            "حذف فروع مجمّعة دفعة واحدة: بأسماء صريحة (branches) أو ببادئة (prefix) أو نمط (pattern)، مع استثناء الفرع الافتراضي والمستثنى في keep تلقائياً",
            true
        ),

        // Files: precise patch
        Def("file_edit", ToolGroup.FILES, """{"path":"src/Main.kt","old":"النص الحالي حرفياً","new":"النص الجديد","replace_all":false}""", "تعديل ملف باستبدال نصي (الأوثق والأسهل؛ فضّله على file_apply_patch)", true),
    Def("file_apply_patch", ToolGroup.FILES, """{"path":"src/Main.kt","patch":"@@ -1,2 +1,2 @@\n ...","backup":true}""", "تطبيق unified diff بدقة ورفض عدم التطابق", true),

        // Meta / tool discovery
        Def("tools_schema", ToolGroup.META, """{"group":"github|web|files|database|firebase|code|util|connectors|comms|shell|quality|control|memory|mcp|meta"}""", "تحميل مخطط أدوات مجموعة لم تظهر في السياق"),
        Def("tools_request_access", ToolGroup.META, """{"resource":"github|files|shell|connector|android permission","reason":"سبب الحاجة للوصول"}""", "طلب الوصول عبر بطاقة القرار؛ لا يمنح صلاحيات تلقائياً"),
        Def("tools_groups", ToolGroup.META, "{}", "حالة مجموعات الأدوات والموصلات والصلاحيات"),
        Def("todo_write", ToolGroup.META, """{"items":[{"text":"الخطوة","status":"pending|in_progress|done"}]}""", "كتابة/تحديث خطة المهام (قائمة خطوات بحالاتها) لتتبّع التقدّم في المهام الطويلة؛ تستبدل الخطة السابقة كاملة"),

        // Telegram Bot API
        Def("telegram_status", ToolGroup.COMMS, "{}", "بيانات البوت وقدراته", connector = "telegram"),
        Def("telegram_updates", ToolGroup.COMMS, """{"offset":0,"limit":50}""", "أحدث تحديثات البوت (رسائل/أزرار) مع تحديث offset تلقائياً", connector = "telegram"),
        Def("telegram_send", ToolGroup.COMMS, """{"chat_id":"...","text":"...","parse_mode":"Markdown","reply_to":0,"thread_id":0}""", "إرسال رسالة Telegram", true, "telegram"),
        Def("telegram_send_media", ToolGroup.COMMS, """{"chat_id":"...","type":"photo","path":"downloads/a.jpg","url":"","caption":""}""", "إرسال صورة/ملف/فيديو/صوت من مساحة العمل أو رابط", true, "telegram"),
        Def("telegram_edit", ToolGroup.COMMS, """{"chat_id":"...","message_id":1,"text":"...","parse_mode":"Markdown"}""", "تعديل رسالة بوت", true, "telegram"),
        Def("telegram_delete", ToolGroup.COMMS, """{"chat_id":"...","message_id":1}""", "حذف رسالة", true, "telegram"),
        Def("telegram_forward", ToolGroup.COMMS, """{"chat_id":"...","from_chat_id":"...","message_id":1}""", "تحويل رسالة", true, "telegram"),
        Def("telegram_pin", ToolGroup.COMMS, """{"chat_id":"...","message_id":1,"notify":false}""", "تثبيت رسالة", true, "telegram"),
        Def("telegram_chat_info", ToolGroup.COMMS, """{"chat_id":"..."}""", "بيانات محادثة/قناة/مجموعة", connector = "telegram"),
        Def("telegram_members", ToolGroup.COMMS, """{"chat_id":"..."}""", "مشرفو المجموعة/القناة", connector = "telegram"),
        Def("telegram_file_download", ToolGroup.COMMS, """{"file_id":"...","name":"file.bin"}""", "تنزيل ملف أرسله البوت إلى مساحة العمل", true, "telegram"),
        Def("telegram_webhook_set", ToolGroup.COMMS, """{"url":"https://...","secret":""}""", "ضبط Webhook للبوت", true, "telegram"),
        Def("telegram_webhook_delete", ToolGroup.COMMS, "{}", "حذف Webhook (لتفعيل polling)", true, "telegram"),
        Def("telegram_webhook_info", ToolGroup.COMMS, "{}", "حالة Webhook", connector = "telegram"),
        Def("telegram_poll", ToolGroup.COMMS, """{"chat_id":"...","question":"...","options":["أ","ب"]}""", "إرسال استطلاع", true, "telegram"),
        Def("telegram_commands", ToolGroup.COMMS, """{"commands":["start:ابدأ","help:مساعدة"]}""", "ضبط أوامر البوت", true, "telegram"),
        Def("telegram_invite", ToolGroup.COMMS, """{"chat_id":"...","name":"","member_limit":0}""", "إنشاء رابط دعوة", true, "telegram"),
        Def("telegram_admin", ToolGroup.COMMS, """{"chat_id":"...","user_id":123,"action":"ban|unban|promote"}""", "إدارة عضو (حظر/رفع حظر/ترقية)", true, "telegram"),

        // WhatsApp Business Cloud API
        Def("whatsapp_status", ToolGroup.COMMS, "{}", "بيانات رقم WhatsApp Business وجودته", connector = "whatsapp"),
        Def("whatsapp_send", ToolGroup.COMMS, """{"to":"9665...","text":"...","preview_url":false}""", "إرسال رسالة نصية WhatsApp Business", true, "whatsapp"),
        Def("whatsapp_template", ToolGroup.COMMS, """{"to":"9665...","name":"hello_world","language":"ar","components":[]}""", "إرسال قالب معتمد", true, "whatsapp"),
        Def("whatsapp_media", ToolGroup.COMMS, """{"to":"9665...","type":"image","link":"","path":"downloads/a.jpg","caption":""}""", "إرسال وسائط (رابط أو ملف)", true, "whatsapp"),
        Def("whatsapp_mark_read", ToolGroup.COMMS, """{"message_id":"wamid..."}""", "تعليم رسالة كمقروءة", true, "whatsapp"),
        Def("whatsapp_templates", ToolGroup.COMMS, """{"waba_id":"..."}""", "قوالب WhatsApp Business", connector = "whatsapp"),
        Def("whatsapp_profile", ToolGroup.COMMS, "{}", "ملف نشاط WhatsApp Business", connector = "whatsapp"),
        Def("whatsapp_numbers", ToolGroup.COMMS, """{"waba_id":"..."}""", "أرقام WABA", connector = "whatsapp"),
        Def("whatsapp_download", ToolGroup.COMMS, """{"media_id":"...","name":"file.bin"}""", "تنزيل وسائط WhatsApp إلى مساحة العمل", true, "whatsapp"),

        // On-device notification bridge (WhatsApp/Telegram personal accounts)
        Def("notifications_status", ToolGroup.COMMS, "{}", "حالة صلاحية الإشعارات وعدد الرسائل المحفوظة"),
        Def("notifications_list", ToolGroup.COMMS, """{"app":"whatsapp|telegram|","query":"","since_minutes":1440,"limit":50}""", "قراءة إشعارات WhatsApp/Telegram المحفوظة محلياً"),
        Def("notifications_chats", ToolGroup.COMMS, """{"since_minutes":1440}""", "ملخص المحادثات من الإشعارات"),
        Def("notifications_reply", ToolGroup.COMMS, """{"key":"...","text":"..."}""", "رد مباشر على إشعار نشط (RemoteInput)", true),
        Def("notifications_dismiss", ToolGroup.COMMS, """{"key":"..."}""", "إغلاق إشعار", true),
        Def("notifications_clear", ToolGroup.COMMS, "{}", "مسح سجل الإشعارات المحلي", true),

        // Control plane: Manifest + DAG + gates
        Def("manifest_create", ToolGroup.CONTROL, """{"project":"my-app","root":"","entry_points":["app/src/main/java/.../MainActivity.kt"],"files":[{"path":"README.md","purpose":"...","contract":"..."}],"tasks":[{"id":"t1","role":"implementer","title":"...","depends_on":[],"files":["..."]}]}""", "إنشاء Manifest إجباري: شجرة ملفات وعقود ومهام DAG (لا كتابة كود قبله)", true),
        Def("manifest_read", ToolGroup.CONTROL, "{}", "قراءة Manifest المحادثة الحالية"),
        Def("manifest_update", ToolGroup.CONTROL, """{"path":"src/Main.kt","status":"written","purpose":"","contract":""}""", "تحديث حالة ملف في Manifest", true),
        Def("manifest_validate", ToolGroup.CONTROL, """{"root":""}""", "فحص بنيوي قبل الاعتماد، وبوابة كاملة بعده"),
        Def("gate_run", ToolGroup.QUALITY, """{"root":""}""", "بوابة الجودة الميكانيكية: Manifest + ملفات + lint + Root Reachability + HMAC"),
        Def("root_reachability", ToolGroup.QUALITY, """{"root":""}""", "فحص وصول كل ملف مصدري إلى نقطة دخول وكشف الملفات اليتيمة"),
        Def("gate_sign_tests", ToolGroup.QUALITY, """{"root":""}""", "توقيع ملفات الاختبار الحالية بـ HMAC-SHA256", true),
        Def("gate_verify_tests", ToolGroup.QUALITY, """{"root":""}""", "التحقق من عدم العبث بملفات الاختبار الموقّعة"),
        Def("task_resolve_uncertain", ToolGroup.QUALITY, """{"path":""}""", "بعد قراءة الحالة الفعلية: يُحسم التعديل السابق غير المؤكد فلا يمنع الاكتمال", true),
        Def("pipeline_start", ToolGroup.CONTROL, """{"project":"my-app","root":""}""", "بدء دورة DAG: تخطيط ← Manifest ← تنفيذ ← بوابة ← مراجعة ← QA ← بناء", true),
        Def("pipeline_status", ToolGroup.CONTROL, "{}", "حالة دورة التطوير الحالية والمرحلة التالية"),
        Def("pipeline_approve", ToolGroup.CONTROL, "{}", "اعتماد Manifest بعد التحقق البنيوي والانتقال للتنفيذ", true),
        Def("pipeline_advance", ToolGroup.CONTROL, """{"note":""}""", "الانتقال للمرحلة التالية مع فحص البوابة عند اللزوم", true),
        Def("pipeline_reset", ToolGroup.CONTROL, "{}", "إعادة ضبط دورة التطوير لهذه المحادثة", true),

        // Persistent checkpoints and long-term memory
        Def("checkpoint_save", ToolGroup.MEMORY, """{"note":""}""", "حفظ نقطة استئناف دائمة بعد خطوة فرعية", true),
        Def("checkpoint_resume", ToolGroup.MEMORY, "{}", "استئناف آخر نقطة محفوظة لهذه المحادثة"),
        Def("checkpoint_list", ToolGroup.MEMORY, "{}", "قائمة نقاط الاستئناف المحفوظة"),
        Def("checkpoint_clear", ToolGroup.MEMORY, "{}", "حذف نقطة الاستئناف الحالية", true),
        Def("memory_save", ToolGroup.MEMORY, """{"project":"","title":"قرار معماري","body":"...","tags":["architecture"]}""", "حفظ قرار/درس معماري في الذاكرة طويلة المدى", true),
        Def("memory_search", ToolGroup.MEMORY, """{"query":"...","limit":10}""", "البحث في قرارات المشاريع السابقة"),
        Def("memory_list", ToolGroup.MEMORY, """{"limit":20}""", "أحدث قرارات الذاكرة طويلة المدى"),
        Def("memory_delete", ToolGroup.MEMORY, """{"id":""}""", "حذف قرار من الذاكرة", true),

        // Shell / Android build
        Def("shell_exec", ToolGroup.SHELL, """{"command":"git status","cwd":"","timeout_sec":120}""", "تنفيذ أمر مسموح داخل مساحة العمل مع مهلة وسقف مخرجات", true),
        Def("execute_command", ToolGroup.SHELL, """{"command":"node --version","cwd":"","timeout_sec":30}""", "تنفيذ أمر داخل Alpine/مساحة العمل بمهلة قصوى 30 ثانية", true),
        Def("code_run", ToolGroup.SHELL, """{"language":"javascript","code":"console.log('ok')","timeout_sec":30}""", "تشغيل JavaScript/TypeScript أو Shell أو SQL وإرجاع stdout/stderr", true),
        Def("shell_which", ToolGroup.SHELL, """{"name":"git"}""", "التحقق من وجود أداة على الجهاز"),
        Def("toolchain_status", ToolGroup.SHELL, "{}", "حالة الحزم الأساسية (git/java/gradle/node/python/jq...) على الجهاز/الخادم"),
        Def("lion_engine", ToolGroup.SHELL, """{"action":"status|models|install|download|start|stop|test"}""", "محرّك Lion-1 المدمج داخل جهاز المستخدم (llama.cpp + GGUF): الحالة، النماذج، التثبيت، تنزيل النموذج، التشغيل/الإيقاف، واختبار فعلي. يعمل بلا مزوّد خلفي."),
        Def("toolchain_install", ToolGroup.SHELL, """{"package":"git"}""", "تثبيت أداة تطوير من قائمة بيضاء عبر pkg/apt، أو من الإنترنت اختيارياً بصيغة pip:ruff أو npm:typescript", true),
        Def("android_build", ToolGroup.SHELL, """{"root":"","task":":app:assembleDebug","timeout_sec":600}""", "بناء Gradle محلي وأخطاء محللة file:line (يتطلب JDK/SDK)", true),
        Def("android_install_run", ToolGroup.SHELL, """{"apk":"downloads/app.apk","package_name":"com.example.app","activity":".MainActivity"}""", "تثبيت APK وتشغيله عبر adb", true),
        Def("android_logcat", ToolGroup.SHELL, """{"filter":"","lines":300}""", "قراءة logcat مفلتر"),

        // MCP servers
        Def("tools_catalog", ToolGroup.META, "{}", "جرد كل الأدوات وحالتها: متاح/يحتاج ربط/يحتاج كتابة/يحتاج تثبيت"),
        Def("mcp_servers", ToolGroup.MCP, "{}", "خوادم MCP المضافة وحالتها"),
        Def("mcp_add_server", ToolGroup.MCP, """{"id":"files","name":"Filesystem MCP","url":"http://127.0.0.1:3001/mcp","token":"","enabled":true}""", "إضافة خادم MCP عبر Streamable HTTP", true),
        Def("mcp_remove_server", ToolGroup.MCP, """{"id":"files"}""", "حذف خادم MCP", true),
        Def("mcp_list_tools", ToolGroup.MCP, """{"server":"files"}""", "سرد أدوات خادم MCP"),
        Def("mcp_call", ToolGroup.MCP, """{"server":"files","tool":"read_file","args":{"path":"README.md"}}""", "استدعاء أداة من خادم MCP", true),
        Def("mcp_ping", ToolGroup.MCP, """{"server":"files"}""", "اختبار اتصال خادم MCP")
    )

    private val byName = defs.associateBy { it.name }

    // ---- تصنيف الأدوات حسب مرحلة دورة العمل (وقت كل أداة ومكانها) ----

    /** النشر والدفع: أدوات تُغيّر ما يعرفه الآخرون على GitHub. */
    private val PUBLISH_NAMES = setOf(
        "github_write_file", "github_delete_file", "github_commit_files", "github_push_workspace",
        "github_create_branch", "github_create_pr", "github_merge_pr", "github_delete_branch",
        "github_delete_branches", "github_dispatch", "github_pull"
    )

    /** التحقق: فحص الجودة والبناء وقراءة نتيجة CI. */
    private val VERIFY_NAMES = setOf(
        "code_doctor", "gate_run", "build_diagnose", "file_diff", "android_build",
        "code_run", "github_wait_run", "github_get_run", "github_run_logs", "github_pr_checks"
    )

    /** الاستكشاف: قراءة الواقع قبل البناء عليه. */
    private val DISCOVERY_NAMES = setOf(
        "tools_schema", "tools_groups", "todo_write", "todo_read",
        "file_read", "read_file", "file_read_many", "file_tree", "file_list", "list_dir",
        "file_search", "repo_map", "code_analyze_file",
        "github_repo_overview", "github_list_tree", "github_read_file", "github_list_dir",
        "github_search_code", "github_clone"
    )

    /** مجموعات دورة تطوير الكود: أدوات الكتابة فيها تُعدّ تعديلاً؛ كتابة الاتصالات/الموصلات مرافقة لا تنقل المرحلة. */
    private val DEV_PHASE_GROUPS = setOf(ToolGroup.FILES, ToolGroup.SHELL, ToolGroup.CODE, ToolGroup.QUALITY, ToolGroup.CONTROL, ToolGroup.UTIL)

    /** مرحلة الأداة: النشر ← التحقق ← الاستكشاف، ثم أداة كتابة في دورة الكود = تعديل، والباقي مرافق. */
    fun phaseOf(name: String): ToolPhase {
        if (name in PUBLISH_NAMES) return ToolPhase.PUBLISH
        if (name in VERIFY_NAMES) return ToolPhase.VERIFY
        if (name in DISCOVERY_NAMES) return ToolPhase.DISCOVERY
        val def = byName[name]
        if (def?.write == true && def.group in DEV_PHASE_GROUPS) return ToolPhase.EDIT
        return ToolPhase.SUPPORT
    }

    fun token(prefs: SharedPreferences): String =
        (prefs.getString("github_token", "") ?: "").trim()

    fun githubReady(prefs: SharedPreferences): Boolean = token(prefs).isNotBlank()

    fun agentEnabled(prefs: SharedPreferences): Boolean = prefs.getBoolean("agent_tools", true)

    fun allowWrite(prefs: SharedPreferences): Boolean = prefs.getBoolean("agent_write", true)

    fun groupsFor(text: String, prefs: SharedPreferences): Set<ToolGroup> {
        if (!agentEnabled(prefs)) return emptySet()
        val t = TextNorm.forMatch(text)
        val groups = mutableSetOf<ToolGroup>()
        val github = Regex(
            "(github|\\bgit\\b|\\brepo\\b|\\brepository\\b|pull request|\\bpr\\b|issue|commit|branch|workflow|actions|readme|" +
                "merge|release|tag|compare|diff|log|" +
                "مستودع|مستودعات|ريبو|فرع|فروع|كوميت|بلاغ|بلاغات|طلب سحب|سحب|دفع|ارفع|رفع|دمج|إصدار|اصدار|وسم|" +
                "شجرة الملفات|ملفات المشروع|جيت هاب|غيث هاب|github|workflows|بناء التطبيق|سجل البناء|" +
                "إعادة البناء|اعادة البناء|rerun|dispatch|artifacts|مخرجات البناء|apk|فشل البناء|أصلح البناء|اصلح البناء)"
        )
        if (github.containsMatchIn(t) && githubReady(prefs)) groups.add(ToolGroup.GITHUB)
        val web = Regex(
            "(https?://|www\\.|\\burl\\b|\\bapi\\b|fetch|web|website|" +
                "رابط|روابط|موقع|صفحة|صفحه|ويب|انترنت|إنترنت|جلب|اجلب|أجلب|حمّل|حمل|نزّل|تنزيل|استخرج|مقتطف|بحث ويب)"
        )
        if (web.containsMatchIn(t)) groups.add(ToolGroup.WEB)
        val files = Regex(
            "(\\.zip\\b|\\.csv\\b|\\.json\\b|\\.ya?ml\\b|\\.xml\\b|\\.txt\\b|\\.kt\\b|\\.java\\b|\\.py\\b|\\.js\\b|" +
                "ملف|ملفات|مجلد|مشروع|مساحة العمل|workspace|zip|ضغط|للتنزيل|للتحميل|pdf|docx|xlsx|أرشيف|ارشيف|csv|yaml|xml|احفظ|أحفظ|اكتب ملف|أنشئ ملف|انشئ ملف|اقرأ ملف|قراءة ملف|" +
                "ابحث في الملفات|ابحث في المشروع|بحث في الملفات|بحث في الكود|grep|فك الضغط|فك ضغط|استخرج الملفات|استخراج الملفات|" +
                "دمج|ادمج|merge|boot|recovery|ramdisk|بوت|ريكفري|\\.img\\b|شجرة|tree|انقل ملف|انسخ ملف|بصمة|checksum|diff|فرق بين ملفين|patch|تعديل ملف|احذف ملف)"
        )
        if (files.containsMatchIn(t)) groups.add(ToolGroup.FILES)
        val db = Regex("(sql|sqlite|database|قاعدة بيانات|قواعد بيانات|جدول بيانات|استعلام|جدول|قاعدة|db\\b)")
        if (db.containsMatchIn(t)) groups.add(ToolGroup.DATABASE)
        val code = Regex(
            "(\\.kt\\b|\\.java\\b|\\.py\\b|\\.js\\b|\\.ts\\b|\\.cpp\\b|\\.cs\\b|\\.go\\b|\\.rs\\b|code|" +
                "كود|برمج|برمجة|دالة|دوال|كلاس|class|تعقيد|complexity|todo|fixme|اعتماديات|dependencies|" +
                "تحليل الكود|حلل الكود|حلّل الكود|راجع الكود|مراجعة الكود|اصلح|أصلح|صحح|خطأ برمجي|bug|exception|" +
                "حلل المشروع|تحليل المشروع|راجع المشروع|مراجعة المشروع|افحص المشروع|فحص المشروع|" +
                "android|kotlin|python|javascript|typescript|flutter|gradle|تطبيق|تطبيقات|مشروع برمجي|تعديل التطبيق|تطوير)"
        )
        if (code.containsMatchIn(t)) groups.add(ToolGroup.CODE)
        val util = Regex(
            "(base64|hash|sha256|sha1|md5|uuid|timestamp|regex|تعبير نمطي|json|url encode|url decode|تنسيق نص|" +
                "jwt|cron|diff|قارن|مقارنة|csv|slug|لون|color|استبدال|regex replace)"
        )
        if (util.containsMatchIn(t)) groups.add(ToolGroup.UTIL)
        val connectors = Regex(
            "(google drive|drive|gmail|email|e-mail|mail|calendar|notion|slack|connector|webhook|" +
                "درايف|جوجل درايف|بريد|بريد إلكتروني|بريد الكتروني|ايميل|إيميل|جيميل|بريدي|رسائلي|" +
                "تقويم|مواعيد|calendar|اجتماع|نوشن|نوتيون|سلاك|موصل|موصلات|خدمة خارجية|تكامل|ربط حساب|" +
                "docs\\.google\\.com|drive\\.google\\.com|mail\\.google\\.com|calendar\\.google\\.com)"
        )
        if (connectors.containsMatchIn(t) || Connectors.extractDriveId(text) != null) {
            groups.add(ToolGroup.CONNECTORS)
        }
        val comms = Regex(
            "(whatsapp|whats app|telegram|notification|inbox|chat|message|dm\\b|" +
                "واتساب|واتس اب|واتس|تلغرام|تيليجرام|تليجرام|تلجرام|إشعار|اشعار|إشعارات|اشعارات|" +
                "رسالة|رسائل|محادثة|محادثات|دردشة|صندوق الوارد|بوت|قناة|قنوات|مجموعة|مجموعات|رد تلقائي|" +
                "WhatsApp Business|Meta Cloud|remoteinput|تليغرام)"
        )
        if (comms.containsMatchIn(t)) groups.add(ToolGroup.COMMS)

        // أوامر تطويرية عامة: لا تحتاج كلمة مفتاحية مثل "كود" حتى تُفعّل أدوات العمل.
        val devAction = Regex(
            "(نفذ|أنفذ|انفذ|أكمل|اكمل|طور|طوّر|أصلح|اصلح|صحح|دقق|تدقيق|راجع|مراجعة|ابن|ابني|بناء|اختبر|جرّب|ادفع|ارفع|" +
                "عدل|عدّل|أضف|اضف|احذف|برمج|اكتب كود|حلل|حلّل|افحص|فحص|أعد|اعد|اعمل|انشئ|أنشئ|" +
                "implement|fix|audit|review|lint|inspect|build|test|deploy|push|commit|refactor|add|remove|update|run|verify|" +
                "debug|create|write|patch|merge|release)"
        )
        if (devAction.containsMatchIn(t)) {
            groups.add(ToolGroup.FILES)
            groups.add(ToolGroup.CODE)
            if (githubReady(prefs)) groups.add(ToolGroup.GITHUB)
        }
        val defaultRepo = prefs.getString("github_default_repo", "")?.trim().orEmpty()
        if (defaultRepo.isNotBlank() && githubReady(prefs) &&
            (ToolGroup.FILES in groups || ToolGroup.CODE in groups)
        ) {
            groups.add(ToolGroup.GITHUB)
        }
        val wantsTools = Regex("(أداة|اداة|أدوات|ادوات|tool|tools|وكيل|agent)").containsMatchIn(t)
        val shell = Regex(
            "(gradle|gradlew|assemble|apk|sdkmanager|adb|jdk|ndk|termux|pip3|npm run|toolchain|" +
                "android_build|بناء محلي|نفذ امر|نفذ أمر|shell|bash|sh\\\\b|تثبيت حزمه|تثبيت حزمة)"
        )
        if (shell.containsMatchIn(t) || ToolGroup.CODE in groups) groups.add(ToolGroup.SHELL)
        val quality = Regex("(gate_run|lint|اختبار|اختبارات|بوابه|بوابة جوده|بوابة جودة|hmac|root reachability)")
        if (quality.containsMatchIn(t) || ToolGroup.CODE in groups) groups.add(ToolGroup.QUALITY)
        val control = Regex("(manifest|checkpoint|حوكمه|حوكمة|مخطط الملفات|pipeline)")
        if (control.containsMatchIn(t) || ToolGroup.CODE in groups) groups.add(ToolGroup.CONTROL)
        val memory = Regex("(ذاكره|ذاكرة المشروع|checkpoint_save|checkpoint_resume)")
        if (memory.containsMatchIn(t)) groups.add(ToolGroup.MEMORY)
        val mcp = Regex("(mcp|model context protocol|خوادم mcp|خادم mcp)")
        if (mcp.containsMatchIn(t)) groups.add(ToolGroup.MCP)
        if (ToolGroup.MCP !in groups && (wantsTools || devAction.containsMatchIn(t)) &&
            McpClient.servers(prefs).isNotEmpty()
        ) groups.add(ToolGroup.MCP)
        if (groups.isNotEmpty() || wantsTools) groups.add(ToolGroup.META)
        return groups
    }

    data class GitHubRef(val owner: String, val repo: String, val branch: String, val path: String)

    private val GITHUB_URL = Regex(
        "github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)(?:/(?:tree|blob)/([^/\\s?#]+)(?:/([^\\s?#]+))?)?"
    )

    fun detectGitHubUrl(text: String): GitHubRef? {
        val match = GITHUB_URL.find(text) ?: return null
        val owner = match.groupValues[1]
        val repo = match.groupValues[2].removeSuffix(".git")
        if (owner.isBlank() || repo.isBlank()) return null
        val branch = match.groupValues[3]
        val path = match.groupValues[4].trimEnd('.', ',', ')', ']')
        return GitHubRef(owner, repo, branch, path)
    }

    fun githubMentioned(text: String): Boolean =
        Regex("(github|\\bgit\\b|\\brepo\\b|\\brepository\\b|مستودع|مستودعات|جيت هاب|غيث هاب)")
            .containsMatchIn(TextNorm.forMatch(text))

    fun contextHint(text: String, prefs: SharedPreferences? = null): String {
        val ref = detectGitHubUrl(text)
        val fallback = prefs?.getString("github_default_repo", "")?.trim().orEmpty()
        if (ref == null && fallback.isBlank()) return ""
        return buildString {
            append("\n\nسياق GitHub")
            if (ref != null) {
                append(" من رسالة المستخدم: owner=${ref.owner} repo=${ref.repo}")
                if (ref.branch.isNotBlank()) append(" branch=${ref.branch}")
                if (ref.path.isNotBlank()) append(" path=${ref.path}")
            } else {
                append(": المستودع الافتراضي هو $fallback")
            }
            if (prefs == null || githubReady(prefs)) {
                append("\nلديك وصول حقيقي إلى GitHub عبر الأدوات المذكورة أدناه؛ استخدم المستودع/الملف مباشرة دون سؤال المستخدم عن المالك أو الاسم، ولا تعتذر عن عدم القدرة على الوصول قبل استدعاء الأداة.")
            } else {
                append("\nGitHub غير مربوط حالياً؛ اطلب من المستخدم إضافة توكن GitHub من الإعدادات ولا تدّعِ الوصول.")
            }
        }
    }

    suspend fun githubContext(prefs: SharedPreferences, text: String, maxChars: Int = 6000): String {
        val ref = detectGitHubUrl(text) ?: return ""
        val token = token(prefs)
        if (token.isBlank()) return ""
        return withContext(Dispatchers.IO) {
            runCatching {
                val repo = GitHubClient.getRepo(token, ref.owner, ref.repo)
                val branch = ref.branch.ifBlank { repo.defaultBranch }
                buildString {
                    append("=== محتوى GitHub الحقيقي من الرابط في رسالة المستخدم ===\n")
                    append("المستودع: ").append(repo.fullName).append('\n')
                    if (repo.description.isNotBlank()) append("الوصف: ").append(repo.description).append('\n')
                    append("الفرع: ").append(branch).append(" | اللغة: ").append(repo.language).append('\n')
                    if (ref.path.isNotBlank()) {
                        val file = runCatching {
                            GitHubClient.readFile(token, ref.owner, ref.repo, ref.path, branch)
                        }.getOrNull()
                        if (file != null) {
                            if (file.binary) {
                                append("الملف ثنائي: ").append(file.path)
                            } else {
                                append("\n--- ").append(file.path).append(" ---\n").append(file.text)
                            }
                        } else {
                            val prefix = ref.path.trimEnd('/') + "/"
                            val tree = runCatching {
                                GitHubClient.listTree(token, ref.owner, ref.repo, branch, maxEntries = 300)
                            }.getOrDefault(emptyList())
                            val under = tree.filter {
                                it.path == ref.path || it.path.startsWith(prefix)
                            }.take(150)
                            if (under.isNotEmpty()) {
                                append("\n--- محتويات ").append(ref.path).append(" ---\n")
                                under.forEach {
                                    append(if (it.type == "dir") "📁 " else "📄 ").append(it.path).append('\n')
                                }
                            } else {
                                append("تعذر قراءة المسار ").append(ref.path)
                            }
                        }
                    } else {
                        val readme = runCatching {
                            GitHubClient.readFile(token, ref.owner, ref.repo, "README.md", branch)
                        }.getOrNull()
                        if (readme != null && !readme.binary && readme.text.isNotBlank()) {
                            append("\n--- README ---\n").append(readme.text.take(3000))
                        }
                        val tree = runCatching {
                            GitHubClient.listTree(token, ref.owner, ref.repo, branch, maxEntries = 120)
                        }.getOrDefault(emptyList())
                        if (tree.isNotEmpty()) {
                            append("\n--- شجرة الملفات ---\n")
                            tree.take(120).forEach {
                                append(if (it.type == "dir") "📁 " else "📄 ").append(it.path).append('\n')
                            }
                        }
                        val commits = runCatching {
                            GitHubClient.listCommits(token, ref.owner, ref.repo, branch)
                        }.getOrDefault(emptyList())
                        if (commits.isNotEmpty()) {
                            append("\n--- آخر التغييرات ---\n")
                            commits.take(8).forEach { append("• ").append(it).append('\n') }
                        }
                    }
                    append("\nاستخدم هذه البيانات للإجابة. للتعديل استخدم أدوات GitHub المذكورة في التعليمات.")
                }.take(maxChars.coerceIn(500, 20_000))
            }.getOrDefault("")
        }
    }

    /** تواقيع مختصرة لأدوات بأسمائها: لمزودات الويب التي لا ترى system فتوفّر عليها استدعاء tools_schema لكل أداة. */
    fun signatures(names: List<String>): String =
        names.mapNotNull { n -> defs.firstOrNull { it.name == n }?.let { "- ${it.name} ${it.signature}" } }
            .joinToString("\n")

    fun spec(groups: Set<ToolGroup>, prefs: SharedPreferences, only: Set<String>? = null, phase: ToolPhase? = null): String {
        if (groups.isEmpty()) return ""
        val available = defs.filter { def ->
            (def.connector == null || ConnectorAuth.isConnected(prefs, def.connector)) &&
                (only == null || def.name in only)
        }
        if (available.isEmpty()) return ""
        val builder = StringBuilder()
        builder.append("\n\n=== أدوات متاحة ===\n")
        builder.append("عند الحاجة الفعلية، استدعِ أداة واحدة أو أكثر بهذه الصيغة فقط داخل ردك:\n")
        builder.append("[[TOOL]]\n{\"name\":\"اسم_الأداة\",\"args\":{...}}\n[[/TOOL]]\n")
        // المفتاحان متكافئان: لا يرفض المحلل "tool" ولا "name" ولا arguments/parameters.
        builder.append("المفتاحان \"name\" و\"tool\" متكافئان تماماً (وكذلك args/arguments/parameters)؛ استخدم أي صيغة تعتادها.\n")
        builder.append("ستتلقى نتيجة كل أداة ثم تتابع حتى تُنجز المهمة. لا تخترع نتائج. ")
        builder.append("لا تضع أسراراً في الملفات أو الردود. المسارات محصورة في مساحة عمل التطبيق. ")
        builder.append("لا تكتب أو تحذف أو تدفع إلى GitHub، ولا ترسل بريداً أو رسالة Slack، ولا ترفع إلى Drive، ولا تنشئ مواعيد أو صفحات، إلا إذا طلب المستخدم ذلك صراحة. ")
        builder.append("إذا أرسل المستخدم رابط Google Drive أو معرّف ملف/مجلد، استخدم drive_open مباشرة بدلاً من drive_search. ")
        builder.append("بعد انتهاء الأدوات أجب بالعربية بملخص واضح وخطوات ما فعلته.\n")
        if (ToolGroup.META in groups) {
            builder.append("إذا احتجت أداة غير ظاهرة في القائمة، استدعِ أولاً tools_schema مع اسم المجموعة ")
                .append("(github/files/code/comms/web/database/util/connectors/meta) ثم استخدم الأدوات التي تعود. ")
                .append("هذا يسمح بإنجاز مهام غير متوقعة دون تخمين أسماء الأدوات.\n")
        }
        if (ToolGroup.GITHUB in groups) {
            builder.append("GitHub مربوط بتوكن صالح، ولديك وصول حقيقي عبر الأدوات التالية. ")
                .append("ابدأ بـ github_repo_overview أو github_list_tree أو github_read_file، ولا تقل إنك لا تستطيع الوصول إلى GitHub. ")
                .append("حلقة التطوير: clone أو اقرأ الملفات، عدّل، راجع file_diff، ارفع عبر github_push_workspace ")
                .append("(استخدم dry_run أولاً عند الشك)، ثم github_wait_run لقراءة فشل CI، ثم أصلح وأعد الرفع. ")
                .append("الدفع إلى الفرع الافتراضي ممنوع ميكانيكياً: أي كتابة تذهب تلقائياً إلى فرع عمل ويُفتح PR. ")
                .append("بعد الدفع: github_wait_run ← عند النجاح أبلغ المستخدم برابط PR (github_merge_pr بطلبه الصريح فقط؛ يرفضه التطبيق قبل نجاح البناء) ← عند الفشل build_diagnose وأصلح وادفع إلى الفرع نفسه.\n")
        }
        if (ToolGroup.COMMS in groups) {
            builder.append("الاتصالات: WhatsApp Business Cloud API لإرسال القوالب/الرسائل الرسمية، ")
                .append("Telegram Bot API للبوت والقنوات التي أُضيف إليها، ")
                .append("وإشعارات WhatsApp/Telegram الشخصية تُقرأ محلياً بعد منح صلاحية الإشعارات. ")
                .append("لا تدّعِ قراءة سجل شخصي كامل لم يُلتقط، ولا ترسل لأحد دون طلب صريح.\n")
        }
        if (ToolGroup.CONNECTORS in groups) {
            val connected = ConnectorAuth.all.filter { ConnectorAuth.isConnected(prefs, it.id) }
            if (connected.isEmpty()) {
                builder.append("ملاحظة: لا يوجد أي موصل مربوط حالياً. أخبر المستخدم بلطف أن يفتح «الموصلات» ويربط Google Drive أو Gmail أو التقويم، ثم تابع إن أمكن ببقية الأدوات. لا تدّعِ الوصول إلى بياناته.\n")
            } else {
                builder.append("الموصلات المربوطة: ").append(connected.joinToString("، ") { it.name })
                    .append(". استخدمها عند الحاجة إلى بيانات حقيقية بدل التخمين.\n")
            }
        }
        if (phase != null) {
            // العرض المرحلي: أدوات المرحلة الحالية أولاً بأدواتها كاملة، ثم بقية المراحل بترتيب دورة العمل.
            builder.append("المرحلة الحالية للمهمة: ").append(phase.label)
                .append(" — أدواتها أولاً؛ واستخدم ما يلزم منها فقط في وقته.\n")
            val order = listOf(phase) + ToolPhase.values().filter { it != phase }
            order.forEach { p ->
                val list = available.filter { phaseOf(it.name) == p }
                if (list.isEmpty()) return@forEach
                builder.append("\n[").append(if (p == phase) "◀ " else "").append("مرحلة ").append(p.label).append("]\n")
                list.forEach { def ->
                    builder.append("- ").append(def.name).append(' ').append(def.signature)
                    if (def.write) builder.append(" [كتابة]")
                    builder.append(" — ").append(def.description).append('\n')
                }
            }
            return builder.toString()
        }
        ToolGroup.values().filter { it in groups }.forEach { group ->
            builder.append("\n[").append(group.icon).append(' ').append(group.label).append("]\n")
            available.filter { it.group == group }.forEach { def ->
                builder.append("- ").append(def.name).append(' ').append(def.signature)
                if (def.write) builder.append(" [كتابة]")
                builder.append(" — ").append(def.description).append('\n')
            }
        }
        return builder.toString()
    }

    private val TOOLCHAIN = listOf(
        "git" to "Git", "java" to "JDK", "gradle" to "Gradle", "adb" to "ADB",
        "node" to "Node.js", "npm" to "npm", "python3" to "Python", "pip3" to "pip",
        "unzip" to "unzip", "curl" to "curl", "jq" to "jq", "pkg" to "مدير الحزم pkg",
        "apt-get" to "مدير الحزم apt"
    )

    fun toolchainReport(ctx: ToolContext): String = buildString {
        append("حالة الأدوات على الجهاز/الخادم:\n")
        TOOLCHAIN.forEach { (binary, label) ->
            val available = if (LinuxEnv.ready(ctx.context)) {
                val probe = when (binary) {
                    "java" -> "/usr/lib/jvm/java-17-openjdk/bin/java -version"
                    "gradle" -> "JAVA_HOME=/usr/lib/jvm/java-17-openjdk gradle --version"
                    else -> "command -v $binary"
                }
                LinuxEnv.run(ctx.context, probe, 15).ok
            } else ShellTools.available(ctx.context, binary)
            append(if (available) "✅ " else "❌ ")
                .append(label).append(" (").append(binary).append(")\n")
        }
        append("\nللتحميل: استخدم toolchain_install باسم الحزمة (git/python/node/java/gradle/curl/jq/unzip/ffmpeg...).")
    }

    /** جرد كامل: يوضح سبب تعذّر استدعاء أداة وما المطلوب لتفعيلها. */
    fun catalog(ctx: ToolContext): String = buildString {
        append("جرد الأدوات (").append(defs.size).append(" أداة):\n")
        defs.groupBy { it.group }.entries.sortedBy { it.key.ordinal }.forEach { (group, list) ->
            append("\n[").append(group.icon).append(' ').append(group.label).append("] ")
            append(list.size).append(" أداة\n")
            list.forEach { def ->
                val state = when {
                    def.connector != null && !ConnectorAuth.isConnected(ctx.prefs, def.connector) ->
                        "يحتاج ربط ${def.connector}"
                    def.write && !ctx.allowWrite -> "تحتاج تفعيل الكتابة"
                    else -> "متاح"
                }
                append("• ").append(def.name).append(" — ").append(state).append('\n')
            }
        }
        append("\nملاحظة: مجموعات الأدوات تُفعَّل حسب الوضع؛ الخادم المحلي يحصل على كل المجموعات.")
    }

    /** مخطط أدوات OpenAI/function-calling للخوادم المتوافقة (LiteLLM/Ollama). */
    fun openAiTools(groups: Set<ToolGroup>, prefs: SharedPreferences, only: Set<String>? = null): JSONArray {
        val array = JSONArray()
        if (groups.isEmpty()) return array
        defs.asSequence()
            .filter { it.group in groups && (only == null || it.name in only) && (it.connector == null || ConnectorAuth.isConnected(prefs, it.connector)) }
            .forEach { def ->
                array.put(
                    JSONObject()
                        .put("type", "function")
                        .put(
                            "function",
                            JSONObject()
                                .put("name", def.name)
                                .put(
                                    "description",
                                    def.description + if (def.write) " — عملية كتابة تحتاج طلباً صريحاً" else ""
                                )
                                .put(
                                    "parameters",
                                    JSONObject()
                                        .put("type", "object")
                                        .put("properties", schemaFrom(def.signature))
                                        .put("additionalProperties", true)
                                )
                        )
                )
            }
        return array
    }

    /** يحوّل مثال الوسائط في التوقيع إلى خصائص JSON Schema مبسطة. */
    internal fun schemaFrom(signature: String): JSONObject {
        val properties = JSONObject()
        val example = runCatching { JSONObject(signature.ifBlank { "{}" }) }.getOrNull() ?: return properties
        example.keys().forEach { key ->
            val value = example.opt(key)
            val type = when (value) {
                is Boolean -> "boolean"
                is Number -> "number"
                is JSONArray -> "array"
                is JSONObject -> "object"
                else -> "string"
            }
            properties.put(key, JSONObject().put("type", type))
        }
        return properties
    }

    /**
     * يحلّل استدعاءات الأدوات من نص الرد. المنطق في [ToolCallCodec] (بلا اعتماد على أندرويد)
     * ليكون قابلاً للاختبار ولقبول "name"/"tool" و"args"/"arguments" بلا رفض.
     */
    fun parseCalls(text: String): List<ToolCall> = ToolCallCodec.parse(text, byName.keys)

    /** أسماء الأدوات المسجّلة (لتوحيد أسماء الاستدعاءات الأصلية القادمة من المزود). */
    internal fun knownToolNames(): Set<String> = byName.keys

    private val CODE_WRITE_TOOLS = setOf(
        "file_write", "file_append", "file_edit", "file_apply_patch", "file_delete", "file_move",
        "file_copy", "file_mkdir", "file_unzip", "file_integrity_save", "code_patch",
        "code_translate_save", "github_write_file",
        "github_commit_files", "github_push_workspace", "github_delete_file",
        "github_bootstrap_project", "github_create_repo", "github_create_branch",
        "github_delete_branch", "github_delete_branches"
    )

    fun isMutation(call: ToolCall): Boolean = byName[call.name]?.write == true ||
        call.name in setOf("web_download", "db_query", "file_present") ||
        (call.name == "web_api" && call.args.optString("method", "GET").uppercase() !in setOf("GET", "HEAD", "OPTIONS"))

    /** ذيل محسوب بالكود لقوائم الملفات: المجموع، التنبيه إلى الاقتطاع، وعدّ دقيق بلاحقة. */
    internal fun treeFooter(entries: List<Pair<String, Boolean>>, shown: Int, suffix: String): String {
        val files = entries.count { !it.second }
        val dirs = entries.count { it.second }
        val sb = StringBuilder("\n\n— المجموع: $files ملف، $dirs مجلد")
        if (shown < entries.size) sb.append(" (عُرض $shown فقط من ${entries.size}؛ ضيّق path/prefix أو ارفع الحد)")
        val sfx = suffix.trim()
        if (sfx.isNotEmpty()) {
            sb.append("\n— عدد الملفات المنتهية بـ «$sfx»: ${entries.count { !it.second && it.first.endsWith(sfx) }}")
                .append(" (محسوب على كل النتائج لا على المعروض)")
        }
        return sb.toString()
    }

    /** Missing configuration is a decision, never an implicit grant. */
    fun accessRequirement(ctx: ToolContext, call: ToolCall): String? {
        val def = byName[call.name] ?: return null
        if (isMutation(call) && !ctx.allowWrite) return "تفعيل السماح للذكاء بالكتابة من إعدادات أدوات المطور"
        val connector = def.connector
        if (connector != null && !ConnectorAuth.isConnected(ctx.prefs, connector))
            return "ربط الموصل $connector من إعدادات الموصلات"
        return null
    }

    /** نماذج مختلفة تسمّي المعامل نفسه بأسماء مختلفة؛ نكمل المفتاح المعياري الناقص فقط ولا نغيّر الموجود. */
    private val ARG_ALIASES = mapOf(
        "path" to listOf("file_path", "filepath", "filename", "file_name", "file", "target_path", "filePath", "directory", "dir", "folder"),
        "start_line" to listOf("offset", "from_line", "line_start"),
        "end_line" to listOf("to_line", "line_end"),
        "old" to listOf("old_text", "old_string", "old_str", "search", "find", "original", "oldText"),
        "new" to listOf("new_text", "new_string", "new_str", "replace", "replacement", "newText"),
        "find" to listOf("old", "old_text", "old_string", "old_str", "search", "original", "oldText"),
        "replace" to listOf("new", "new_text", "new_string", "new_str", "replacement", "newText"),
        "content" to listOf("text", "contents", "data", "body", "file_content"),
        "text" to listOf("content", "message", "body", "value"),
        "body" to listOf("content", "text", "message"),
        "command" to listOf("cmd", "shell", "script"),
        "query" to listOf("q", "keyword", "keywords", "search_query", "term", "pattern", "regex"),
        "url" to listOf("uri", "href", "endpoint"),
        "workflow_id" to listOf("workflow", "workflow_file", "workflow_name", "workflowId"),
        "run_id" to listOf("runId", "id_run"),
        "job_id" to listOf("jobId"),
        "artifact_id" to listOf("artifactId"),
        "message_id" to listOf("messageId", "msg_id"),
        "chat_id" to listOf("chatId"),
        "file_id" to listOf("fileId"),
        "page_id" to listOf("pageId"),
        "event_id" to listOf("eventId"),
        "user_id" to listOf("userId")
    )

    /** المرادفات الافتراضية الآمنة عند استدعاء normalizeArgs بدون اسم أداة. */
    private val GLOBAL_ALIAS_KEYS = setOf("path", "old", "new", "content", "command", "query", "url", "workflow_id")

    private val signatureExamples: Map<String, JSONObject> by lazy {
        defs.associate { def ->
            def.name to (runCatching { JSONObject(def.signature.ifBlank { "{}" }) }.getOrNull() ?: JSONObject())
        }
    }

    internal fun normalizeArgs(args: JSONObject, toolName: String? = null) {
        val example = toolName?.let { signatureExamples[it] }
        val allowedKeys: Set<String>? = example?.let { ex ->
            val keys = ex.keys().asSequence().toMutableSet()
            when (toolName) {
                "read_file" -> keys.add("path")
                "write_file" -> { keys.add("path"); keys.add("content") }
                "execute_command" -> keys.add("command")
            }
            keys
        }
        ARG_ALIASES.forEach { (canonical, aliases) ->
            if (allowedKeys != null && canonical !in allowedKeys) return@forEach
            if (allowedKeys == null && canonical !in GLOBAL_ALIAS_KEYS) return@forEach
            if (args.has(canonical) && !args.isNull(canonical)) return@forEach
            aliases.firstOrNull { args.has(it) && !args.isNull(it) }?.let { args.put(canonical, args.get(it)) }
        }
        // إذا أرسل النموذج مصفوفة أو كائن JSON كنص مفرد، حوّله وفق مثال التوقيع.
        if (example != null) {
            example.keys().forEach { key ->
                val raw = args.opt(key) as? String ?: return@forEach
                val trimmed = raw.trim()
                when (example.opt(key)) {
                    is JSONArray -> if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                        runCatching { JSONArray(trimmed) }.getOrNull()?.let { args.put(key, it) }
                    }
                    is JSONObject -> if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                        runCatching { JSONObject(trimmed) }.getOrNull()?.let { args.put(key, it) }
                    }
                }
            }
        }
    }

    private val REQUIRED_STRINGS: Map<String, List<String>> = mapOf(
        "github_create_repo" to listOf("name"),
        "github_read_file" to listOf("path"),
        "github_write_file" to listOf("path"),
        "github_delete_file" to listOf("path"),
        "github_create_branch" to listOf("branch"),
        "github_create_issue" to listOf("title"),
        "github_comment_issue" to listOf("body"),
        "github_create_pr" to listOf("title", "head"),
        "github_search_repos" to listOf("query"),
        "github_search_code" to listOf("query"),
        "github_bootstrap_project" to listOf("name"),
        "github_create_repo_from_template" to listOf("template", "name"),
        "github_compare" to listOf("base", "head"),
        "github_create_tag" to listOf("name"),
        "github_create_release" to listOf("tag"),
        "github_delete_branch" to listOf("branch"),
        "drive_open" to listOf("url_or_id"),
        "drive_read" to listOf("file_id"),
        "drive_download" to listOf("file_id"),
        "drive_upload" to listOf("name"),
        "drive_mkdir" to listOf("name"),
        "drive_move" to listOf("file_id", "folder_id"),
        "drive_rename" to listOf("file_id", "name"),
        "drive_copy" to listOf("file_id"),
        "drive_trash" to listOf("file_id"),
        "drive_meta" to listOf("file_id"),
        "drive_update" to listOf("file_id"),
        "gmail_search" to listOf("query"),
        "gmail_read" to listOf("message_id"),
        "gmail_send" to listOf("to", "body"),
        "gmail_draft" to listOf("to", "body"),
        "gmail_modify" to listOf("message_id"),
        "gmail_trash" to listOf("message_id"),
        "gmail_attachment" to listOf("message_id", "attachment_id"),
        "calendar_create" to listOf("summary", "start"),
        "calendar_update" to listOf("event_id"),
        "calendar_delete" to listOf("event_id"),
        "calendar_quick_add" to listOf("text"),
        "notion_read" to listOf("page_id"),
        "notion_create" to listOf("parent_page", "title", "content"),
        "notion_append" to listOf("page_id", "content"),
        "slack_post" to listOf("channel", "text"),
        "slack_history" to listOf("channel"),
        "connector_get" to listOf("path"),
        "connector_request" to listOf("path"),
        "web_fetch" to listOf("url"),
        "web_search" to listOf("query"),
        "web_api" to listOf("url"),
        "web_download" to listOf("url"),
        "file_search" to listOf("query"),
        "file_read" to listOf("path"),
        "todo_write" to listOf("items"),
        "read_file" to listOf("path"),
        "file_write" to listOf("path"),
        "write_file" to listOf("path"),
        "file_delete" to listOf("path"),
        "file_mkdir" to listOf("path"),
        "file_zip_list" to listOf("path"),
        "file_zip_read" to listOf("path", "entry"),
        "file_zip_create" to listOf("target"),
        "boot_info" to listOf("path"),
        "boot_unpack" to listOf("path"),
        "boot_repack" to listOf("dir"),
        "image_info" to listOf("path"),
        "image_read" to listOf("path"),
        "pdf_info" to listOf("path"),
        "pdf_read" to listOf("path"),
        "pdf_split" to listOf("path", "pages"),
        "pdf_create" to listOf("text"),
        "file_present" to listOf("path"),
        "file_unzip" to listOf("path"),
        "file_append" to listOf("path"),
        "file_move" to listOf("from", "to"),
        "file_copy" to listOf("from", "to"),
        "file_checksum" to listOf("path"),
        "file_diff" to listOf("first", "second"),
        "file_edit" to listOf("path", "old"),
        "file_apply_patch" to listOf("path", "patch"),
        "db_schema" to listOf("db"),
        "db_query" to listOf("db", "sql"),
        "db_import_json" to listOf("db", "table", "json"),
        "db_export_json" to listOf("db", "table"),
        "db_delete" to listOf("db"),
        "firestore_get" to listOf("path"),
        "firestore_query" to listOf("collection"),
        "firestore_set" to listOf("path"),
        "site_probe" to listOf("url"),
        "toolchain_install" to listOf("package"),
        "code_analyze" to listOf("code"),
        "code_analyze_file" to listOf("path"),
        "code_patch" to listOf("path", "find"),
        "util_json" to listOf("text"),
        "util_base64" to listOf("text"),
        "util_hash" to listOf("text"),
        "util_url" to listOf("text"),
        "util_regex" to listOf("pattern", "text"),
        "util_jwt" to listOf("token"),
        "util_cron" to listOf("cron"),
        "util_diff" to listOf("first", "second"),
        "util_csv" to listOf("text"),
        "util_slug" to listOf("text"),
        "util_color" to listOf("color"),
        "util_regex_replace" to listOf("pattern", "text"),
        "telegram_send" to listOf("chat_id", "text"),
        "telegram_send_media" to listOf("chat_id"),
        "telegram_edit" to listOf("chat_id", "text"),
        "telegram_delete" to listOf("chat_id"),
        "telegram_forward" to listOf("chat_id", "from_chat_id"),
        "telegram_pin" to listOf("chat_id"),
        "telegram_chat_info" to listOf("chat_id"),
        "telegram_members" to listOf("chat_id"),
        "telegram_file_download" to listOf("file_id"),
        "telegram_webhook_set" to listOf("url"),
        "telegram_poll" to listOf("chat_id", "question"),
        "telegram_invite" to listOf("chat_id"),
        "telegram_admin" to listOf("chat_id"),
        "whatsapp_send" to listOf("to", "text"),
        "whatsapp_template" to listOf("to", "name"),
        "whatsapp_media" to listOf("to"),
        "whatsapp_mark_read" to listOf("message_id"),
        "whatsapp_templates" to listOf("waba_id"),
        "whatsapp_numbers" to listOf("waba_id"),
        "whatsapp_download" to listOf("media_id"),
        "notifications_reply" to listOf("key", "text"),
        "notifications_dismiss" to listOf("key"),
        "manifest_create" to listOf("project"),
        "manifest_update" to listOf("path"),
        "pipeline_start" to listOf("project"),
        "memory_save" to listOf("title", "body"),
        "memory_delete" to listOf("id"),
        "execute_command" to listOf("command"),
        "shell_exec" to listOf("command"),
        "shell_which" to listOf("name"),
        "android_install_run" to listOf("apk"),
        "mcp_add_server" to listOf("name", "url"),
        "mcp_remove_server" to listOf("id"),
        "mcp_list_tools" to listOf("server"),
        "mcp_call" to listOf("server", "tool"),
        "mcp_ping" to listOf("server"),
        "github_get_commit" to listOf("ref")
    )

    /** مفاتيح يُسمح أن تكون فارغة "" (مثل حذف نص أو إنشاء ملف فارغ) لكن يجب إرسالها صراحةً. */
    private val REQUIRED_PRESENT: Map<String, List<String>> = mapOf(
        "file_edit" to listOf("new"),
        "file_write" to listOf("content"),
        "write_file" to listOf("content"),
        "file_append" to listOf("content"),
        "github_write_file" to listOf("content")
    )

    private val REQUIRED_POSITIVE_LONG: Map<String, List<String>> = mapOf(
        "github_comment_issue" to listOf("number"),
        "github_pr_files" to listOf("number"),
        "github_merge_pr" to listOf("number"),
        "github_review_pr" to listOf("number"),
        "github_close_issue" to listOf("number"),
        "github_get_pr" to listOf("number"),
        "github_list_comments" to listOf("number"),
        "github_update_pr" to listOf("number"),
        "github_update_issue" to listOf("number"),
        "github_workflow_jobs" to listOf("run_id"),
        "github_rerun" to listOf("run_id"),
        "github_cancel" to listOf("run_id"),
        "github_list_artifacts" to listOf("run_id"),
        "github_run_logs" to listOf("run_id"),
        "github_job_log" to listOf("job_id"),
        "github_download_artifact" to listOf("artifact_id"),
        "telegram_edit" to listOf("message_id"),
        "telegram_delete" to listOf("message_id"),
        "telegram_forward" to listOf("message_id"),
        "telegram_pin" to listOf("message_id"),
        "telegram_admin" to listOf("user_id")
    )

    private val REQUIRED_ARRAYS: Map<String, List<String>> = mapOf(
        "file_read_many" to listOf("paths"),
        "pdf_merge" to listOf("paths"),
        "file_zip_create" to listOf("sources"),
        "telegram_commands" to listOf("commands"),
        "manifest_create" to listOf("files")
    )

    /** مجموعة tools_schema: من group، أو من اسم أداة معروفة أرسلها النموذج (tool/tool_name/name). */
    private fun schemaGroup(args: JSONObject): ToolGroup? {
        val raw = args.optString("group").trim().lowercase()
        ToolGroup.values().firstOrNull { it.id == raw || it.name.lowercase() == raw }?.let { return it }
        return listOf("tool", "tool_name", "name").asSequence()
            .map { args.optString(it).trim() }
            .firstOrNull { it.isNotBlank() && byName.containsKey(it) }
            ?.let { byName[it]?.group }
    }

    /** قائمة المجموعات مع عدد أدوات كل منها: ما يراه النموذج حين يستدعي tools_schema بلا group. */
    private fun groupsOverview(): String = buildString {
        append("tools_schema يحتاج المعامل group (مثال: tools_schema {\"group\":\"files\"}). المجموعات المتاحة:\n")
        ToolGroup.values().forEach { g ->
            append("• ").append(g.id).append(" — ").append(g.label).append(": ").append(defs.count { it.group == g }).append(" أداة\n")
        }
        append("ويمكنك تمرير اسم أداة (tool) لتحصل على مجموعتها.")
    }

    /**
     * فحص شامل ومسبق لوسائط الأداة قبل أي اتصال شبكي أو تعديل ملفات.
     * يعيد رسالة خطأ عربية جامعة لكل الحقول الناقصة/الخاطئة مع التوقيع المتوقع، أو null عند الصحة.
     */
    internal fun validateArgs(call: ToolCall): String? {
        val def = byName[call.name] ?: return "أداة غير معروفة: ${call.name}"
        val sentBefore = call.args.keys().asSequence().toList()
        normalizeArgs(call.args, call.name)
        val args = call.args
        val problems = mutableListOf<String>()

        REQUIRED_STRINGS[call.name]?.forEach { key ->
            if (args.optString(key).trim().isBlank()) problems.add("«$key» مطلوب (نص غير فارغ)")
        }
        REQUIRED_PRESENT[call.name]?.forEach { key ->
            if (!args.has(key) || args.isNull(key)) problems.add("«$key» مطلوب (أرسل المفتاح حتى لو كانت قيمته فارغة \"\")")
        }
        REQUIRED_POSITIVE_LONG[call.name]?.forEach { key ->
            val v = args.optLong(key, 0L)
            if (v <= 0L) problems.add("«$key» يجب أن يكون رقماً موجباً أكبر من صفر")
        }
        REQUIRED_ARRAYS[call.name]?.forEach { key ->
            val arr = args.optJSONArray(key)
            if (arr == null || arr.length() == 0) problems.add("«$key» مطلوب كمصفوفة غير فارغة")
        }

        when (call.name) {
            "code_run" -> {
                // path لملف في مساحة العمل بديل مقبول عن language+code (تُستنتج اللغة من الامتداد).
                if (args.optString("path").trim().isBlank()) {
                    if (args.optString("language").trim().isBlank()) problems.add("«language» مطلوب (نص غير فارغ)")
                    if (args.optString("code").trim().isBlank()) problems.add("«code» مطلوب (نص غير فارغ)، أو مرّر «path» لملف في مساحة العمل")
                }
            }
            "github_dispatch" -> {
                val raw = args.opt("workflow_id")?.toString()?.trim().orEmpty()
                val numeric = raw.toLongOrNull()
                if (raw.isBlank() || (numeric != null && numeric <= 0L)) {
                    problems.add("«workflow_id» مطلوب (معرّف رقمي موجب أو اسم ملف مثل \"build.yml\")")
                }
            }
            "github_commit_files" -> {
                val hasFiles = (args.optJSONArray("files")?.length() ?: 0) > 0 ||
                    (args.optJSONObject("files")?.length() ?: 0) > 0
                val hasDelete = (args.optJSONArray("delete")?.length() ?: 0) > 0 ||
                    (args.optJSONArray("deletions")?.length() ?: 0) > 0
                if (!hasFiles && !hasDelete) problems.add("يجب تحديد «files» أو «delete» غير فارغين")
            }
            "github_pr_checks" -> {
                if (args.optLong("number", 0L) <= 0L && args.optString("ref").trim().isBlank()) {
                    problems.add("مرّر «number» (رقم PR) أو «ref» (فرع/SHA)")
                }
            }
            "github_delete_branches" -> {
                val hasBranches = (args.optJSONArray("branches")?.length() ?: 0) > 0
                val hasPrefix = args.optString("prefix").trim().isNotBlank()
                if (!hasBranches && !hasPrefix) problems.add("يجب تحديد «branches» أو «prefix»")
            }
            "code_translate", "code_translate_save" -> {
                val hasCode = args.optString("code").trim().isNotBlank()
                val hasPath = args.optString("path").trim().isNotBlank()
                if (!hasCode && !hasPath) problems.add("يجب تمرير «code» أو «path»")
                if (args.optString("to").trim().isBlank()) problems.add("«to» (اللغة الهدف) مطلوب")
            }
            "telegram_poll" -> {
                val opts = args.optJSONArray("options")
                if (opts == null || opts.length() < 2) problems.add("«options» مطلوب كمصفوفة بخيارين على الأقل")
            }
            "telegram_send_media" -> {
                if (args.optString("path").isBlank() &&
                    args.optString("url").isBlank() &&
                    args.optString("file_id").isBlank()
                ) problems.add("يجب تحديد «path» أو «url» أو «file_id»")
            }
            "whatsapp_media" -> {
                if (args.optString("link").isBlank() && args.optString("media_id").isBlank()) {
                    problems.add("يجب تحديد «link» أو «media_id»")
                }
            }
            "firestore_set" -> {
                val okObj = args.optJSONObject("data") != null ||
                    runCatching { JSONObject(args.optString("data")) }.isSuccess
                if (!okObj) problems.add("«data» مطلوب ككائن JSON")
            }
            "tools_schema" -> {
                val raw = args.optString("group").trim().lowercase()
                // بلا group (أو باسم أداة معروفة) لا خطأ: التنفيذ يعيد قائمة المجموعات أو مجموعة تلك الأداة.
                val ok = raw.isBlank() || schemaGroup(args) != null
                if (!ok) {
                    problems.add(
                        "«group» مطلوب من القيم: " + ToolGroup.values().joinToString(", ") { it.id }
                    )
                }
            }
        }

        if (problems.isEmpty()) return null
        return buildString {
            append("معاملات ناقصة أو غير صالحة في «").append(call.name).append("»: ")
            append(problems.joinToString("؛ ")).append('.')
            append(" المفاتيح المرسلة: ").append(sentBefore.joinToString("، ").ifBlank { "لا شيء" }).append('.')
            append(ToolCallCodec.flatHint(call.name, sentBefore))
            if (def.signature.isNotBlank()) {
                append(" التوقيع المتوقع: ").append(def.signature)
            }
        }
    }

    suspend fun execute(ctx: ToolContext, call: ToolCall): ToolResult {
        val def = byName[call.name] ?: return ToolResult(call.name, ToolAliases.unknownMessage(call.name, byName.keys), false, executed = false)
        val sentBefore = call.args.keys().asSequence().toList()
        normalizeArgs(call.args, call.name)
        if (isMutation(call) && !ctx.allowWrite) {
            return ToolResult(
                call.name,
                reasonCard(
                    "الكتابة معطّلة في الإعدادات",
                    "أداة ${call.name} تعدّل «${PermissionReason.target(call)}» لكنّ مفتاح «السماح للذكاء بالكتابة» مغلق في إعدادات أدوات المطوّر.",
                    "افتح: الإعدادات ← أدوات المطوّر ← فعّل «السماح للذكاء بالكتابة»، ثم أعد الطلب. لن أكرر المحاولة تلقائياً قبل التفعيل."
                ),
                false,
                executed = false
            )
        }
        if (isMutation(call) && !ctx.writeAuthorized) {
            return ToolResult(
                call.name,
                reasonCard(
                    "لا يوجد إذن كتابة لهذه المهمة",
                    "طلبك الحالي لم يكن أمر تعديل/تنفيذ صريحاً، فلم أمنح نفسي إذن الكتابة. (قراءة الملفات والفحص لا تحتاج إذناً.)",
                    "اكتب أمراً صريحاً واضحاً مثل «عدّل الملف X» أو «نفّذ الإصلاح»، أو اضغط «موافق» على بطاقة الإذن إن ظهرت لك."
                ),
                false,
                executed = false
            )
        }
        val shellWrite = call.name in setOf("shell_exec", "execute_command", "code_run") &&
            (call.name == "code_run" || ShellTools.looksLikeWrite(call.args.optString("command")))
        if ((call.name in CODE_WRITE_TOOLS || shellWrite) && ctx.mode == ChatMode.CODE &&
            ctx.chatId.isNotBlank() && !PipelineStore.canWrite(ctx.prefs, ctx.chatId)
        ) {
            val state = PipelineStore.read(ctx.prefs, ctx.chatId)
            val manifest = ManifestStore.read(ctx.prefs, ctx.chatId)
            val detail = when {
                state != null && !state.manifestApproved ->
                    "توجد دورة تطوير مفتوحة لهذه المحادثة في مرحلة «${state.phase.label}» ولم يُعتمد Manifest بعد."
                manifest != null && !manifest.approved ->
                    "يوجد Manifest لهذه المحادثة لكنه لم يُعتمد."
                else ->
                    "توجد دورة تطوير نشطة تمنع الكتابة قبل اعتماد Manifest."
            }
            return ToolResult(
                call.name,
                reasonCard(
                    "حوكمة المانيفست تمنع الكتابة",
                    detail,
                    "إن كان المشروع جديداً من الصفر: أنشئ Manifest ثم اعتمده (manifest_create ← pipeline_approve). " +
                        "وإن كان مشروعاً قائماً فلا تحتاج Manifest أصلاً: أنهِ الدورة المفتوحة بـ pipeline_reset ثم أعد المحاولة — لن تُحظر الكتابة."
                ),
                false,
                executed = false
            )
        }
        validateArgs(ToolCall(call.name, call.args))?.let { problem ->
            val msg = if (sentBefore.isNotEmpty()) {
                problem.replace(
                    Regex("المفاتيح المرسلة: [^.]*\\."),
                    "المفاتيح المرسلة: ${sentBefore.joinToString("، ")}."
                )
            } else problem
            val err = ToolResult(call.name, "❌ $msg", false, executed = false)
            ToolAudit.add(call.name, false, err.output)
            return err
        }
        val result = try {
            val output = run(ctx, call.name, call.args)
            if (def.write && ctx.chatId.isNotBlank()) {
                val path = call.args.optString("out").ifBlank {
                    call.args.optString("path").ifBlank { call.args.optString("from") }
                }
                if (path.isNotBlank()) ManifestStore.markFile(ctx.prefs, ctx.chatId, path, "written")
            }
            ToolResult(call.name, output.take(16_000), true)
        } catch (e: GitHubException) {
            val hint = GitHubErrorHint.explain(e.status, e.message.orEmpty())
            ToolResult(call.name, "❌ GitHub ${e.status}: ${e.message}" + if (hint.isBlank()) "" else "\n$hint", false)
        } catch (e: McpException) {
            ToolResult(call.name, "❌ MCP: ${e.message}", false)
        } catch (e: IllegalArgumentException) {
            val base = e.message ?: "معاملات غير صالحة"
            val withSig = if (def.signature.isNotBlank() && !base.contains("التوقيع المتوقع")) {
                "$base (التوقيع المتوقع: ${def.signature})"
            } else base
            ToolResult(call.name, "❌ $withSig", false)
        } catch (e: Exception) {
            ToolResult(call.name, "❌ ${e.message ?: e.javaClass.simpleName}", false)
        }
        ToolAudit.add(call.name, result.ok, result.output)
        return result
    }

    private fun repoOf(ctx: ToolContext, args: JSONObject): Pair<String, String> {
        val full = args.optString("repo").trim()
        if (full.contains("/")) return GitHubClient.parseFullName(full)
        val fallback = (ctx.prefs.getString("github_default_repo", "") ?: "").trim()
        val owner = args.optString("owner").trim().ifBlank { fallback.substringBefore('/', "") }
        val repo = full.ifBlank { fallback.substringAfter('/', "") }
        if (owner.isBlank() || repo.isBlank()) {
            throw IllegalArgumentException("حدد المستودع بصيغة owner/name")
        }
        return owner to repo
    }

    /**
     * بطاقة منع موحّدة بالعربية: ماذا مُنع، لماذا مُنع (السبب الفعلي لا «إذن مفقود») وما المطلوب
     * لتنفيذه. بدونها كان المزود يرى «⛔» مبهمة فيكرر المحاولة بلا فائدة.
     */
    private fun reasonCard(title: String, why: String, next: String): String = buildString {
        append("⛔ ").append(title).append('\n')
        append("• السبب: ").append(why).append('\n')
        append("• المطلوب: ").append(next).append('\n')
        append("• لا تكرر الاستدعاء نفسه قبل معالجة السبب؛ أبلغ المستخدم بما ورد أعلاه.")
    }

    private fun req(args: JSONObject, key: String): String =
        args.optString(key).trim().ifBlank { throw IllegalArgumentException("المعامل «$key» مطلوب. المفاتيح المرسلة: ${args.keys().asSequence().toList().joinToString("، ").ifBlank { "لا شيء" }}. أعد الاستدعاء بالمفتاح \"$key\" بالضبط.") }

    private fun int(args: JSONObject, key: String, default: Int): Int =
        if (args.has(key) && !args.isNull(key)) args.optInt(key, default) else default

    private suspend fun run(ctx: ToolContext, name: String, args: JSONObject): String {
        val token = token(ctx.prefs)
        return when (name) {
            "github_whoami" -> {
                val user = GitHubClient.whoAmI(token)
                "${user.optString("login")} (${user.optString("name")}) — ${user.optInt("public_repos")} مستودع عام"
            }
            "github_list_repos" -> {
                val repos = GitHubClient.listRepos(token, int(args, "per_page", 30))
                if (repos.isEmpty()) "لا توجد مستودعات." else repos.joinToString("\n") {
                    "• ${it.fullName}${if (it.private) " 🔒" else ""} — ${it.language.ifBlank { "—" }} ⭐${it.stars} — ${it.description.take(80)}"
                }
            }
            "github_get_repo" -> {
                val (owner, repo) = repoOf(ctx, args)
                val r = GitHubClient.getRepo(token, owner, repo)
                "${r.fullName}\n${r.description}\nالفرع الافتراضي: ${r.defaultBranch}\nاللغة: ${r.language} | ⭐${r.stars}\n${r.htmlUrl}"
            }
            "github_repo_overview" -> {
                val (owner, repo) = repoOf(ctx, args)
                val r = GitHubClient.getRepo(token, owner, repo)
                val languages = GitHubClient.languages(token, owner, repo)
                val readme = runCatching { GitHubClient.readFile(token, owner, repo, "README.md").text }.getOrDefault("")
                val tree = runCatching { GitHubClient.listTree(token, owner, repo, maxEntries = 80) }.getOrDefault(emptyList())
                val commits = runCatching { GitHubClient.listCommits(token, owner, repo) }.getOrDefault(emptyList())
                buildString {
                    append("📦 ").append(r.fullName).append('\n')
                    append(r.description).append('\n')
                    append("الفرع: ").append(r.defaultBranch).append(" | اللغة: ").append(r.language).append('\n')
                    append("اللغات: ").append(languages.entries.take(6).joinToString("، ") { "${it.key} ${it.value}" }).append('\n')
                    if (readme.isNotBlank()) append("\nREADME:\n").append(readme.take(4000)).append('\n')
                    if (tree.isNotEmpty()) {
                        append("\nأول 60 ملفاً:\n")
                        tree.take(60).forEach { append(if (it.type == "dir") "📁 " else "📄 ").append(it.path).append('\n') }
                    }
                    if (commits.isNotEmpty()) {
                        append("\n🕘 آخر commits:\n")
                        commits.take(8).forEach { append("- ").append(it).append('\n') }
                    }
                }
            }
            "github_create_repo" -> {
                val r = GitHubClient.createRepo(
                    token,
                    req(args, "name"),
                    args.optString("description"),
                    args.optBoolean("private", true),
                    args.optBoolean("auto_init", true)
                )
                "✅ أُنشئ ${r.fullName}\n${r.htmlUrl}"
            }
            "github_list_tree" -> {
                val (owner, repo) = repoOf(ctx, args)
                // الشجرة كلها مرتبة أبجدياً: كان أخذ أول 300 فقط يقتطع المجلدات المتأخرة بصمت. نرشّح بـprefix ثم نقتطع للعرض فقط.
                val prefix = args.optString("prefix").trim().trimStart('/')
                val all = GitHubClient.listTree(token, owner, repo, args.optString("branch"), 5000)
                    .filter { prefix.isEmpty() || it.path.startsWith(prefix) }
                val shown = all.take(int(args, "max_entries", 300).coerceIn(1, 2000))
                if (all.isEmpty()) "لا نتائج" + (if (prefix.isNotEmpty()) " تحت «$prefix»." else ".")
                else shown.joinToString("\n") { (if (it.type == "dir") "📁 " else "📄 ") + it.path + if (it.size > 0) " (${it.size})" else "" } +
                    treeFooter(all.map { it.path to (it.type == "dir") }, shown.size, args.optString("count_suffix"))
            }
            "github_list_dir" -> {
                val (owner, repo) = repoOf(ctx, args)
                val entries = GitHubClient.listDir(token, owner, repo, args.optString("path"), args.optString("branch"))
                if (entries.isEmpty()) "المجلد فارغ." else entries.joinToString("\n") {
                    (if (it.type == "dir") "📁 " else "📄 ") + it.name + if (it.type == "file") " (${it.size} بايت)" else ""
                }
            }
            "github_read_file" -> {
                val (owner, repo) = repoOf(ctx, args)
                val path = req(args, "path")
                val attempted = runCatching { GitHubClient.readFile(token, owner, repo, path, args.optString("branch")) }
                val file = attempted.getOrNull()
                if (file != null && !file.binary) {
                    ContextBuilder.pageLines(
                        "${file.path} (${file.sha})", file.text, args.optInt("start_line", 0), args.optInt("end_line", 0),
                        args.optInt("max_chars", 20_000).coerceIn(2_000, 60_000), "github_read_file path=${file.path}"
                    )
                } else if (file != null) {
                    "$path — ملف ثنائي (${file.sha})"
                } else {
                    // الملف قد كُتب محلياً عبر file_write ولم يُرفع للمستودع بعد: نقرأ نسخته المحلية
                    // بدل فشل 404 يحير النموذج ويوقظ حلقة إعادة المحاولة.
                    val local = runCatching { FileTools.read(ctx.context, path, maxBytes = 1_000_000) }
                        .getOrNull()?.takeIf { !it.binary }
                    if (local != null) {
                        ContextBuilder.pageLines(
                            "$path (نسخة محلية في مساحة العمل لم تُرفع للمستودع بعد — ارفعها بـ github_push_workspace كي يقرأها GitHub)",
                            local.text, args.optInt("start_line", 0), args.optInt("end_line", 0),
                            args.optInt("max_chars", 20_000).coerceIn(2_000, 60_000), "github_read_file path=$path"
                        )
                    } else {
                        throw attempted.exceptionOrNull() ?: IllegalStateException("تعذر قراءة $path")
                    }
                }
            }
            "github_latest_run" -> {
                val (owner, repo) = repoOf(ctx, args)
                val want = args.optString("conclusion", "success").trim().lowercase().ifBlank { "success" }
                val runs = GitHubClient.listWorkflowRuns(
                    token, owner, repo, 1, null, args.optString("branch"),
                    status = if (want == "any") "" else want
                )
                val run = runs.firstOrNull()
                if (run == null) "لا توجد عملية بناء بحالة «$want» في $owner/$repo" + (args.optString("branch").takeIf { it.isNotBlank() }?.let { " (الفرع $it)" } ?: "") + "."
                else "آخر بناء ($want): #${run.number} ${run.name} [${run.branch}] — ${run.status}/${run.conclusion}\n" +
                    "id=${run.id} · commit=${run.headSha.take(7)} · ${run.createdAt}\n${run.htmlUrl}"
            }
            "github_write_file" -> {
                val (owner, repo) = repoOf(ctx, args)
                val path = req(args, "path")
                val content = args.optString("content")
                ContentGuard.problem(path, null, content)?.let { throw IllegalArgumentException(it) }
                val prep = BranchFlow.prepare(ctx, token, owner, repo, args.optString("branch"))
                val result = GitHubClient.writeFile(
                    token, owner, repo, path, content,
                    args.optString("message", "تحديث من Lion AI"),
                    prep.branch
                )
                val commit = result.optJSONObject("commit")?.optString("html_url").orEmpty()
                listOf("✅ حُفظ $path\n${commit}", prep.note, BranchFlow.afterWrite(ctx, token, owner, repo, prep.branch))
                    .filter { it.isNotBlank() }.joinToString("\n")
            }
            "github_delete_file" -> {
                val (owner, repo) = repoOf(ctx, args)
                val path = req(args, "path")
                val prep = BranchFlow.prepare(ctx, token, owner, repo, args.optString("branch"))
                GitHubClient.deleteFile(
                    token, owner, repo, path,
                    args.optString("message", "حذف من Lion AI"),
                    prep.branch
                )
                listOf("✅ حُذف $path", prep.note, BranchFlow.afterWrite(ctx, token, owner, repo, prep.branch))
                    .filter { it.isNotBlank() }.joinToString("\n")
            }
            "github_list_branches" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.listBranches(token, owner, repo).joinToString("\n") { "• $it" }
            }
            "github_create_branch" -> {
                val (owner, repo) = repoOf(ctx, args)
                val branch = req(args, "branch")
                // الفرع الأساسي موجود أصلاً: محاولة إنشائه خطأ شائع من المزودين الضعاف — رسالة فورية بلا نداء API.
                if (branch == "main" || branch == "master") throw IllegalStateException(
                    "«$branch» هو الفرع الأساسي والموجود أصلاً — لا يُنشأ ولا يُعاد إنشاؤه. " +
                        "إن كان هدفك العمل عليه فادفع إليه مباشرة بتمرير branch=\"$branch\"؛ " +
                        "وإن كان هدفك فرع عمل جديد فأنشئ اسماً مثل feature/… أو bench/…"
                )
                runCatching { GitHubClient.createBranch(token, owner, repo, branch, args.optString("from")) }
                    .getOrElse { err ->
                        val msg = err.message ?: ""
                        if (msg.contains("already exists", ignoreCase = true))
                            // الفرع موجود: إعادة استخدام بدل فشل 422 (نفس سلوك BranchFlow).
                            "ℹ️ الفرع $branch موجود مسبقاً — أعيد استخدامه دون إنشاء: ادفع إليه بتمرير branch=\"$branch\" مباشرة."
                        else throw err
                    }.let { created ->
                        if (created.startsWith("ℹ️")) created else "✅ أُنشئ الفرع $created"
                    }
            }
            "github_list_commits" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.listCommits(token, owner, repo, args.optString("branch"), args.optString("path")).joinToString("\n") { "• $it" }
            }
            "github_list_issues" -> {
                val (owner, repo) = repoOf(ctx, args)
                val issues = GitHubClient.listIssues(token, owner, repo, args.optString("state", "open"))
                if (issues.isEmpty()) "لا توجد Issues." else issues.joinToString("\n") {
                    "#${it.number} [${it.state}] ${it.title} — @${it.user}${if (it.isPull) " (PR)" else ""}"
                }
            }
            "github_create_issue" -> {
                val (owner, repo) = repoOf(ctx, args)
                val labels = args.optJSONArray("labels")?.let { array ->
                    (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
                }.orEmpty()
                val issue = GitHubClient.createIssue(
                    token, owner, repo, req(args, "title"),
                    args.optString("body"), labels
                )
                "✅ أُنشئ Issue #${issue.number}: ${issue.title}\n${issue.htmlUrl}"
            }
            "github_comment_issue" -> {
                val (owner, repo) = repoOf(ctx, args)
                val url = GitHubClient.commentIssue(
                    token, owner, repo, int(args, "number", 0), req(args, "body")
                )
                "✅ أُضيف التعليق\n$url"
            }
            "github_list_prs" -> {
                val (owner, repo) = repoOf(ctx, args)
                val pulls = GitHubClient.listPulls(token, owner, repo, args.optString("state", "open"))
                if (pulls.isEmpty()) "لا توجد Pull Requests." else pulls.joinToString("\n") {
                    "#${it.number} [${it.state}] ${it.title} — ${it.head} → ${it.base} (@${it.user})"
                }
            }
            "github_create_pr" -> {
                val (owner, repo) = repoOf(ctx, args)
                val pr = GitHubClient.createPull(
                    token, owner, repo, req(args, "title"), req(args, "head"),
                    args.optString("base"), args.optString("body"), args.optBoolean("draft", false)
                )
                "✅ أُنشئ PR #${pr.number}: ${pr.title}\n${pr.htmlUrl}"
            }
            "github_search_repos" -> {
                val repos = GitHubClient.searchRepos(token, req(args, "query"), int(args, "per_page", 10))
                if (repos.isEmpty()) "لا نتائج." else repos.joinToString("\n") {
                    "• ${it.fullName} ⭐${it.stars} — ${it.description.take(90)}"
                }
            }
            "github_search_code" -> {
                val results = GitHubClient.searchCode(token, req(args, "query"), int(args, "per_page", 10))
                if (results.isEmpty()) "لا نتائج." else results.joinToString("\n") { "• $it" }
            }
            "github_workflow_runs" -> {
                val (owner, repo) = repoOf(ctx, args)
                val runs = GitHubClient.listWorkflowRuns(token, owner, repo, int(args, "per_page", 10))
                if (runs.isEmpty()) "لا توجد عمليات بناء." else runs.joinToString("\n") {
                    "• #${it.number} ${it.name} [${it.branch}] — ${it.status}/${it.conclusion} (id=${it.id})\n  ${it.htmlUrl}"
                }
            }
            "github_list_workflows" -> {
                val (owner, repo) = repoOf(ctx, args)
                val items = GitHubClient.listWorkflows(token, owner, repo)
                if (items.isEmpty()) "لا توجد workflows." else items.joinToString("\n") { "• ${it.second} — id=${it.first}" }
            }
            "github_workflow_jobs" -> {
                val (owner, repo) = repoOf(ctx, args)
                val jobs = GitHubClient.listRunJobs(token, owner, repo, args.optLong("run_id", 0L))
                if (jobs.isEmpty()) "لا توجد وظائف." else jobs.joinToString("\n\n") { job ->
                    buildString {
                        append("• ").append(job.name).append(" — ").append(job.status).append('/').append(job.conclusion)
                        append(" (id=").append(job.id).append(")\n")
                        job.steps.forEach { (step, result) -> append("   - ").append(step).append(": ").append(result).append('\n') }
                    }.trimEnd()
                }
            }
            "github_job_log" -> {
                val (owner, repo) = repoOf(ctx, args)
                val jobId = args.optLong("job_id", 0L)
                val max = int(args, "max_chars", 12_000).coerceIn(2000, 30_000)
                val log = runCatching { GitHubClient.jobLog(token, owner, repo, jobId) }
                    .getOrElse { _ ->
                        val anns = runCatching { GitHubClient.jobAnnotations(token, owner, repo, jobId) }
                            .getOrDefault(emptyList())
                        if (anns.isEmpty()) "(تعذر جلب السجل، ولم توجد ملاحظات فشل عامة)"
                        else anns.joinToString("\n") { a ->
                            val pos = buildString {
                                if (a.path != null) append(a.path)
                                if (a.startLine != null) append(":${a.startLine}")
                                if (a.endLine != null) append("-${a.endLine}")
                            }.ifBlank { "بدون مسار" }
                            "${a.title?.ifBlank { "فشل" } ?: "فشل"} — ${a.message?.ifBlank { "" } ?: ""} ($pos)"
                        }
                    }
                log.take(max)
            }
            "github_rerun" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.rerunRun(token, owner, repo, args.optLong("run_id", 0L))
                "✅ أُعيد تشغيل البناء"
            }
            "github_cancel" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.cancelRun(token, owner, repo, args.optLong("run_id", 0L))
                "✅ أُلغي البناء"
            }
            "github_dispatch" -> {
                val (owner, repo) = repoOf(ctx, args)
                val inputs = args.optJSONObject("inputs")?.let { obj ->
                    obj.keys().asSequence().associateWith { obj.optString(it) }
                }.orEmpty()
                val wf = args.opt("workflow_id")?.toString()?.trim().orEmpty()
                GitHubClient.dispatchWorkflow(
                    token, owner, repo, wf,
                    args.optString("ref"), inputs
                )
                "✅ بدأ تنفيذ workflow"
            }
            "github_list_artifacts" -> {
                val (owner, repo) = repoOf(ctx, args)
                val artifacts = GitHubClient.listArtifacts(token, owner, repo, args.optLong("run_id", 0L))
                if (artifacts.isEmpty()) "لا توجد مخرجات." else artifacts.joinToString("\n") {
                    "• ${it.name} (${FileTools.formatSize(it.size)}) id=${it.id}${if (it.expired) " — منتهي" else ""}"
                }
            }
            "github_download_artifact" -> {
                val (owner, repo) = repoOf(ctx, args)
                val id = args.optLong("artifact_id", 0L)
                val rawName = args.optString("name").ifBlank { "artifact-$id.zip" }
                val safeName = rawName.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").take(80)
                val target = File(File(FileTools.root(ctx.context), "downloads"), safeName)
                val file = GitHubClient.downloadArtifact(token, owner, repo, id, target)
                "✅ نُزّل ${FileTools.relative(ctx.context, file)} (${FileTools.formatSize(file.length())})"
            }
            "github_clone" -> {
                val (owner, repo) = repoOf(ctx, args)
                val zip = File(File(FileTools.root(ctx.context), "downloads"), "$repo.zip")
                val file = GitHubClient.downloadRepoZip(token, owner, repo, args.optString("ref"), zip)
                val target = args.optString("target").ifBlank { "repos/$owner/$repo" }
                val count = FileTools.extractZip(
                    ctx.context,
                    FileTools.relative(ctx.context, file),
                    target,
                    args.optBoolean("overwrite", true),
                    stripRoot = true
                )
                "✅ نُسخ $owner/$repo إلى $target ($count ملفاً)"
            }
            "github_commit_files" -> {
                val (owner, repo) = repoOf(ctx, args)
                val files = linkedMapOf<String, String>()
                args.optJSONArray("files")?.let { array ->
                    for (index in 0 until array.length()) {
                        val o = array.optJSONObject(index) ?: continue
                        val path = o.optString("path").trim()
                        if (path.isNotBlank()) files[path] = o.optString("content")
                    }
                }
                args.optJSONObject("files")?.let { obj ->
                    obj.keys().forEach { key -> files[key] = obj.optString(key) }
                }
                val deletions = (args.optJSONArray("delete") ?: args.optJSONArray("deletions"))?.let { array ->
                    (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
                }.orEmpty()
                if (files.isEmpty() && deletions.isEmpty()) throw IllegalArgumentException("حدد files أو delete")
                files.forEach { (p, c) -> ContentGuard.problem(p, null, c)?.let { throw IllegalArgumentException(it) } }
                val prep = BranchFlow.prepare(ctx, token, owner, repo, args.optString("branch"))
                val sha = GitHubClient.commitFiles(
                    token, owner, repo, prep.branch,
                    args.optString("message", "تحديث من Lion AI"),
                    files, deletions
                )
                listOf("✅ أُنشئ commit ${sha.take(8)} (${files.size} ملف، ${deletions.size} حذف)", prep.note,
                    BranchFlow.afterWrite(ctx, token, owner, repo, prep.branch))
                    .filter { it.isNotBlank() }.joinToString("\n")
            }
            "github_bootstrap_project" -> {
                val name = req(args, "name")
                val repo = GitHubClient.createRepo(
                    token, name, args.optString("description"),
                    args.optBoolean("private", true), true,
                    args.optString("gitignore"), args.optString("license")
                )
                val (owner, repoName) = GitHubClient.parseFullName(repo.fullName)
                val base = args.optString("base").ifBlank { repo.defaultBranch }
                val branch = args.optString("branch").trim().ifBlank { base }
                if (branch != base) {
                    GitHubClient.createBranch(token, owner, repoName, branch, base)
                }
                val files = linkedMapOf<String, String>()
                args.optJSONArray("files")?.let { array ->
                    for (index in 0 until array.length()) {
                        val o = array.optJSONObject(index) ?: continue
                        val path = o.optString("path").trim()
                        if (path.isNotBlank()) files[path] = o.optString("content")
                    }
                }
                args.optJSONObject("files")?.let { obj ->
                    obj.keys().forEach { key -> files[key] = obj.optString(key) }
                }
                val commit = if (files.isEmpty()) "" else GitHubClient.commitFiles(
                    token, owner, repoName, branch,
                    args.optString("message", "مشروع أولي من Lion AI"), files
                )
                var prUrl = ""
                if (args.optBoolean("open_pr", false) && branch != base) {
                    prUrl = GitHubClient.createPull(
                        token, owner, repoName,
                        args.optString("pr_title", "تهيئة المشروع"),
                        branch, base,
                        args.optString("pr_body", "أُنشئ تلقائياً بواسطة Lion AI.")
                    ).htmlUrl
                }
                buildString {
                    append("✅ أُنشئ المشروع ").append(repo.fullName).append('\n')
                    append("الفرع الأساسي: ").append(base)
                    if (branch != base) append(" | فرع العمل: ").append(branch)
                    append('\n')
                    if (files.isNotEmpty()) {
                        append("الملفات الأولية: ").append(files.size)
                        if (commit.isNotBlank()) append(" (commit ").append(commit.take(8)).append(")")
                        append('\n')
                    }
                    if (prUrl.isNotBlank()) append("PR: ").append(prUrl).append('\n')
                    append(repo.htmlUrl)
                }
            }
            "github_create_repo_from_template" -> {
                val (templateOwner, templateRepo) = GitHubClient.parseFullName(req(args, "template"))
                val repo = GitHubClient.createRepoFromTemplate(
                    token, templateOwner, templateRepo, req(args, "name"),
                    args.optString("description"), args.optBoolean("private", true),
                    args.optBoolean("include_all_branches", false)
                )
                "✅ أُنشئ ${repo.fullName} من القالب $templateOwner/$templateRepo\n${repo.htmlUrl}"
            }

            "connectors_status" -> {
                val list = ConnectorAuth.all.joinToString("\n") { def ->
                    val state = if (ConnectorAuth.isConnected(ctx.prefs, def.id)) "✅ مربوط" else "⚪ غير مربوط"
                    val account = ConnectorAuth.account(ctx.prefs, def.id)
                    "• ${def.icon} ${def.name} — $state${if (account.isNotBlank()) " ($account)" else ""}"
                }
                "الموصلات:\n$list"
            }
            "connectors_test" -> {
                val connected = ConnectorAuth.all.filter { ConnectorAuth.isConnected(ctx.prefs, it.id) }
                if (connected.isEmpty()) "لا توجد موصلات مربوطة بعد. افتح شاشة الموصلات واربط حساباً."
                else {
                    val results = ArrayList<String>(connected.size)
                    for (def in connected) {
                        results.add(
                            try {
                                ConnectorAuth.test(ctx.prefs, def.id)
                            } catch (e: Throwable) {
                                "❌ ${def.name}: ${e.message ?: e.javaClass.simpleName}"
                            }
                        )
                    }
                    results.joinToString("\n")
                }
            }
            "drive_search" -> {
                val query = args.optString("query").ifBlank { args.optString("q") }.trim()
                val id = Connectors.extractDriveId(query)
                when {
                    id != null -> Connectors.driveOpen(ctx, id, int(args, "max_chars", 12_000))
                    query.isBlank() -> Connectors.driveList(ctx, int(args, "max", 20))
                    else -> Connectors.driveSearch(ctx, query, int(args, "max", 10))
                }
            }
            "drive_open" -> Connectors.driveOpen(
                ctx, req(args, "url_or_id"), int(args, "max_chars", 12_000)
            )
            "drive_list" -> Connectors.driveList(
                ctx, int(args, "max", 50), args.optString("folder_id")
            )
            "drive_read" -> Connectors.driveRead(ctx, req(args, "file_id"), int(args, "max_chars", 12_000))
            "drive_download" -> Connectors.driveDownload(
                ctx, req(args, "file_id"), args.optString("name"), args.optString("export_mime")
            )
            "drive_upload" -> Connectors.driveUpload(
                ctx, req(args, "name"), args.optString("path"), args.optString("content"),
                args.optString("mime"), args.optString("folder_id")
            )
            "drive_mkdir" -> Connectors.driveMkdir(ctx, req(args, "name"), args.optString("folder_id"))
            "drive_move" -> Connectors.driveMove(
                ctx, req(args, "file_id"), req(args, "folder_id"), args.optString("name")
            )
            "drive_rename" -> Connectors.driveRename(ctx, req(args, "file_id"), req(args, "name"))
            "drive_copy" -> Connectors.driveCopy(
                ctx, req(args, "file_id"), args.optString("name"), args.optString("folder_id")
            )
            "drive_trash" -> Connectors.driveTrash(
                ctx, req(args, "file_id"), args.optBoolean("permanent", false)
            )
            "drive_meta" -> Connectors.driveMeta(ctx, req(args, "file_id"))
            "drive_update" -> Connectors.driveUpdate(
                ctx, req(args, "file_id"), args.optString("content"),
                args.optString("path"), args.optString("mime")
            )
            "gmail_search" -> Connectors.gmailSearch(ctx, req(args, "query"), int(args, "max", 10))
            "gmail_read" -> Connectors.gmailRead(ctx, req(args, "message_id"), int(args, "max_chars", 12_000))
            "gmail_send" -> Connectors.gmailSend(
                ctx, req(args, "to"), args.optString("subject", "(بدون موضوع)"),
                req(args, "body"), args.optString("cc"), args.optString("bcc"),
                args.optBoolean("html", false), args.optString("from"),
                stringList(args.optJSONArray("attachments")), args.optString("thread_id"),
                args.optString("in_reply_to")
            )
            "gmail_draft" -> Connectors.gmailDraft(
                ctx, req(args, "to"), args.optString("subject", "(بدون موضوع)"),
                req(args, "body"), args.optString("cc"), args.optString("bcc"),
                args.optBoolean("html", false), args.optString("from"),
                stringList(args.optJSONArray("attachments"))
            )
            "gmail_labels" -> Connectors.gmailLabels(ctx)
            "gmail_modify" -> Connectors.gmailModify(
                ctx, req(args, "message_id"),
                stringList(args.optJSONArray("add")), stringList(args.optJSONArray("remove"))
            )
            "gmail_trash" -> Connectors.gmailTrash(
                ctx, req(args, "message_id"), args.optBoolean("permanent", false)
            )
            "gmail_attachment" -> Connectors.gmailAttachment(
                ctx, req(args, "message_id"), req(args, "attachment_id"), args.optString("name")
            )
            "gmail_profile" -> Connectors.gmailProfile(ctx)
            "calendar_list" -> Connectors.calendarList(
                ctx, int(args, "days", 7), int(args, "max", 20), args.optString("calendar_id", "primary")
            )
            "calendar_calendars" -> Connectors.calendarCalendars(ctx)
            "calendar_create" -> Connectors.calendarCreate(
                ctx, req(args, "summary"), req(args, "start"), args.optString("end"),
                args.optString("description"), args.optString("location"), args.optString("timezone"),
                stringList(args.optJSONArray("attendees")), args.optString("calendar_id", "primary")
            )
            "calendar_update" -> Connectors.calendarUpdate(
                ctx, req(args, "event_id"), args.optString("summary"), args.optString("start"),
                args.optString("end"), args.optString("description"), args.optString("location"),
                args.optString("timezone"), args.optString("calendar_id", "primary")
            )
            "calendar_delete" -> Connectors.calendarDelete(
                ctx, req(args, "event_id"), args.optString("calendar_id", "primary")
            )
            "calendar_quick_add" -> Connectors.calendarQuickAdd(ctx, req(args, "text"))
            "notion_search" -> Connectors.notionSearch(ctx, args.optString("query"), int(args, "max", 10))
            "notion_read" -> Connectors.notionRead(ctx, req(args, "page_id"), int(args, "max_chars", 12_000))
            "notion_create" -> Connectors.notionCreate(
                ctx, req(args, "parent_page"), req(args, "title"), req(args, "content")
            )
            "notion_append" -> Connectors.notionAppend(ctx, req(args, "page_id"), req(args, "content"))
            "slack_channels" -> Connectors.slackChannels(ctx, int(args, "max", 50))
            "slack_post" -> Connectors.slackPost(ctx, req(args, "channel"), req(args, "text"))
            "slack_history" -> Connectors.slackHistory(ctx, req(args, "channel"), int(args, "max", 20))
            "connector_get" -> Connectors.genericRequest(ctx, "GET", req(args, "path"), "")
            "connector_request" -> Connectors.genericRequest(
                ctx, args.optString("method", "POST"), req(args, "path"), args.optString("body")
            )

            "web_fetch" -> {
                val page = WebTools.fetch(
                    req(args, "url"),
                    withLinks = args.optBoolean("links", true)
                )
                val maxChars = int(args, "max_chars", 12_000).coerceIn(1000, 30_000)
                buildString {
                    if (page.title.isNotBlank()) append("📄 ").append(page.title).append('\n')
                    append("🔗 ").append(page.finalUrl).append('\n')
                    append("الحجم: ").append(page.bytes).append(" بايت | ").append(page.contentType).append("\n\n")
                    append(page.text.take(maxChars))
                    if (page.text.length > maxChars) append("\n… [اقتُطع النص]")
                    if (page.links.isNotEmpty()) {
                        append("\n\nالروابط (${page.links.size}):\n")
                        page.links.take(40).forEach { (label, url) -> append("- ").append(label).append(" — ").append(url).append('\n') }
                    }
                    if (page.images.isNotEmpty()) {
                        append("\n🖼️ الصور (${page.images.size}):\n")
                        page.images.take(20).forEach { append("- ").append(it).append('\n') }
                    }
                }
            }
            "web_search" -> {
                val results = WebGrounding.search(req(args, "query"))
                if (results.isEmpty()) "لا نتائج." else results.joinToString("\n\n") {
                    "• ${it.title}\n${it.url}\n${it.snippet.take(240)}"
                }
            }
            "web_api" -> {
                val raw = WebTools.httpRequest(
                    req(args, "url"),
                    args.optString("method", "GET"),
                    args.optString("body"),
                    args.optString("content_type", "application/json")
                )
                val pretty = runCatching {
                    val trimmed = raw.trim()
                    if (trimmed.startsWith("[")) org.json.JSONArray(trimmed).toString(2) else JSONObject(trimmed).toString(2)
                }.getOrDefault(raw)
                pretty.take(14_000)
            }
            "web_download" -> {
                val download = WebTools.download(ctx.context, req(args, "url"), args.optString("name"))
                val relative = FileTools.relative(ctx.context, download.file)
                "✅ نُزّل إلى $relative (${download.bytes} بايت)"
            }

            "file_list", "list_dir" -> {
                val entries = FileTools.list(ctx.context, args.optString("path"))
                if (entries.isEmpty()) "المساحة فارغة." else entries.joinToString("\n") {
                    (if (it.directory) "📁 " else "📄 ") + it.path + if (!it.directory) " (${it.size} بايت)" else ""
                }
            }
            "file_search" -> {
                val matches = FileTools.search(
                    ctx.context,
                    req(args, "query"),
                    args.optString("path"),
                    int(args, "max_results", 50).coerceIn(1, 200)
                )
                if (matches.isEmpty()) "لا نتائج." else matches.joinToString("\n") {
                    if (it.line == 0) "• ${it.path}" else "• ${it.path}:${it.line}: ${it.text}"
                }
            }
            "file_read", "read_file" -> {
                val path = req(args, "path")
                // قراءة مجلد بدل فشلها: إرجاع قائمة محتوياته كتلميح يوفّر خطوات على المزود الضعيف.
                val dirHint = runCatching { resolveWorkspace(ctx, path) }.getOrNull()
                    ?.takeIf { it.isDirectory }
                    ?.let { dir ->
                        val entries = FileTools.list(ctx.context, path).take(40)
                        val names = if (entries.isEmpty()) "(مجلد فارغ)" else entries.joinToString("\n") { e ->
                            (if (e.directory) "📁 " else "📄 ") + e.path + if (e.directory) "/" else " (${e.size}B)"
                        }
                        buildString {
                            append("📁 هذا مجلد وليس ملفاً: ").append(FileTools.relative(ctx.context, dir)).append('\n')
                            append("محتوياته المباشرة:\n").append(names).append('\n')
                            append("حدّد ملفاً من القائمة واقرأه بـfile_read، أو استخدم file_tree لرؤية الشجرة كاملة.")
                        }
                    }
                if (dirHint != null) dirHint else {
                    val info = FileTools.read(ctx.context, path)
                    if (info.binary) "${info.path} — ملف ثنائي (${info.size} بايت)" else
                        ContextBuilder.pageLines(
                            info.path + (if (info.truncated) " [الملف أكبر من 1MB: المتاح أول جزء منه فقط]" else ""),
                            info.text, args.optInt("start_line", 0), args.optInt("end_line", 0),
                            args.optInt("max_chars", 20_000).coerceIn(2_000, 60_000), "file_read path=${info.path}"
                        )
                }
            }
            "repo_map" -> {
                val all = FileTools.walk(ctx.context, args.optString("path"), 5000).filter { !it.directory && RepoMap.supports(it.path) }
                if (all.isEmpty()) "لا توجد ملفات شيفرة مدعومة (kt/java/py/js/ts) في هذا المسار." else {
                    val entries = all.take(int(args, "max_files", 200).coerceIn(1, 1000)).mapNotNull { f ->
                        runCatching {
                            val info = FileTools.read(ctx.context, f.path, 400_000)
                            if (info.binary) null else RepoMap.Entry(f.path, info.text.lines().size, RepoMap.signatures(f.path, info.text))
                        }.getOrNull()
                    }
                    RepoMap.render(entries, int(args, "max_chars", 12_000).coerceIn(2_000, 40_000))
                }
            }
            "file_read_many" -> {
                val paths = stringList(args.optJSONArray("paths"))
                if (paths.isEmpty()) throw IllegalArgumentException("أرسل paths كمصفوفة مسارات")
                val max = int(args, "max_chars", 6000).coerceIn(500, 20_000)
                paths.take(12).joinToString("\n\n") { path ->
                    runCatching {
                        val info = FileTools.read(ctx.context, path)
                        "=== ${info.path} (${info.size} بايت${if (info.truncated) "، مقتطع" else ""}) ===\n" +
                            if (info.binary) "[ملف ثنائي]" else ContextBuilder.pageLines(info.path, info.text, 0, 0, max + 2000, "file_read path=${info.path}")
                    }.getOrElse { "=== $path ===\n❌ ${it.message ?: it.javaClass.simpleName}" }
                }
            }
            "file_stat" -> {
                val path = args.optString("path").ifBlank { "" }
                val file = resolveWorkspace(ctx, path)
                if (!file.exists()) throw IllegalArgumentException("المسار غير موجود: $path")
                if (file.isDirectory) {
                    val entries = FileTools.walk(ctx.context, path, maxFiles = 5000)
                    val total = entries.sumOf { it.size }
                    val byExt = entries.groupBy { it.path.substringAfterLast('.', "").lowercase().ifBlank { "بدون امتداد" } }
                        .entries.sortedByDescending { group -> group.value.sumOf { it.size } }.take(8)
                    buildString {
                        append("📁 ").append(FileTools.relative(ctx.context, file)).append('\n')
                        append("الملفات: ").append(entries.size).append('\n')
                        append("الحجم: ").append(FileTools.formatSize(total)).append('\n')
                        append("الامتدادات: ").append(byExt.joinToString("، ") { "${it.key} (${it.value.size})" })
                    }
                } else {
                    val info = FileTools.read(ctx.context, FileTools.relative(ctx.context, file), 2_000_000)
                    val lines = if (info.binary) 0 else info.text.lineSequence().count()
                    buildString {
                        append("📄 ").append(info.path).append('\n')
                        append("النوع: ").append(FileTools.fileType(info.path)).append('\n')
                        FileTools.language(info.path)?.let { append("اللغة: ").append(it).append('\n') }
                        append("الحجم: ").append(FileTools.formatSize(info.size)).append('\n')
                        append("الأسطر: ").append(lines).append('\n')
                        append("ثنائي: ").append(if (info.binary) "نعم" else "لا").append('\n')
                        append("آخر تعديل: ").append(java.time.Instant.ofEpochMilli(file.lastModified()))
                    }
                }
            }
            "file_write", "write_file" -> {
                val path = req(args, "path")
                val content = args.optString("content")
                val existing = runCatching { FileTools.read(ctx.context, path, maxBytes = 4_000_000) }.getOrNull()
                    ?.takeIf { !it.binary }?.text
                ContentGuard.require(path, existing, content, args.optBoolean("allow_shrink", false))
                val entry = FileTools.write(ctx.context, path, content)
                "✅ كُتب ${entry.path} (${entry.size} بايت)"
            }
            "file_delete" -> {
                val ok = FileTools.delete(ctx.context, req(args, "path"), args.optBoolean("recursive", false))
                if (ok) "✅ حُذف" else "لم يوجد الملف"
            }
            "file_mkdir" -> {
                FileTools.mkdir(ctx.context, req(args, "path"))
                "✅ أُنشئ المجلد"
            }
            "file_zip_list" -> {
                val file = resolveWorkspace(ctx, req(args, "path"))
                FileTools.zipList(file).joinToString("\n") { (if (it.directory) "📁 " else "📄 ") + it.path }
            }
            "file_zip_read" -> {
                val file = resolveWorkspace(ctx, req(args, "path"))
                FileTools.zipRead(file, req(args, "entry")).take(14_000)
            }
            "file_zip_create" -> {
                val sources = args.optJSONArray("sources")?.let { array ->
                    (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
                }.orEmpty()
                val entry = FileTools.zipCreate(ctx.context, req(args, "target"), sources)
                "✅ أُنشئ ${entry.path} (${entry.size} بايت)"
            }
            "boot_info" -> BootImageTools.info(ctx.context, req(args, "path"))
            "boot_unpack" -> BootImageTools.unpack(ctx.context, req(args, "path"), args.optString("out_dir"))
            "boot_repack" -> {
                val msg = BootImageTools.repack(ctx.context, req(args, "dir"), args.optString("target"))
                val rel = FileTools.relative(ctx.context, resolveWorkspace(ctx, args.optString("target").ifBlank { "deliverables/boot-new.img" }))
                msg + "\n" + FileDelivery.marker(rel)
            }
            "image_info" -> ImageTools.info(ctx.context, req(args, "path"))
            "image_read" -> ImageTools.read(ctx, args)
            "pdf_info" -> PdfTools.info(ctx.context, req(args, "path"))
            "pdf_read" -> PdfTools.read(ctx.context, req(args, "path"), args.optString("pages"), int(args, "max_chars", 12000).coerceIn(500, 30_000))
            "pdf_merge" -> {
                val msg = PdfTools.merge(ctx.context, stringList(args.optJSONArray("paths")), args.optString("target"))
                val rel = FileTools.relative(ctx.context, resolveWorkspace(ctx, args.optString("target").ifBlank { "deliverables/output.pdf" }.let { if (it.lowercase().endsWith(".pdf")) it else "$it.pdf" }))
                msg + "\n" + FileDelivery.marker(rel)
            }
            "pdf_split" -> {
                val msg = PdfTools.split(ctx.context, req(args, "path"), req(args, "pages"), args.optString("target"))
                val rel = FileTools.relative(ctx.context, resolveWorkspace(ctx, args.optString("target").ifBlank { "deliverables/output.pdf" }.let { if (it.lowercase().endsWith(".pdf")) it else "$it.pdf" }))
                msg + "\n" + FileDelivery.marker(rel)
            }
            "pdf_create" -> {
                val msg = PdfTools.create(ctx.context, req(args, "text"), args.optString("target"))
                val rel = FileTools.relative(ctx.context, resolveWorkspace(ctx, args.optString("target").ifBlank { "deliverables/output.pdf" }.let { if (it.lowercase().endsWith(".pdf")) it else "$it.pdf" }))
                msg + "\n" + FileDelivery.marker(rel)
            }
            "file_present" -> {
                val path = req(args, "path")
                val target = resolveWorkspace(ctx, path)
                if (!target.exists()) throw IllegalArgumentException("غير موجود: $path")
                val rel = FileTools.relative(ctx.context, target)
                if (rel.isBlank() || rel == ".") throw IllegalArgumentException("حدّد ملفاً أو مجلداً فرعياً محدداً")
                val deliver = if (target.isDirectory) {
                    FileTools.zipCreate(ctx.context, "deliverables/" + target.name + ".zip", listOf(rel)).path
                } else {
                    rel
                }
                "✅ جاهز للتنزيل: $deliver\n" + FileDelivery.marker(deliver)
            }
            "file_unzip" -> {
                val count = FileTools.extractZip(
                    ctx.context, req(args, "path"), args.optString("target"),
                    args.optBoolean("overwrite", false)
                )
                "✅ استُخرج $count ملفاً"
            }
            "file_append" -> {
                val entry = FileTools.append(ctx.context, req(args, "path"), args.optString("content"))
                "✅ أُضيف إلى ${entry.path} (${entry.size} بايت)"
            }
            "file_move" -> {
                val entry = FileTools.move(
                    ctx.context, req(args, "from"), req(args, "to"), args.optBoolean("overwrite", false)
                )
                "✅ نُقل إلى ${entry.path}"
            }
            "file_copy" -> {
                val entry = FileTools.copy(
                    ctx.context, req(args, "from"), req(args, "to"), args.optBoolean("overwrite", false)
                )
                "✅ نُسخ إلى ${entry.path}"
            }
            "file_tree" -> {
                // نمشي كل الملفات لنحسب الأعداد بدقة، ونعرض منها فقط max_files (فلا يخمّن النموذج العدد).
                val all = FileTools.walk(ctx.context, args.optString("path"), 5000)
                val shown = all.take(int(args, "max_files", 300).coerceIn(1, 5000))
                if (all.isEmpty()) "المجلد فارغ."
                else shown.joinToString("\n") { (if (it.directory) "📁 " else "📄 ") + it.path + if (!it.directory) " (${it.size})" else "" } +
                    treeFooter(all.map { it.path to it.directory }, shown.size, args.optString("count_suffix"))
            }
            "file_checksum" -> {
                val path = req(args, "path")
                val value = FileTools.checksum(ctx.context, path, args.optString("algorithm", "sha256"))
                "🔐 ${args.optString("algorithm", "sha256").uppercase()} $path\n$value"
            }
            "file_verify" -> IntegrityTools.verify(
                ctx.context,
                args.optString("path"),
                args.optString("algorithm", "sha256"),
                args.optString("baseline"),
                int(args, "max_files", 5000).coerceIn(1, 5000)
            )
            "file_integrity_save" -> IntegrityTools.saveBaseline(
                ctx.context,
                args.optString("path"),
                args.optString("output", "integrity-baseline.json"),
                args.optString("algorithm", "sha256"),
                int(args, "max_files", 5000).coerceIn(1, 5000)
            )
            "file_diff" -> FileTools.diff(
                ctx.context, req(args, "first"), req(args, "second")
            ).take(16_000)

            "db_list" -> DatabaseTools.list(ctx.context).joinToString("\n") { "• $it" }.ifBlank { "لا توجد قواعد بيانات." }
            "db_schema" -> DatabaseTools.schema(ctx.context, req(args, "db"))
            "db_query" -> {
                val sql = req(args, "sql")
                val verb = sql.trim().substringBefore(' ').lowercase()
                if (!ctx.allowWrite && verb !in setOf("select", "pragma", "explain", "with")) {
                    throw IllegalArgumentException("الكتابة في قاعدة البيانات معطّلة. فعّل «السماح بالكتابة» أولاً.")
                }
                DatabaseTools.query(ctx.context, req(args, "db"), sql, int(args, "max_rows", 200))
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
            "secret_scan" -> SecurityTools.scan(ctx.context, args.optString("path"))
            "site_probe" -> WebTools.probe(req(args, "url"))

            "toolchain_status" -> AiTools.toolchainReport(ctx)
            "lion_engine" -> LionEngine.toolAction(ctx, args)
            "toolchain_install" -> {
                if (!ctx.allowWrite) throw IllegalArgumentException("تثبيت الحزم يحتاج «السماح بالكتابة».")
                val pkg = req(args, "package")
                val result = ShellTools.install(ctx.context, pkg, int(args, "timeout_sec", 600))
                (if (result.ok) "✅ " else "❌ ") + "تثبيت $pkg:\n" + result.output
            }
            "tools_catalog" -> catalog(ctx)

            "code_analyze" -> {
                val name = args.optString("name", "code.txt")
                CodeAnalyzer.report(CodeAnalyzer.analyze(name, req(args, "code")))
            }
            "code_analyze_file" -> {
                val path = req(args, "path")
                val info = FileTools.read(ctx.context, path)
                if (info.binary) "الملف ثنائي" else CodeAnalyzer.report(CodeAnalyzer.analyze(path, info.text))
            }
            "code_patch" -> {
                val path = req(args, "path")
                val find = req(args, "find")
                val replace = args.optString("replace")
                val info = FileTools.read(ctx.context, path, maxBytes = 4_000_000)
                if (info.binary) throw IllegalArgumentException("الملف ثنائي ولا يمكن تعديله نصياً")
                val occurrences = Regex.escape(find).let { Regex(it) }.findAll(info.text).count()
                if (occurrences == 0) throw IllegalArgumentException("لم أجد النص المطلوب في $path")
                val updated = if (args.optBoolean("all", false)) info.text.replace(find, replace)
                else info.text.replaceFirst(find, replace)
                runCatching {
                    FileTools.write(ctx.context, ".lion-backup/" + path.replace('/', '_') + ".bak", info.text)
                }
                FileTools.write(ctx.context, path, updated)
                "✅ عُدّل $path ($occurrences موضع) — احتُفظ بنسخة احتياطية"
            }
            "code_review" -> {
                val entries = FileTools.walk(ctx.context, args.optString("path"), int(args, "max_files", 30).coerceIn(1, 100))
                val files = entries.asSequence()
                    .filter { CodeAnalyzer.languageFor(it.path) != "غير معروف" }
                    .mapNotNull { entry ->
                        runCatching {
                            val info = FileTools.read(ctx.context, entry.path)
                            if (info.binary) null else entry.path to info.text
                        }.getOrNull()
                    }
                    .toList()
                if (files.isEmpty()) "لا ملفات كود للمراجعة."
                else CodeAnalyzer.projectReport(files) + "\n\nراجع أيضاً: الأسرار المكشوفة، الاعتماديات غير المثبتة، وعدم معالجة الأخطاء."
            }
            "code_translate" -> {
                val path = args.optString("path")
                val inline = args.optString("text")
                val source = when {
                    path.isNotBlank() -> {
                        val info = FileTools.read(ctx.context, path, 200_000)
                        if (info.binary) return "⚠️ لا يمكن ترجمة ملف ثنائي: $path"
                        info.text
                    }
                    inline.isNotBlank() -> inline
                    else -> return "⚠️ حدّد مسار ملف (path) أو كوداً مباشراً (text)."
                }
                val sourceName = path.substringAfterLast('/').ifBlank {
                    args.optString("name", "inline.txt")
                }
                val target = args.optString("to")
                val code = CodeTranslator.translate(
                    ctx, source, sourceName, target, args.optString("notes")
                )
                if (code.startsWith("⚠️")) code
                else """${CodeTranslator.languageOf(sourceName)} → ${CodeTranslator.canonical(target)}

```
$code
```"""
            }
            "code_translate_save" -> {
                val path = args.optString("path")
                val inline = args.optString("text")
                val source = when {
                    path.isNotBlank() -> {
                        val info = FileTools.read(ctx.context, path, 200_000)
                        if (info.binary) return "⚠️ لا يمكن ترجمة ملف ثنائي: $path"
                        info.text
                    }
                    inline.isNotBlank() -> inline
                    else -> return "⚠️ حدّد مسار ملف (path) أو كوداً مباشراً (text)."
                }
                val sourceName = path.substringAfterLast('/').ifBlank {
                    args.optString("name", "inline.txt")
                }
                val target = args.optString("to")
                val out = args.optString("out").ifBlank { CodeTranslator.outputPath(path, target) }
                if (path.isNotBlank() && out == path) {
                    return "⚠️ مسار الناتج مطابق للمصدر. حدّد out مختلفاً لحماية الملف الأصلي."
                }
                val code = CodeTranslator.translate(
                    ctx, source, sourceName, target, args.optString("notes")
                )
                if (code.startsWith("⚠️")) code
                else {
                    val entry = FileTools.write(ctx.context, out, code.trimEnd() + "\n")
                    "✅ ترجمت ${CodeTranslator.canonical(target)} وحفظت ${entry.path} (${entry.size} بايت). " +
                        "راجعه ثم استخدم code_analyze_file للتحقق."
                }
            }
            "dependency_audit" -> DependencyAudit.audit(
                ctx.context,
                args.optString("path"),
                args.optBoolean("online", true),
                int(args, "max_files", 5000).coerceIn(1, 5000)
            )
            "library_versions" -> {
                val name = args.optString("name")
                if (name.isNotBlank()) {
                    LibraryAudit.lookupText(
                        args.optString("ecosystem", "npm"),
                        name,
                        args.optString("current_version"),
                        args.optBoolean("online", true)
                    )
                } else {
                    LibraryAudit.audit(
                        ctx.context,
                        args.optString("path"),
                        int(args, "max", 12),
                        args.optBoolean("online", true)
                    )
                }
            }
            "build_diagnose" -> {
                val text = args.optString("text")
                val file = args.optString("file")
                val raw = when {
                    text.isNotBlank() -> text
                    file.isNotBlank() -> FileTools.read(ctx.context, file, 3_000_000).text
                    else -> {
                        val (owner, repo) = repoOf(ctx, args)
                        var runId = args.optLong("run_id", 0L)
                        if (runId <= 0L) {
                            val runs = GitHubClient.listWorkflowRuns(token, owner, repo, 15)
                            runId = runs.firstOrNull { it.conclusion == "failure" }?.id ?: runs.firstOrNull()?.id ?: 0L
                        }
                        if (runId <= 0L) throw IllegalArgumentException("لا توجد عمليات بناء لهذا المستودع")
                        val jobs = GitHubClient.listRunJobs(token, owner, repo, runId)
                        val failing = jobs.filter { it.conclusion == "failure" }.ifEmpty { jobs }
                        // الأخطاء في ذيل سجل Gradle: نقرأ آخر 500KB فقط ونكتفي بثلاث مهام فاشلة كي لا تنتهي المهلة.
                        failing.take(3).joinToString("\n") { job ->
                            runCatching { GitHubClient.jobLogTail(token, owner, repo, job.id, 500_000) }
                                .getOrDefault("")
                                .ifBlank {
                                    runCatching { GitHubClient.jobAnnotations(token, owner, repo, job.id) }
                                        .getOrDefault(emptyList())
                                        .joinToString("\n") { a ->
                                            "${a.path.orEmpty()}:${a.startLine ?: 0} — ${a.title.orEmpty()} ${a.message.orEmpty()}".trim()
                                        }
                                }
                        }
                    }
                }
                BuildDiagnose.report(ctx.context, raw)
            }
            "code_doctor" -> CodeDoctor.report(
                ctx.context,
                ctx.prefs,
                args.optString("path"),
                ctx.chatId,
                args.optBoolean("online", false),
                int(args, "max_files", 3000).coerceIn(1, 5000)
            )
            "code_project_analyze" -> {
                val root = FileTools.walk(ctx.context, args.optString("path"), maxFiles = 1500)
                val max = int(args, "max_files", 80).coerceIn(1, 300)
                val files = root.asSequence()
                    .filter { CodeAnalyzer.languageFor(it.path) != "غير معروف" }
                    .take(max)
                    .mapNotNull { entry ->
                        runCatching {
                            val info = FileTools.read(ctx.context, entry.path)
                            if (info.binary) null else entry.path to info.text
                        }.getOrNull()
                    }
                    .toList()
                if (files.isEmpty()) "لا ملفات كود قابلة للتحليل." else CodeAnalyzer.projectReport(files)
            }

            "util_json" -> {
                val raw = req(args, "text").trim()
                val indent = int(args, "indent", 2).coerceIn(0, 8)
                runCatching {
                    if (raw.startsWith("[")) org.json.JSONArray(raw).toString(indent)
                    else JSONObject(raw).toString(indent)
                }.getOrElse { "❌ JSON غير صالح: ${it.message}" }
            }
            "util_base64" -> {
                val text = req(args, "text")
                if (args.optString("mode", "encode") == "decode") {
                    runCatching { String(android.util.Base64.decode(text, android.util.Base64.DEFAULT), Charsets.UTF_8) }
                        .getOrElse { "❌ Base64 غير صالح" }
                } else {
                    android.util.Base64.encodeToString(text.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                }
            }
            "util_hash" -> {
                val algorithm = when (args.optString("algorithm", "sha256").lowercase()) {
                    "md5" -> "MD5"
                    "sha1", "sha-1" -> "SHA-1"
                    else -> "SHA-256"
                }
                val digest = MessageDigest.getInstance(algorithm)
                digest.digest(req(args, "text").toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
            }
            "util_url" -> {
                val text = req(args, "text")
                if (args.optString("mode", "encode") == "decode") {
                    WebTools.decodeUrl(text)
                } else {
                    java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
                }
            }
            "util_regex" -> {
                val regex = Regex(req(args, "pattern"), if (args.optBoolean("ignore_case", false)) setOf(RegexOption.IGNORE_CASE) else emptySet())
                val matches = regex.findAll(req(args, "text")).take(100).toList()
                if (matches.isEmpty()) "لا نتائج." else matches.joinToString("\n") { match ->
                    "• ${match.value}" + runCatching { " (${match.range.first}..${match.range.last})" }.getOrDefault("")
                }
            }
            "util_uuid" -> UUID.randomUUID().toString()
            "util_timestamp" -> {
                val now = System.currentTimeMillis()
                "Unix ms: $now\nUnix s: ${now / 1000}\nISO: ${java.time.Instant.ofEpochMilli(now)}"
            }
            "util_jwt" -> {
                val token = req(args, "token").removePrefix("Bearer ").trim()
                val parts = token.split('.')
                if (parts.size < 2) throw IllegalArgumentException("JWT غير صالح")
                fun decode(part: String): String = String(
                    java.util.Base64.getUrlDecoder().decode(part + "=".repeat((4 - part.length % 4) % 4)),
                    Charsets.UTF_8
                )
                val header = decode(parts[0])
                val payload = decode(parts[1])
                val exp = runCatching { JSONObject(payload).optLong("exp", 0L) }.getOrDefault(0L)
                val expiry = if (exp > 0) java.time.Instant.ofEpochSecond(exp).toString() else "غير محدد"
                "Header:\n$header\n\nPayload:\n$payload\n\nExpiry: $expiry"
            }
            "util_cron" -> {
                val cron = req(args, "cron").trim().split(Regex("\\s+"))
                if (cron.size != 5) throw IllegalArgumentException("Cron يجب أن يكون 5 حقول")
                val next = com.lion.ai.UtilTools.nextCron(cron)
                "التعبير: ${cron.joinToString(" ")}\n" + com.lion.ai.UtilTools.describeCron(cron) +
                    if (next != null) "\nأقرب تنفيذ (تقريبي): $next" else ""
            }
            "util_diff" -> com.lion.ai.UtilTools.diffText(req(args, "first"), req(args, "second")).take(16_000)
            "util_csv" -> com.lion.ai.UtilTools.csv(req(args, "text"), args.optString("query"))
            "util_slug" -> req(args, "text")
                .lowercase()
                .replace(Regex("[^\\p{L}\\p{N}]+"), "-")
                .trim('-')
                .take(80)
                .ifBlank { "item" }
            "util_color" -> com.lion.ai.UtilTools.color(req(args, "color"))
            "util_regex_replace" -> {
                val options = if (args.optBoolean("ignore_case", false)) setOf(RegexOption.IGNORE_CASE) else emptySet()
                Regex(req(args, "pattern"), options)
                    .replace(req(args, "text"), args.optString("replacement"))
                    .take(16_000)
            }
            "tools_request_access" -> throw IllegalStateException("طلب الوصول يحتاج جلسة وكيل تفاعلية وبطاقة قرار؛ لم تُمنح أي صلاحية")
            "tools_schema" -> {
                val raw = args.optString("group").trim().lowercase()
                val group = schemaGroup(args)
                if (group == null && raw.isBlank()) {
                    groupsOverview()
                } else {
                    val target = group ?: throw IllegalArgumentException(
                        "مجموعة غير معروفة. المتاح: " + ToolGroup.values().joinToString(", ") { it.id }
                    )
                    spec(setOf(target), ctx.prefs).ifBlank {
                        "لا أدوات متاحة في «${target.id}» حالياً. قد تحتاج ربط موصل أو تفعيل الأدوات من الإعدادات."
                    }
                }
            }
            "todo_write" -> {
                val list = TodoPlan.parse(args.optJSONArray("items"))
                TodoPlan.save(ctx.prefs, ctx.chatId, list)
                TodoPlan.render(list)
            }
            "tools_groups" -> buildString {
                append("حالة الأدوات\n")
                append("إذن التعديل لهذه المهمة: ").append(if (ctx.writeAuthorized) "ممنوح" else "غير ممنوح").append('\n')
                append("التشغيل التلقائي: ").append(if (agentEnabled(ctx.prefs)) "مفعّل" else "متوقف").append('\n')
                append("الكتابة والتنفيذ: ").append(if (ctx.allowWrite) "مسموح" else "معطّل").append('\n')
                ToolGroup.values().forEach { group ->
                    val count = defs.count { def ->
                        def.group == group && (def.connector == null || ConnectorAuth.isConnected(ctx.prefs, def.connector))
                    }
                    append("• ").append(group.icon).append(' ').append(group.label)
                        .append(" (").append(group.id).append("): ").append(count).append(" أداة")
                    if (group == ToolGroup.COMMS) {
                        append(" — إشعارات: ")
                            .append(if (NotificationAccess.isEnabled(ctx.context)) "مفعّلة" else "غير مفعّلة")
                    }
                    append('\n')
                }
                append("\nالموصلات المربوطة: ")
                    .append(ConnectorAuth.all.filter { ConnectorAuth.isConnected(ctx.prefs, it.id) }
                        .joinToString("، ") { it.name }.ifBlank { "لا شيء" })
            }
            "github_push_workspace" -> {
                val (owner, repo) = repoOf(ctx, args)
                val path = args.optString("path").trim().ifBlank { "repos/$owner/$repo" }
                val dir = resolveWorkspace(ctx, path)
                if (!dir.isDirectory) throw IllegalArgumentException("المسار ليس مجلداً: $path")
                if (File(dir, "repos").isDirectory) {
                    throw IllegalArgumentException(
                        "⛔ هذا جذر مساحة العمل ويحوي مشاريع أخرى (repos/…). حدّد مجلد المستودع نفسه، مثل repos/$owner/$repo."
                    )
                }
                val dry = args.optBoolean("dry_run", false)
                val prep = if (dry) BranchFlow.Prep(args.optString("branch"), "")
                    else BranchFlow.prepare(ctx, token, owner, repo, args.optString("branch"))
                val pushed = GitHubClient.commitWorkspace(
                    token, owner, repo,
                    branch = prep.branch,
                    message = args.optString("message", "تحديث من Lion AI"),
                    localRoot = dir,
                    deleteMissing = args.optBoolean("delete_missing", false),
                    dryRun = dry,
                    confirmLarge = args.optBoolean("confirm_large", false)
                )
                if (dry) pushed else listOf(pushed, prep.note, BranchFlow.afterWrite(ctx, token, owner, repo, prep.branch))
                    .filter { it.isNotBlank() }.joinToString("\n")
            }
            "github_get_run" -> {
                val (owner, repo) = repoOf(ctx, args)
                var runId = args.optLong("run_id", 0L)
                if (runId <= 0L) {
                    // run_id اختياري: نأخذ أحدث عملية (على الفرع إن حُدد) بدل رفض النداء وإدخال النموذج في حلقة استكشاف.
                    runId = GitHubClient.listWorkflowRuns(token, owner, repo, 5, branch = args.optString("branch").trim())
                        .firstOrNull()?.id ?: 0L
                    if (runId <= 0L) throw IllegalArgumentException("لا توجد عمليات بناء لهذا المستودع")
                }
                val run = GitHubClient.getWorkflowRun(token, owner, repo, runId)
                runSummary(run) + "\n" + GitHubClient.listRunJobs(token, owner, repo, run.id)
                    .joinToString("\n") { "• ${it.name}: ${it.status}/${it.conclusion}" }
            }
            "github_wait_run" -> {
                val (owner, repo) = repoOf(ctx, args)
                val timeout = int(args, "timeout_sec", 420).coerceIn(30, 900)
                val interval = int(args, "interval_sec", 10).coerceIn(5, 60)
                val branch = args.optString("branch").ifBlank { BranchFlow.current(ctx.prefs, ctx, owner, repo) }
                val requestedId = args.optLong("run_id", 0L)
                val started = System.currentTimeMillis()
                // الجولة 7: التطبيق يمرر زمن دفعه الفعلي (after_epoch) فلا يفوت البناء المرتبط بالدفع إن تأخر الانتظار.
                val afterMs = if (args.has("after_epoch")) args.optLong("after_epoch", 0L) else started - 120_000
                var run: GitHubClient.WorkflowRun? = if (requestedId > 0) {
                    GitHubClient.getWorkflowRun(token, owner, repo, requestedId)
                } else {
                    null
                }
                if (run == null) {
                    while (run == null && System.currentTimeMillis() - started < 90_000) {
                        run = GitHubClient.listWorkflowRuns(
                            token, owner, repo, perPage = 15, branch = branch
                        ).firstOrNull { isoEpoch(it.createdAt) >= afterMs }
                        if (run == null) kotlinx.coroutines.delay(5_000)
                    }
                }
                val target = run ?: throw IllegalStateException(
                    "لم أجد عملية بناء حديثة على الفرع ${branch.ifBlank { "الافتراضي" }} بعد الدفع. " +
                        "تذكّر: ملفات build.yml عادة تشغّل البناء على الفرع الأساسي وطلبات السحب فقط، " +
                        "ففروع العمل مثل bench/ لا تُبنى تلقائياً. " +
                        "افحص مشغّلات on: في .github/workflows/build.yml، " +
                        "أو أطلق البناء يدوياً بـgithub_dispatch (يتطلب workflow_dispatch في build.yml)، " +
                        "أو أنشئ Pull Request ليُبنى تلقائياً."
                )
                var current = target
                while (current.status != "completed" && System.currentTimeMillis() - started < timeout * 1000L) {
                    kotlinx.coroutines.delay(interval * 1000L)
                    current = GitHubClient.getWorkflowRun(token, owner, repo, current.id)
                }
                if (current.status != "completed") {
                    return "⏳ البناء #${current.number} ما زال ${current.status}.\n${runSummary(current)}"
                }
                val artifacts = runCatching {
                    GitHubClient.listArtifacts(token, owner, repo, current.id)
                }.getOrDefault(emptyList())
                if (current.conclusion == "success") {
                    val minutes = (System.currentTimeMillis() - started) / 1000
                    var delivered = ""
                    artifacts.firstOrNull { !it.expired }?.let { art ->
                        runCatching {
                            val safe = art.name.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").take(80).ifBlank { "artifact" }
                            val target = File(File(FileTools.root(ctx.context), "downloads"), if (safe.contains('.')) safe else "$safe.zip")
                            val file = GitHubClient.downloadArtifact(token, owner, repo, art.id, target)
                            delivered = "\nنُزّل المخرج «${art.name}» (${FileTools.formatSize(file.length())}) وهو جاهز للتنزيل:\n" +
                                FileDelivery.marker(FileTools.relative(ctx.context, file))
                        }.onFailure { delivered = "\n⚠️ نجح البناء لكن تعذّر تنزيل المخرج تلقائياً (${it.message?.take(80)}). استخدم github_download_artifact id=${art.id}." }
                    }
                    return buildString {
                        append("✅ نجح البناء #${current.number} خلال ${minutes} ثانية تقريباً.\n")
                        append("صفحة البناء: ").append(current.htmlUrl).append('\n')
                        append("🌿 الفرع: ").append(current.branch).append(" · الإصدار: ").append(current.headSha.take(7))
                        append(delivered)
                        if (artifacts.isEmpty()) append("\nلم ينتج هذا البناء ملفات للتنزيل.")
                        append("\n\nقدّم للمستخدم الآن: ما نجح، رابط البناء أعلاه، وبطاقة التنزيل إن وُجدت. لا تلصق محتوى الملف.")
                    }
                }
                val jobs = GitHubClient.listRunJobs(token, owner, repo, current.id)
                val failed = jobs.filter { it.conclusion !in setOf("success", "skipped", "neutral", "") }
                val logs = failed.take(3).joinToString("\n\n") { job ->
                    val text = runCatching {
                        GitHubClient.jobLog(token, owner, repo, job.id, 12_000)
                    }.getOrDefault("(تعذر جلب السجل)")
                    "===== ${job.name} (${job.conclusion}) =====\n$text"
                }
                buildString {
                    append("❌ فشل البناء #${current.number} (${current.conclusion}).\n")
                    append("🔗 ").append(current.htmlUrl).append('\n')
                    append(runSummary(current)).append('\n')
                    append(failed.joinToString("\n") { "• ${it.name}: ${it.conclusion}" })
                    if (logs.isNotBlank()) append("\n\nسجل الفشل:\n").append(logs.take(16_000))
                    append("\n\nاشرح للمستخدم بإيجاز: أين فشل البناء (الخطوة والملف والسطر) وما السبب، ثم أخبره أنك تصلحه الآن، أصلح السبب وأعد الرفع والبناء حتى ينجح. يمكنك أيضاً github_rerun أو github_job_log.")
                }
            }
            "github_run_logs" -> {
                val (owner, repo) = repoOf(ctx, args)
                val runId = args.optLong("run_id")
                val max = int(args, "max_chars", 12_000).coerceIn(2_000, 16_000)
                val jobs = GitHubClient.listRunJobs(token, owner, repo, runId)
                if (jobs.isEmpty()) "لا وظائف لهذه العملية."
                else jobs.joinToString("\n\n") { job ->
                    "===== ${job.name}: ${job.status}/${job.conclusion} =====\n" +
                        runCatching { GitHubClient.jobLog(token, owner, repo, job.id, max) }
                            .getOrElse { _ ->
                                val anns = runCatching { GitHubClient.jobAnnotations(token, owner, repo, job.id) }
                                    .getOrDefault(emptyList())
                                if (anns.isEmpty()) "(تعذر جلب السجل، ولم توجد ملاحظات فشل عامة)"
                                else anns.joinToString("\n") { a ->
                                    val pos = buildString {
                                        if (a.path != null) append(a.path)
                                        if (a.startLine != null) append(":${a.startLine}")
                                        if (a.endLine != null) append("-${a.endLine}")
                                    }.ifBlank { "بدون مسار" }
                                    "${a.title?.ifBlank { "فشل" } ?: "فشل"} — ${a.message?.ifBlank { "" } ?: ""} ($pos)"
                                }
                            }
                }.take(16_000)
            }
            "github_compare" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.compare(token, owner, repo, req(args, "base"), req(args, "head"))
            }
            "github_pr_files" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.pullFiles(token, owner, repo, args.optInt("number"))
            }
            "github_merge_pr" -> {
                val (owner, repo) = repoOf(ctx, args)
                BranchFlow.mergeGate(ctx, token, owner, repo, args.optInt("number"))?.let { return it }
                GitHubClient.mergePull(
                    token, owner, repo, args.optInt("number"),
                    args.optString("commit_title"), args.optString("method", "merge")
                ).also { BranchFlow.afterMerge(ctx, owner, repo) }
            }
            "github_review_pr" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.reviewPull(
                    token, owner, repo, args.optInt("number"),
                    args.optString("event", "COMMENT"), args.optString("body")
                )
            }
            "github_close_issue" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.closeIssue(token, owner, repo, args.optInt("number"))
            }
            "github_get_pr" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.getPull(token, owner, repo, args.optInt("number"))
            }
            "github_pr_checks" -> {
                val (owner, repo) = repoOf(ctx, args)
                val number = args.optInt("number", 0)
                val ref = args.optString("ref").trim().ifBlank { GitHubClient.pullHeadSha(token, owner, repo, number) }
                if (ref.isBlank()) throw IllegalArgumentException("تعذّر تحديد المرجع: تأكد من رقم الـPR أو مرّر ref")
                GitHubClient.checkRuns(token, owner, repo, ref)
            }
            "github_get_commit" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.getCommit(token, owner, repo, req(args, "ref"))
            }
            "github_list_comments" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.commentsText(token, owner, repo, args.optInt("number"))
            }
            "github_list_releases" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.listReleases(token, owner, repo)
            }
            "github_rerun_failed" -> {
                val (owner, repo) = repoOf(ctx, args)
                var runId = args.optLong("run_id", 0L)
                if (runId <= 0L) {
                    runId = GitHubClient.listWorkflowRuns(token, owner, repo, 15, branch = args.optString("branch").trim())
                        .firstOrNull { it.conclusion == "failure" }?.id ?: 0L
                    if (runId <= 0L) throw IllegalArgumentException("لا توجد عملية فاشلة لإعادة تشغيلها")
                }
                GitHubClient.rerunFailedJobs(token, owner, repo, runId)
                "✅ أُعيد تشغيل المهام الفاشلة في العملية $runId. تابعها بـ github_wait_run run_id=$runId"
            }
            "github_update_pr" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.updatePull(
                    token, owner, repo, args.optInt("number"),
                    title = args.optString("title").trim(),
                    body = if (args.has("body") && args.optString("body").isNotBlank()) args.optString("body") else null,
                    state = args.optString("state").trim().lowercase(),
                    base = args.optString("base").trim()
                )
            }
            "github_update_issue" -> {
                val (owner, repo) = repoOf(ctx, args)
                fun list(key: String): List<String>? {
                    val array = args.optJSONArray(key)
                    if (array != null) return (0 until array.length()).mapNotNull { array.optString(it).trim().takeIf { v -> v.isNotBlank() } }
                    return args.optString(key).trim().takeIf { it.isNotBlank() }?.split(',')?.map { it.trim() }
                }
                GitHubClient.updateIssue(
                    token, owner, repo, args.optInt("number"),
                    title = args.optString("title").trim(),
                    body = if (args.has("body") && args.optString("body").isNotBlank()) args.optString("body") else null,
                    state = args.optString("state").trim().lowercase(),
                    labels = list("labels"),
                    assignees = list("assignees")
                )
            }
            "github_cleanup_runs" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.cleanupRuns(
                    token, owner, repo,
                    keep = int(args, "keep", 20).coerceIn(0, 500),
                    olderThanDays = int(args, "older_than_days", 14).coerceIn(0, 3650),
                    dryRun = args.optBoolean("dry_run", true)
                )
            }
            "github_list_tags" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.listTags(token, owner, repo).joinToString("\n").ifBlank { "لا وسوم." }
            }
            "github_create_tag" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.createTag(token, owner, repo, req(args, "name"), args.optString("from"))
            }
            "github_create_release" -> {
                val (owner, repo) = repoOf(ctx, args)
                GitHubClient.createRelease(
                    token, owner, repo, req(args, "tag"), args.optString("name"),
                    args.optString("body"), args.optBoolean("draft", false), args.optBoolean("prerelease", false)
                )
            }
            "github_delete_branch" -> {
                val (owner, repo) = repoOf(ctx, args)
                val branch = req(args, "branch")
                GitHubClient.deleteBranch(token, owner, repo, branch)
                "✅ حُذف الفرع $branch"
            }
            "github_delete_branches" -> {
                val (owner, repo) = repoOf(ctx, args)
                fun names(key: String): List<String> {
                    val array = args.optJSONArray(key) ?: return args.optString(key).trim()
                        .takeIf { it.isNotBlank() }?.split(',')?.map { it.trim() }.orEmpty()
                    return (0 until array.length()).mapNotNull { index ->
                        array.optString(index).trim().takeIf { it.isNotBlank() }
                    }
                }
                val branches = names("branches") + names("branch")
                val keep = names("keep") + names("protected")
                val prefix = args.optString("prefix").trim()
                val pattern = args.optString("pattern").ifBlank { args.optString("regex") }.trim()
                if (branches.isEmpty() && prefix.isBlank() && pattern.isBlank()) {
                    throw IllegalArgumentException("حدد أسماء الفروع في branches، أو بادئة prefix، أو نمطاً pattern")
                }
                val dryRun = args.optBoolean("dry_run", false) || args.optBoolean("dryRun", false)
                val results = GitHubClient.deleteBranches(
                    token, owner, repo, branches, prefix, pattern, keep, dryRun
                )
                if (results.isEmpty()) "لا توجد فروع مطابقة للحذف."
                else buildString {
                    val deleted = results.count { it.deleted }
                    append(if (dryRun) "تجربة جافة (لم يُحذف شيء): " else "نتيجة الحذف: ")
                        .append("$deleted حُذف من ").append(results.size).append(" فرعاً\n")
                    results.forEach { item ->
                        append(if (item.deleted) "• ✅ " else "• ⏭️ ").append(item.branch)
                        if (item.note.isNotBlank()) append(" — ").append(item.note)
                        append('\n')
                    }
                    if (dryRun) append("\nأعد التنفيذ بـ dry_run=false للحذف الفعلي.")
                }.trim()
            }
            "file_edit" -> {
                val path = req(args, "path")
                val info = FileTools.read(ctx.context, path, maxBytes = 4_000_000)
                if (info.binary) throw IllegalArgumentException("الملف ثنائي ولا يمكن تعديله نصياً")
                if (!args.has("new")) throw IllegalArgumentException("الحقل new مطلوب (نص فارغ للحذف).")
                val edited = TextEdit.replace(info.text, req(args, "old"), args.optString("new", ""), args.optBoolean("replace_all", false))
                if (args.optBoolean("backup", true)) {
                    runCatching { FileTools.write(ctx.context, ".lion-backup/" + path.replace('/', '_') + ".bak", info.text) }
                }
                FileTools.write(ctx.context, path, edited.text)
                "✅ عُدِّل $path — ${edited.count} موضع"
            }
            "file_apply_patch" -> {
                val path = req(args, "path")
                val info = FileTools.read(ctx.context, path, maxBytes = 4_000_000)
                if (info.binary) throw IllegalArgumentException("الملف ثنائي ولا يمكن تعديله نصياً")
                val applied = try {
                    UnifiedDiff.apply(info.text, req(args, "patch"))
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException((e.message ?: "فشل الـ patch") +
                        "\nلا تكرر patch: استخدم file_edit بنص الموضع الحالي حرفياً (old) والجديد (new)، بعد قراءة الملف بنطاق الأسطر.")
                }
                if (args.optBoolean("backup", true)) {
                    runCatching {
                        FileTools.write(ctx.context, ".lion-backup/" + path.replace('/', '_') + ".bak", info.text)
                    }
                }
                FileTools.write(ctx.context, path, applied.text)
                "✅ طُبّق الـ patch على $path — +${applied.added}/-${applied.removed} (${applied.hunks} hunk)"
            }
            "telegram_status" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val me = TelegramClient.getMe(bot)
                buildString {
                    append("🤖 ").append(TelegramClient.formatUser(me))
                    if (me.optString("username").isNotBlank()) append(" — @").append(me.optString("username"))
                    append("\nid: ").append(me.optLong("id"))
                    append("\ngroups: ").append(me.optBoolean("can_join_groups"))
                    append(" · read_all_group_messages: ").append(me.optBoolean("can_read_all_group_messages"))
                    append(" · inline: ").append(me.optBoolean("supports_inline_queries"))
                }
            }
            "telegram_updates" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val saved = ctx.prefs.getLong("telegram_update_offset", 0L)
                val offset = if (args.has("offset") && args.optLong("offset") > 0) args.optLong("offset") else saved
                val updates = TelegramClient.getUpdates(bot, offset, int(args, "limit", 50).coerceIn(1, 100), 0)
                if (updates.length() == 0) {
                    "لا تحديثات جديدة. إن كان Webhook مفعّلاً فاحذفه أولاً (telegram_webhook_delete) ليصل polling."
                } else {
                    var maxId = offset
                    val lines = (0 until updates.length()).mapNotNull { index ->
                        val update = updates.optJSONObject(index) ?: return@mapNotNull null
                        maxId = maxOf(maxId, update.optLong("update_id") + 1)
                        telegramUpdateLine(update)
                    }
                    ctx.prefs.edit().putLong("telegram_update_offset", maxId).apply()
                    "آخر ${lines.size} تحديث (offset التالي: $maxId):\n" + lines.joinToString("\n")
                }
            }
            "telegram_send" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val message = TelegramClient.sendMessage(
                    bot, req(args, "chat_id"), req(args, "text"),
                    args.optString("parse_mode"), args.optLong("reply_to", 0L),
                    args.optBoolean("disable_preview", false), args.optLong("thread_id", 0L)
                )
                "✅ أُرسلت إلى ${message.optJSONObject("chat")?.optString("title") ?: req(args, "chat_id")} — " +
                    "message_id=${message.optLong("message_id")}"
            }
            "telegram_send_media" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val path = args.optString("path").trim()
                val file = if (path.isNotBlank()) resolveWorkspace(ctx, path) else null
                val message = TelegramClient.sendMedia(
                    bot, req(args, "chat_id"), args.optString("type", "photo"),
                    file, args.optString("url"), args.optString("caption"),
                    args.optString("parse_mode"), args.optLong("reply_to", 0L), args.optLong("thread_id", 0L)
                )
                "✅ أُرسلت الوسائط — message_id=${message.optLong("message_id")}"
            }
            "telegram_edit" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val result = TelegramClient.editMessageText(
                    bot, req(args, "chat_id"), args.optLong("message_id"), req(args, "text"),
                    args.optString("parse_mode")
                )
                "✅ عُدّلت الرسالة ${result.optLong("message_id")}"
            }
            "telegram_delete" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                TelegramClient.deleteMessage(bot, req(args, "chat_id"), args.optLong("message_id"))
                "✅ حُذفت الرسالة"
            }
            "telegram_forward" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val result = TelegramClient.forwardMessage(
                    bot, req(args, "chat_id"), req(args, "from_chat_id"), args.optLong("message_id")
                )
                "✅ حُوّلت الرسالة — message_id=${result.optLong("message_id")}"
            }
            "telegram_pin" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                TelegramClient.pinMessage(
                    bot, req(args, "chat_id"), args.optLong("message_id"), args.optBoolean("notify", false)
                )
                "✅ ثُبّتت الرسالة"
            }
            "telegram_chat_info" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val chat = TelegramClient.getChat(bot, req(args, "chat_id"))
                val members = runCatching { TelegramClient.getChatMemberCount(bot, req(args, "chat_id")) }.getOrDefault(0)
                buildString {
                    append("💬 ").append(chat.optString("title").ifBlank { TelegramClient.formatUser(chat) })
                    append("\ntype: ").append(chat.optString("type"))
                    append(" · id: ").append(chat.optLong("id"))
                    if (chat.optString("username").isNotBlank()) append(" · @").append(chat.optString("username"))
                    if (members > 0) append(" · members: ").append(members)
                    if (chat.optString("description").isNotBlank()) {
                        append("\n").append(chat.optString("description").take(1200))
                    }
                }
            }
            "telegram_members" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val admins = TelegramClient.getChatAdministrators(bot, req(args, "chat_id"))
                if (admins.length() == 0) "لا مشرفين أو البوت ليس مشرفاً."
                else (0 until admins.length()).joinToString("\n") { index ->
                    val item = admins.optJSONObject(index) ?: return@joinToString ""
                    "• ${TelegramClient.formatUser(item.optJSONObject("user"))} — ${item.optString("status")}"
                }
            }
            "telegram_file_download" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val name = args.optString("name").ifBlank { "telegram-file.bin" }.replace('/', '_')
                val target = resolveWorkspace(ctx, "downloads/$name")
                val file = TelegramClient.downloadFile(bot, req(args, "file_id"), target)
                "✅ نُزّل ${FileTools.relative(ctx.context, file)} (${FileTools.formatSize(file.length())})"
            }
            "telegram_webhook_set" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                TelegramClient.setWebhook(bot, req(args, "url"), args.optString("secret"))
                "✅ ضُبط Webhook"
            }
            "telegram_webhook_delete" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                TelegramClient.deleteWebhook(bot)
                "✅ حُذف Webhook (polling متاح الآن)"
            }
            "telegram_webhook_info" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val info = TelegramClient.getWebhookInfo(bot)
                "url: ${info.optString("url").ifBlank { "—" }}\n" +
                    "pending: ${info.optInt("pending_update_count")}\n" +
                    "last_error: ${info.optString("last_error_message").ifBlank { "—" }}"
            }
            "telegram_poll" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val options = stringList(args.optJSONArray("options"))
                if (options.size < 2) throw IllegalArgumentException("أرسل خيارين على الأقل في options")
                val result = TelegramClient.sendPoll(bot, req(args, "chat_id"), req(args, "question"), options)
                "✅ أُنشئ استطلاع — message_id=${result.optLong("message_id")}"
            }
            "telegram_commands" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val commands = stringList(args.optJSONArray("commands")).mapNotNull { raw ->
                    val parts = raw.split(':', limit = 2)
                    parts.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }?.let { command ->
                        command to parts.getOrElse(1) { command }
                    }
                }
                if (commands.isEmpty()) throw IllegalArgumentException("أرسل commands بصيغة command:description")
                TelegramClient.setMyCommands(bot, commands)
                "✅ ضُبطت ${commands.size} أوامر"
            }
            "telegram_invite" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val link = TelegramClient.createInviteLink(
                    bot, req(args, "chat_id"), args.optString("name"), args.optInt("member_limit", 0)
                )
                "✅ ${link.optString("invite_link")}"
            }
            "telegram_admin" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val chatId = req(args, "chat_id")
                val userId = args.optLong("user_id")
                when (args.optString("action", "ban").lowercase()) {
                    "unban" -> TelegramClient.unbanChatMember(bot, chatId, userId)
                    "promote" -> TelegramClient.promoteChatMember(bot, chatId, userId, true)
                    else -> TelegramClient.banChatMember(bot, chatId, userId)
                }
                "✅ نُفّذ إجراء ${args.optString("action", "ban")} على $userId"
            }
            "whatsapp_status" -> WhatsAppClient.status(ConnectorAuth.token(ctx.prefs, "whatsapp"))
            "whatsapp_send" -> WhatsAppClient.sendText(
                ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "to"), req(args, "text"),
                args.optBoolean("preview_url", false)
            )
            "whatsapp_template" -> {
                val components = when (val raw = args.opt("components")) {
                    is JSONArray -> raw
                    is String -> runCatching { JSONArray(raw) }.getOrNull()
                    else -> null
                }
                WhatsAppClient.sendTemplate(
                    ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "to"),
                    req(args, "name"), args.optString("language", "ar"), components
                )
            }
            "whatsapp_media" -> {
                val path = args.optString("path").trim()
                WhatsAppClient.sendMedia(
                    ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "to"),
                    args.optString("type", "image"), args.optString("link"),
                    if (path.isBlank()) "" else resolveWorkspace(ctx, path).absolutePath,
                    args.optString("caption"), args.optString("filename")
                )
            }
            "whatsapp_mark_read" -> WhatsAppClient.markRead(
                ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "message_id")
            )
            "whatsapp_templates" -> WhatsAppClient.listTemplates(
                ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "waba_id")
            )
            "whatsapp_profile" -> WhatsAppClient.profile(ConnectorAuth.token(ctx.prefs, "whatsapp"))
            "whatsapp_numbers" -> WhatsAppClient.phoneNumbers(
                ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "waba_id")
            )
            "whatsapp_download" -> {
                val name = args.optString("name").ifBlank { "whatsapp-media.bin" }.replace('/', '_')
                val target = resolveWorkspace(ctx, "downloads/$name")
                val file = WhatsAppClient.downloadMedia(
                    ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "media_id"), target
                )
                "✅ نُزّل ${FileTools.relative(ctx.context, file)} (${FileTools.formatSize(file.length())})"
            }
            "notifications_status" -> NotificationAccess.describe(ctx.context, ctx.prefs) +
                "\nخدمة الاستماع: " + (if (LionNotificationListener.isConnected()) "متصلة ✅" else "غير متصلة ❌") +
                (if (!NotificationAccess.isEnabled(ctx.context)) {
                    "\nافتح: الأدوات ← الاتصالات ← منح صلاحية الإشعارات."
                } else "")
            "notifications_list" -> {
                val limit = int(args, "limit", 50).coerceIn(1, 200)
                val minutes = int(args, "since_minutes", 1440).coerceIn(0, 60 * 24 * 30)
                val since = if (minutes > 0) System.currentTimeMillis() - minutes * 60_000L else 0L
                val query = args.optString("query")
                val packages = notificationPackages(args.optString("app"))
                val rows = packages.flatMap { pkg ->
                    NotificationStore.recent(ctx.context, pkg, query, since, limit)
                }.sortedByDescending { it.postTime }.take(limit)
                if (rows.isEmpty()) "لا رسائل محفوظة. تأكد من صلاحية الإشعارات ووصول رسائل جديدة."
                else rows.joinToString("\n") { item ->
                    "• [${item.appName}] ${item.conversation} — ${item.sender}: " +
                        "${item.body.replace("\n", " ").take(400)} " +
                        "(${NotificationStore.formatTime(item.postTime)} · key=${item.key})"
                }
            }
            "notifications_chats" -> {
                val minutes = int(args, "since_minutes", 1440).coerceIn(0, 60 * 24 * 30)
                val since = if (minutes > 0) System.currentTimeMillis() - minutes * 60_000L else 0L
                val chats = NotificationStore.chats(ctx.context, since, int(args, "limit", 60))
                if (chats.isEmpty()) "لا محادثات محفوظة."
                else chats.joinToString("\n") { (name, count) -> "• $name — $count رسالة" }
            }
            "notifications_reply" -> {
                val text = req(args, "text")
                val key = req(args, "key")
                when {
                    !NotificationAccess.isEnabled(ctx.context) ->
                        "⛔ صلاحية الإشعارات غير مفعّلة. فعّلها من إعدادات النظام."
                    !LionNotificationListener.isConnected() ->
                        "⛔ خدمة الإشعارات غير متصلة. أعد فتح التطبيق أو أعد منح الصلاحية."
                    LionNotificationListener.reply(key, text) -> "✅ أُرسل الرد المباشر عبر إشعار $key"
                    else -> "❌ الإشعار لم يعد نشطاً أو لا يدعم الرد المباشر. افتح المحادثة وأرسل يدوياً."
                }
            }
            "notifications_dismiss" -> {
                if (LionNotificationListener.dismiss(req(args, "key"))) "✅ أُغلق الإشعار"
                else "❌ الإشعار غير نشط أو الخدمة غير متصلة"
            }
            "notifications_clear" -> {
                NotificationStore.clear(ctx.context)
                "✅ مُسح سجل الإشعارات المحلي"
            }

            // ===== Control plane / Manifest =====
            "manifest_create" -> {
                requireChat(ctx)
                val project = req(args, "project")
                val root = args.optString("root").trim()
                val entries = stringList(args.optJSONArray("entry_points"))
                val files = mutableListOf<ManifestFile>()
                args.optJSONArray("files")?.let { array ->
                    for (i in 0 until array.length()) {
                        when (val item = array.opt(i)) {
                            is JSONObject -> {
                                val path = item.optString("path").trim()
                                if (path.isNotBlank()) {
                                    files.add(
                                        ManifestFile(
                                            path = path,
                                            purpose = item.optString("purpose"),
                                            contract = item.optString("contract"),
                                            required = item.optBoolean("required", true),
                                            entry = item.optBoolean("entry", false)
                                        )
                                    )
                                }
                            }
                            is String -> if (item.isNotBlank()) files.add(ManifestFile(item.trim()))
                        }
                    }
                }
                val tasks = mutableListOf<ManifestTask>()
                args.optJSONArray("tasks")?.let { array ->
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i) ?: continue
                        val id = item.optString("id").trim().ifBlank { "task_${i + 1}" }
                        tasks.add(
                            ManifestTask(
                                id = id,
                                role = item.optString("role", "implementer"),
                                title = item.optString("title"),
                                dependsOn = stringList(item.optJSONArray("depends_on")),
                                files = stringList(item.optJSONArray("files")),
                                status = item.optString("status", "pending")
                            )
                        )
                    }
                }
                if (files.isEmpty()) throw IllegalArgumentException("Manifest يحتاج ملفاً واحداً على الأقل")
                val manifest = BuildManifest(
                    project = project,
                    root = root,
                    entryPoints = entries,
                    files = files,
                    tasks = tasks
                )
                ManifestStore.write(ctx.prefs, ctx.chatId, manifest)
                PipelineStore.write(
                    ctx.prefs,
                    PipelineState(ctx.chatId, project, root, PipelinePhase.MANIFEST)
                )
                buildString {
                    append("✅ أُنشئ Manifest «").append(project).append("» — ")
                    append(files.size).append(" ملف، ").append(tasks.size).append(" مهمة DAG.\n")
                    append("الخطوة التالية: اعرض الملفات/العقود على المستخدم ثم استخدم pipeline_approve بعد موافقته. لا تكتب كوداً قبل ذلك.\n")
                    files.take(60).forEach { file ->
                        append("• ").append(ManifestPaths.join(root, file.path))
                        if (file.purpose.isNotBlank()) append(" — ").append(file.purpose)
                        if (file.required) append(" [إلزامي]")
                        append('\n')
                    }
                }
            }
            "manifest_read" -> {
                val manifest = ManifestStore.read(ctx.prefs, ctx.chatId)
                    ?: return "ℹ️ لا يوجد Manifest لهذه المحادثة — هذا ليس خطأً ولا فشلاً. Manifest اختياري ويُنشأ بـ manifest_create عند بدء مشروع جديد فقط؛ في مشروع قائم تحقق بـ code_doctor ثم البناء."
                buildString {
                    append("📋 ").append(manifest.project).append(" | root=").append(manifest.root.ifBlank { "." })
                    append(" | معتمد: ").append(if (manifest.approved) "نعم" else "لا").append('\n')
                    append("نقاط الدخول: ").append(manifest.entryPoints.joinToString("، ").ifBlank { "تلقائي" }).append('\n')
                    manifest.files.forEach { file ->
                        append("- ").append(file.path).append(" [").append(file.status).append(']')
                        if (file.contract.isNotBlank()) append(" | ").append(file.contract)
                        append('\n')
                    }
                    if (manifest.tasks.isNotEmpty()) {
                        append("\nDAG:\n")
                        manifest.tasks.forEach { task ->
                            append("• ").append(task.id).append(" (").append(task.role).append(") ")
                                .append(task.title).append(" ← ").append(task.dependsOn.joinToString("، ").ifBlank { "بداية" })
                                .append(" [").append(task.status).append("]\n")
                        }
                    }
                }
            }
            "manifest_update" -> {
                requireChat(ctx)
                val current = ManifestStore.read(ctx.prefs, ctx.chatId)
                    ?: throw IllegalArgumentException("ℹ️ لا يوجد Manifest (ليس خطأً): لا حاجة لتحديثه في مشروع قائم. أنشئه بـ manifest_create فقط لمشروع جديد.")
                val path = ManifestPaths.normalize(req(args, "path"))
                if (current.files.none { ManifestPaths.normalize(it.path) == path }) {
                    throw IllegalArgumentException("المسار ليس ضمن Manifest: $path")
                }
                val status = args.optString("status", "written")
                val updated = current.copy(
                    files = current.files.map { file ->
                        if (ManifestPaths.normalize(file.path) != path) file
                        else file.copy(
                            status = status,
                            purpose = args.optString("purpose", file.purpose),
                            contract = args.optString("contract", file.contract)
                        )
                    },
                    updatedAt = System.currentTimeMillis()
                )
                ManifestStore.write(ctx.prefs, ctx.chatId, updated)
                "✅ حُدّث $path في Manifest → $status"
            }
            "manifest_validate" -> {
                requireChat(ctx)
                val manifest = ManifestStore.read(ctx.prefs, ctx.chatId)
                    ?: return "ℹ️ لا يوجد Manifest (ليس خطأً): لا شيء للتحقق منه بهذه الأداة. استخدم code_doctor للكود ثم البناء."
                // قبل الاعتماد: تحقق بنيوي فقط لأن الملفات تُكتب في مرحلة التنفيذ.
                // بعد الاعتماد: بوابة كاملة تشمل وجود الملفات وتوازن الأقواس وRoot Reachability.
                val check = if (manifest.approved) {
                    val snapshot = WorkspaceSnapshot.of(ctx.context, args.optString("root").ifBlank { manifest.root })
                    ControlPlane.evaluate(
                        snapshot,
                        manifest,
                        ManifestStore.signatures(ctx.prefs, ctx.chatId),
                        ManifestStore.hmacKey(ctx.prefs)
                    )
                } else {
                    ControlPlane.validateManifest(manifest)
                }
                check.text()
            }
            "gate_run" -> {
                requireChat(ctx)
                ManifestStore.gate(ctx.prefs, ctx.chatId, args.optString("root")).text()
            }
            "root_reachability" -> {
                val snapshot = WorkspaceSnapshot.of(ctx.context, args.optString("root"))
                val manifest = ManifestStore.read(ctx.prefs, ctx.chatId)
                val entries = ControlPlane.buildEntryPoints(snapshot, manifest)
                val result = ControlPlane.reachability(snapshot, entries)
                buildString {
                    append("🌳 Root Reachability — مصادر: ").append(result.totalSource)
                    append(" | واصل: ").append(result.reachable.size)
                    append(" | يتيم: ").append(result.orphans.size).append('\n')
                    append("نقاط الدخول: ").append(result.entryPoints.joinToString("، ").ifBlank { "لم أجد نقطة دخول" }).append('\n')
                    if (result.orphans.isEmpty()) append("✅ لا ملفات يتيمة.")
                    else result.orphans.forEach { append("❌ يتيم: ").append(it).append('\n') }
                }
            }
            "gate_sign_tests" -> {
                requireChat(ctx)
                val snapshot = WorkspaceSnapshot.of(ctx.context, args.optString("root"))
                val tests = snapshot.files.keys.filter { ControlPlane.isTest(it) }
                if (tests.isEmpty()) return "⚠️ لا ملفات اختبار في المشروع؛ لا شيء لتوقيعه."
                val signatures = ManifestStore.signTests(ctx.prefs, ctx.chatId, snapshot)
                "✅ وُقّعت ${signatures.size} ملف اختبار بـ HMAC-SHA256. أي تعديل لاحق غير موقّع سيكشفه gate_verify_tests."
            }
            "gate_verify_tests" -> {
                requireChat(ctx)
                val signatures = ManifestStore.signatures(ctx.prefs, ctx.chatId)
                if (signatures.isEmpty()) return "⚠️ لا توجد بصمات اختبار محفوظة. استخدم gate_sign_tests بعد تثبيت الاختبارات."
                val snapshot = WorkspaceSnapshot.of(ctx.context, args.optString("root"))
                val issues = ControlPlane.verifySignatures(snapshot, signatures, ManifestStore.hmacKey(ctx.prefs))
                if (issues.isEmpty()) "✅ سلامة الاختبارات سليمة — لم يُكتشف عبث HMAC."
                else issues.joinToString("\n") { it.lineText() }
            }
            "task_resolve_uncertain" -> {
                // بديل صريح عن إعادة التشغيل الأعمى: الوكيل يعلن نتيجة التحقق الفعلي بعد قراءة الحالة.
                // without it، تبقى المحاولات «غير المؤكدة» محجوبة إلى الأبد فتتوقف المهمة.
                requireChat(ctx)
                val session = AgentSessions.of(ctx.prefs, ctx.chatId)
                val resolved = session.continuity.resolveUncertain(args.optString("path"))
                "✅ حُلّت $resolved عملية كانت غير مؤكدة بعد التحقق الفعلي. يمكن الآن تنفيذ التعديل المقصود أو إعلان الاكتمال."
            }

            // ===== DAG pipeline =====
            "pipeline_start" -> {
                requireChat(ctx)
                val project = req(args, "project")
                val root = args.optString("root")
                PipelineStore.write(ctx.prefs, PipelineState(ctx.chatId, project, root))
                "✅ بدأت دورة DAG لـ «$project». المرحلة: التخطيط. أنشئ Manifest ثم اعتمده قبل أي كتابة كود."
            }
            "pipeline_status" -> {
                val state = PipelineStore.read(ctx.prefs, ctx.chatId)
                    ?: return "لا دورة تطوير لهذه المحادثة."
                buildString {
                    append("🛠️ ").append(state.project).append(" — المرحلة: ").append(state.phase.label)
                    append(" | Manifest معتمد: ").append(if (state.manifestApproved) "نعم" else "لا")
                    append(" | آخر بوابة: ").append(if (state.lastGateOk) "ناجحة" else "غير مجتازة").append('\n')
                    if (state.note.isNotBlank()) append("ملاحظة: ").append(state.note).append('\n')
                    append("التالي: ").append(PipelinePhase.next(state.phase).label)
                }
            }
            "pipeline_approve" -> {
                requireChat(ctx)
                val manifest = ManifestStore.read(ctx.prefs, ctx.chatId)
                    ?: throw IllegalArgumentException("لا Manifest. استخدم manifest_create أولاً.")
                // لا نشترط pipeline_start: ننشئ الدورة تلقائياً بدل حلقة مفرغة
                val state = PipelineStore.read(ctx.prefs, ctx.chatId)
                    ?: PipelineState(ctx.chatId, manifest.project, manifest.root)
                val check = ControlPlane.validateManifest(manifest)
                if (!check.ok) return "⛔ لا يمكن اعتماد Manifest قبل إصلاح أخطائه البنيوية:\n" + check.text()
                ManifestStore.approve(ctx.prefs, ctx.chatId)
                PipelineStore.write(
                    ctx.prefs,
                    state.copy(
                        phase = PipelinePhase.IMPLEMENT,
                        manifestApproved = true,
                        lastGateOk = true,
                        note = "اعتُمد Manifest بعد نجاح البوابة"
                    )
                )
                "✅ اعتُمد Manifest وانتقلنا إلى التنفيذ. اكتب وحدة واحدة فقط ثم شغّل gate_run."
            }
            "pipeline_advance" -> {
                requireChat(ctx)
                val state = PipelineStore.read(ctx.prefs, ctx.chatId)
                    ?: return "لا دورة تطوير لهذه المحادثة."
                val note = args.optString("note")
                when (state.phase) {
                    PipelinePhase.PLAN -> {
                        val next = state.copy(phase = PipelinePhase.MANIFEST, note = note)
                        PipelineStore.write(ctx.prefs, next)
                        "المرحلة: اعتماد Manifest."
                    }
                    PipelinePhase.MANIFEST -> {
                        val manifest = ManifestStore.read(ctx.prefs, ctx.chatId)
                            ?: return "⛔ لا Manifest بعد."
                        val check = ControlPlane.validateManifest(manifest)
                        if (!check.ok) return "⛔ رفض اعتماد Manifest — أخطاء بنيوية:\n" + check.text()
                        ManifestStore.approve(ctx.prefs, ctx.chatId)
                        PipelineStore.write(
                            ctx.prefs,
                            state.copy(
                                phase = PipelinePhase.IMPLEMENT,
                                manifestApproved = true,
                                lastGateOk = true,
                                note = note
                            )
                        )
                        "✅ Manifest معتمد. ابدأ تنفيذ وحدة واحدة."
                    }
                    PipelinePhase.IMPLEMENT -> {
                        val gate = ManifestStore.gate(ctx.prefs, ctx.chatId, state.root)
                        if (!gate.ok) return "⛔ البوابة رفضت الانتقال — أصلح ثم أعد gate_run:\n" + gate.text()
                        PipelineStore.write(ctx.prefs, state.copy(phase = PipelinePhase.GATE, lastGateOk = true, note = note))
                        "✅ اجتازت البوابة. انتقل للدور: reviewer."
                    }
                    PipelinePhase.GATE -> {
                        PipelineStore.write(ctx.prefs, state.copy(phase = PipelinePhase.REVIEW, note = note))
                        "المرحلة: المراجعة."
                    }
                    PipelinePhase.REVIEW -> {
                        PipelineStore.write(ctx.prefs, state.copy(phase = PipelinePhase.QA, note = note))
                        "المرحلة: الاختبار."
                    }
                    PipelinePhase.QA -> {
                        PipelineStore.write(ctx.prefs, state.copy(phase = PipelinePhase.BUILD, note = note))
                        "المرحلة: البناء."
                    }
                    PipelinePhase.BUILD -> {
                        PipelineStore.write(ctx.prefs, state.copy(phase = PipelinePhase.DONE, note = note))
                        "✅ المرحلة النهائية: التسليم. لا تعلن النجاح إلا إذا نجح البناء/الاختبار فعلياً."
                    }
                    PipelinePhase.DONE -> "الدورة مكتملة بالفعل. استخدم pipeline_reset لمشروع جديد."
                }
            }
            "pipeline_reset" -> {
                PipelineStore.delete(ctx.prefs, ctx.chatId)
                "✅ أُعيد ضبط دورة التطوير."
            }

            // ===== Checkpoints / memory =====
            "checkpoint_save" -> {
                requireChat(ctx)
                val session = AgentSessions.of(ctx.prefs, ctx.chatId)
                session.recordNote(args.optString("note").ifBlank { "checkpoint يدوي" })
                CheckpointStore.save(ctx.prefs, session)
                "✅ حُفظ checkpoint: ${session.stepCount()} خطوة، ${session.touchedFiles().size} ملف."
            }
            "checkpoint_resume" -> {
                requireChat(ctx)
                val session = AgentSessions.of(ctx.prefs, ctx.chatId)
                val block = session.contextBlock()
                if (block.isBlank()) "لا checkpoint محفوظ لهذه المحادثة."
                else "♻️ استؤنفت آخر نقطة:\n$block"
            }
            "checkpoint_list" -> {
                val list = CheckpointStore.list(ctx.prefs)
                if (list.isEmpty()) "لا نقاط استئناف محفوظة."
                else list.joinToString("\n") { info ->
                    "• ${info.chatId} — ${info.task.take(60)} (${info.steps} خطوة، ${info.files} ملف)" +
                        if (info.pending != null) " — سؤال معلّق" else ""
                }
            }
            "checkpoint_clear" -> {
                requireChat(ctx)
                AgentSessions.clear(ctx.prefs, ctx.chatId)
                "✅ حُذفت نقطة الاستئناف."
            }
            "memory_save" -> {
                val entry = ProjectMemory.save(
                    ctx.prefs,
                    args.optString("project"),
                    req(args, "title"),
                    req(args, "body"),
                    stringList(args.optJSONArray("tags"))
                )
                "✅ حُفظ قرار في الذاكرة: ${entry.title} (${entry.id})"
            }
            "memory_search" -> {
                val results = ProjectMemory.search(ctx.prefs, args.optString("query"), int(args, "limit", 10))
                if (results.isEmpty()) "لا نتائج في الذاكرة."
                else results.joinToString("\n\n") { entry ->
                    "${entry.title} [${entry.project}] (${entry.id})\n${entry.body.take(1200)}"
                }
            }
            "memory_list" -> {
                val results = ProjectMemory.all(ctx.prefs).take(int(args, "limit", 20))
                if (results.isEmpty()) "الذاكرة فارغة."
                else results.joinToString("\n") { entry ->
                    "• ${entry.title} [${entry.project}] — ${entry.body.take(160)} (${entry.id})"
                }
            }
            "memory_delete" -> if (ProjectMemory.delete(ctx.prefs, req(args, "id"))) "✅ حُذف القرار." else "❌ لم أجد القرار."

            // ===== Shell / Android =====
            "execute_command", "shell_exec" -> {
                val isShort = name == "execute_command"
                val command = req(args, "command")
                val heavy = ShellTools.isHeavy(command)
                val defaultSec = if (heavy) 600 else if (isShort) 30 else 120
                val capSec = if (isShort && !heavy) 30 else 900
                val requested = int(args, "timeout_sec", defaultSec)
                val result = ShellTools.exec(
                    ctx.context,
                    command,
                    (if (heavy) maxOf(requested, 300) else requested).coerceAtMost(capSec),
                    args.optString("cwd")
                )
                buildString {
                    append(if (result.ok) "✅" else "❌").append(" exit=").append(result.exitCode)
                    append(" (").append(result.elapsedMs).append("ms)")
                    if (result.timedOut) {
                        append(" — انتهت مهلة هذا الاستدعاء قبل اكتمال الأمر (ليس فشلاً منطقياً). ")
                        append("أعد الأمر نفسه بـ timeout_sec أكبر (حتى 900) أو قسّمه لخطوات أصغر، ولا تعلن فشل الأداة.")
                    }
                    append('\n').append(result.output)
                }
            }
            "code_run" -> {
                val path = args.optString("path").trim()
                val result = if (path.isNotBlank() && args.optString("code").isBlank()) {
                    CodeRunner.runFile(ctx.context, path, args.optString("language"), int(args, "timeout_sec", 30))
                } else {
                    CodeRunner.run(
                        ctx.context,
                        args.optString("language").ifBlank { CodeRunner.languageOf(path) }.ifBlank { req(args, "language") },
                        req(args, "code"),
                        int(args, "timeout_sec", 30)
                    )
                }
                (if (result.ok) "✅" else "❌") + "\n" + result.output
            }
            "shell_which" -> ShellTools.which(ctx.context, req(args, "name"))
            "android_build" -> {
                val result = ShellTools.buildAndroid(
                    ctx.context,
                    args.optString("root"),
                    args.optString("task", ":app:assembleDebug"),
                    int(args, "timeout_sec", 600)
                )
                (if (result.ok) "✅" else "❌") + " Android build exit=${result.exitCode}\n" + result.output
            }
            "android_install_run" -> {
                val result = ShellTools.installAndRun(
                    ctx.context,
                    req(args, "apk"),
                    args.optString("package_name"),
                    args.optString("activity")
                )
                result.output
            }
            "android_logcat" -> ShellTools.logcat(
                ctx.context,
                args.optString("filter"),
                int(args, "lines", 300)
            ).output

            // ===== MCP =====
            "mcp_servers" -> {
                val list = McpClient.servers(ctx.prefs)
                if (list.isEmpty()) "لا خوادم MCP مضافة. استخدم mcp_add_server (Streamable HTTP) لربط filesystem/shell/git/android-build/session-mesh."
                else list.joinToString("\n") { McpConfig.mask(it) }
            }
            "mcp_add_server" -> {
                val name = req(args, "name")
                val id = args.optString("id").trim().ifBlank {
                    name.lowercase().replace(Regex("[^a-z0-9_]+"), "_").trim('_').take(32)
                }
                if (id.isBlank()) throw IllegalArgumentException("معرّف الخادم مطلوب")
                McpClient.addServer(
                    ctx.prefs,
                    McpServer(
                        id = id,
                        name = name,
                        url = req(args, "url"),
                        token = args.optString("token"),
                        enabled = args.optBoolean("enabled", true)
                    )
                )
                "✅ أُضيف خادم MCP $id. استخدم mcp_ping ثم mcp_list_tools."
            }
            "mcp_remove_server" -> if (McpClient.removeServer(ctx.prefs, req(args, "id"))) "✅ حُذف خادم MCP." else "❌ غير موجود."
            "mcp_list_tools" -> {
                val tools = McpClient.listTools(ctx.prefs, req(args, "server"))
                if (tools.length() == 0) "لا أدوات في هذا الخادم."
                else buildString {
                    append("🔗 ").append(tools.length()).append(" أداة:\n")
                    for (i in 0 until tools.length()) {
                        val item = tools.optJSONObject(i) ?: continue
                        append("• ").append(item.optString("name"))
                        val desc = item.optString("description")
                        if (desc.isNotBlank()) append(" — ").append(desc.take(160))
                        append('\n')
                    }
                }
            }
            "mcp_call" -> {
                val toolArgs = when (val raw = args.opt("args")) {
                    is JSONObject -> raw
                    is String -> runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                    else -> JSONObject()
                }
                McpClient.callTool(ctx.prefs, req(args, "server"), req(args, "tool"), toolArgs)
            }
            "mcp_ping" -> McpClient.ping(ctx.prefs, req(args, "server"))

            else -> "❌ أداة غير معروفة: $name"
        }
    }

    private fun requireChat(ctx: ToolContext): String {
        if (ctx.chatId.isBlank()) {
            throw IllegalArgumentException("معرّف المحادثة مطلوب لهذه الأداة")
        }
        return ctx.chatId
    }

    private fun runSummary(run: GitHubClient.WorkflowRun): String =
        "#${run.number} ${run.name} [${run.branch}] — ${run.status}/${run.conclusion}\n${run.htmlUrl}"

    internal fun isoEpoch(value: String): Long =
        runCatching { java.time.Instant.parse(value).toEpochMilli() }.getOrDefault(0L)

    private fun notificationPackages(raw: String): List<String> = when (raw.trim().lowercase()) {
        "whatsapp", "واتساب", "واتس" -> listOf("com.whatsapp", "com.whatsapp.w4b")
        "telegram", "تلغرام", "تيليجرام" ->
            listOf(
                "org.telegram.messenger", "org.telegram.messenger.web",
                "org.telegram.plus", "org.thunderdog.challegram"
            )
        "" -> listOf("")
        else -> listOf(raw.trim())
    }

    private fun telegramUpdateLine(update: JSONObject): String {
        val callback = update.optJSONObject("callback_query")
        if (callback != null) {
            return "• [callback] ${TelegramClient.formatUser(callback.optJSONObject("from"))}: " +
                callback.optString("data").take(200) + " (id=${callback.optString("id")})"
        }
        val message = update.optJSONObject("message")
            ?: update.optJSONObject("edited_message")
            ?: update.optJSONObject("channel_post")
            ?: return "• تحديث ${update.optLong("update_id")}"
        val chat = message.optJSONObject("chat")
        val from = message.optJSONObject("from") ?: chat
        val title = chat?.optString("title").orEmpty().ifBlank { chat?.optString("username").orEmpty() }
            .ifBlank { TelegramClient.formatUser(from) }
        val text = message.optString("text").ifBlank { message.optString("caption") }
            .replace("\n", " ").take(500)
        return "• [$title|${chat?.optLong("id")}] ${TelegramClient.formatUser(from)}: $text " +
            "(msg_id=${message.optLong("message_id")})"
    }

    private fun stringList(array: org.json.JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { array.optString(it).trim().takeIf { value -> value.isNotBlank() } }
    }

    private fun resolveWorkspace(ctx: ToolContext, path: String): java.io.File {
        val root = FileTools.root(ctx.context).canonicalFile
        val file = java.io.File(root, path.trim().removePrefix("/")).canonicalFile
        if (file != root && !file.path.startsWith(root.path + java.io.File.separator)) {
            throw IllegalArgumentException("مسار غير مسموح")
        }
        return file
    }
}
