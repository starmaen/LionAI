package com.lion.ai.connectors

import com.lion.ai.R

/** مجموعة موصلات في القائمة المنظّمة. */
enum class ConnectorGroup(val title: String, val icon: String) {
    GOOGLE("خدمات Google", "🟦"),
    CHAT("التواصل والمحادثات", "💬"),
    WORK("العمل والملفات", "🗂️"),
    DATA("المطوّر والبيانات", "🛠️"),
    OTHER("خدمات أخرى", "🌐")
}

/**
 * بيانات العرض لكل موصل: الاسم الواضح، الشعار، لون العلامة، المجموعة،
 * وخطوات الحصول على التوكن ورابط صفحة الربط الرسمية.
 * منطق الربط نفسه في [ConnectorAuth]، ولا يتغيّر بتغيّر هذا الملف.
 */
data class ConnectorMeta(
    val id: String,
    val title: String,
    val brand: String,
    val logo: Int,
    val color: Long,
    val group: ConnectorGroup,
    val tokenLabel: String = "التوكن",
    val tokenPlaceholder: String = "",
    val helpUrl: String = "",
    val helpLabel: String = "فتح صفحة الربط الرسمية",
    val steps: List<String> = emptyList()
)

object ConnectorCatalog {
    private const val GOOGLE_SETUP =
        "إعداد Google OAuth مطلوب مرة واحدة: أدخل Client ID وClient Secret من Google Cloud Console من أعلى الصفحة."

    val all: List<ConnectorMeta> = listOf(
        ConnectorMeta(
            "google_drive", "جوجل درايف", "Google Drive",
            R.drawable.ic_brand_googledrive, 0xFF4285F4, ConnectorGroup.GOOGLE,
            helpUrl = "https://console.cloud.google.com/apis/credentials",
            steps = listOf(
                "فعّل Google Drive API من مكتبة الـ APIs في Google Cloud.",
                GOOGLE_SETUP,
                "اضغط «ربط الحساب» ثم وافق على الصلاحيات في المتصفح."
            )
        ),
        ConnectorMeta(
            "gmail", "جيميل", "Gmail",
            R.drawable.ic_brand_gmail, 0xFFEA4335, ConnectorGroup.GOOGLE,
            helpUrl = "https://console.cloud.google.com/apis/credentials",
            steps = listOf(
                "فعّل Gmail API من مكتبة الـ APIs في Google Cloud.",
                GOOGLE_SETUP,
                "اضغط «ربط الحساب» ثم وافق على صلاحيات القراءة والإرسال."
            )
        ),
        ConnectorMeta(
            "google_calendar", "تقويم جوجل", "Google Calendar",
            R.drawable.ic_brand_googlecalendar, 0xFF4285F4, ConnectorGroup.GOOGLE,
            helpUrl = "https://console.cloud.google.com/apis/credentials",
            steps = listOf(
                "فعّل Google Calendar API من مكتبة الـ APIs في Google Cloud.",
                GOOGLE_SETUP,
                "اضغط «ربط الحساب» ثم وافق على صلاحيات التقويم."
            )
        ),
        ConnectorMeta(
            "youtube", "يوتيوب", "YouTube",
            R.drawable.ic_brand_youtube, 0xFFFF0000, ConnectorGroup.GOOGLE,
            helpUrl = "https://console.cloud.google.com/apis/credentials",
            steps = listOf(
                "فعّل YouTube Data API v3 من مكتبة الـ APIs في Google Cloud.",
                GOOGLE_SETUP,
                "اضغط «ربط الحساب» ثم اختر حساب Google الذي يملك القناة."
            )
        ),
        ConnectorMeta(
            "whatsapp", "واتساب للأعمال", "WhatsApp Business",
            R.drawable.ic_brand_whatsapp, 0xFF25D366, ConnectorGroup.CHAT,
            tokenLabel = "المعرّف والتوكن",
            tokenPlaceholder = "PHONE_NUMBER_ID:ACCESS_TOKEN",
            helpUrl = "https://developers.facebook.com/apps",
            steps = listOf(
                "افتح Meta for Developers ← تطبيقك ← WhatsApp ← API Setup.",
                "انسخ Phone number ID وAccess token.",
                "الصقهما هنا بالصيغة: رقم-الهاتف:التوكن.",
                "هذا لرقم أعمال رسمي، وليس حساب واتساب الشخصي."
            )
        ),
        ConnectorMeta(
            "telegram", "تيليجرام", "Telegram Bot",
            R.drawable.ic_brand_telegram, 0xFF26A5E4, ConnectorGroup.CHAT,
            tokenPlaceholder = "123456789:AA...",
            helpUrl = "https://t.me/BotFather",
            steps = listOf(
                "افتح @BotFather في تيليجرام وأرسل /newbot.",
                "انسخ التوكن الذي يعطيك إياه.",
                "أضف البوت إلى القناة أو المجموعة التي تريد العمل عليها."
            )
        ),
        ConnectorMeta(
            "slack", "سلاك", "Slack",
            R.drawable.ic_brand_slack, 0xFF4A154B, ConnectorGroup.CHAT,
            tokenPlaceholder = "xoxb-...",
            helpUrl = "https://api.slack.com/apps",
            steps = listOf(
                "افتح api.slack.com/apps ← Create New App ← From scratch.",
                "من OAuth & Permissions أضف chat:write وchannels:read.",
                "اضغط Install to Workspace ثم انسخ Bot User OAuth Token (xoxb-)."
            )
        ),
        ConnectorMeta(
            "discord", "ديسكورد", "Discord",
            R.drawable.ic_brand_discord, 0xFF5865F2, ConnectorGroup.CHAT,
            tokenPlaceholder = "Bot token",
            helpUrl = "https://discord.com/developers/applications",
            steps = listOf(
                "افتح discord.com/developers/applications ← New Application.",
                "من Bot اضغط Reset Token وانسخ التوكن.",
                "أضف البوت إلى سيرفرك بصلاحية Send Messages."
            )
        ),
        ConnectorMeta(
            "x", "إكس (تويتر)", "X",
            R.drawable.ic_brand_x, 0xFF000000, ConnectorGroup.CHAT,
            tokenPlaceholder = "Bearer token",
            helpUrl = "https://developer.x.com/en/portal/dashboard",
            steps = listOf(
                "افتح developer.x.com ← مشروعك ← Keys and tokens.",
                "انسخ Bearer Token للقراءة، أو OAuth 2.0 User Token للنشر.",
                "تأكد أن خطتك تسمح بالكتابة قبل النشر."
            )
        ),
        ConnectorMeta(
            "linkedin", "لينكدإن", "LinkedIn",
            R.drawable.ic_brand_linkedin, 0xFF0A66C2, ConnectorGroup.CHAT,
            tokenPlaceholder = "Access token",
            helpUrl = "https://www.linkedin.com/developers/apps",
            steps = listOf(
                "افتح linkedin.com/developers ← تطبيقك ← Auth.",
                "اطلب صلاحيات openid وprofile وw_member_social.",
                "انسخ Access Token (صلاحيته ساعتان، أعد الربط بعدها)."
            )
        ),
        ConnectorMeta(
            "notion", "نوشن", "Notion",
            R.drawable.ic_brand_notion, 0xFF1F1F1F, ConnectorGroup.WORK,
            tokenPlaceholder = "secret_... أو ntn_...",
            helpUrl = "https://www.notion.so/my-integrations",
            steps = listOf(
                "افتح notion.so/my-integrations ← New integration.",
                "انسخ Internal Integration Token.",
                "افتح الصفحة أو قاعدة البيانات ← ••• ← Connections ← اختر التكامل."
            )
        ),
        ConnectorMeta(
            "dropbox", "دروبوكس", "Dropbox",
            R.drawable.ic_brand_dropbox, 0xFF0061FF, ConnectorGroup.WORK,
            tokenPlaceholder = "Access token",
            helpUrl = "https://www.dropbox.com/developers/apps",
            steps = listOf(
                "افتح dropbox.com/developers/apps ← Create app.",
                "من Permissions اختر files.content.read وfiles.content.write.",
                "انسخ Generated access token."
            )
        ),
        ConnectorMeta(
            "onedrive", "ون درايف", "OneDrive",
            R.drawable.ic_brand_onedrive, 0xFF0078D4, ConnectorGroup.WORK,
            tokenPlaceholder = "Microsoft Graph access token",
            helpUrl = "https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade",
            steps = listOf(
                "افتح portal.azure.com ← Microsoft Entra ID ← App registrations.",
                "أضف صلاحية Microsoft Graph: Files.ReadWrite.",
                "أنشئ سرّاً (Client secret) واحصل على Access Token وانسخه هنا."
            )
        ),
        ConnectorMeta(
            "airtable", "إيرتيبل", "Airtable",
            R.drawable.ic_brand_airtable, 0xFF2D7FF9, ConnectorGroup.WORK,
            tokenPlaceholder = "pat...",
            helpUrl = "https://airtable.com/create/tokens",
            steps = listOf(
                "افتح airtable.com/create/tokens ← Create new token.",
                "أضف صلاحية data.records:read على القواعد التي تريدها.",
                "انسخ التوكن (يبدأ بـ pat)."
            )
        ),
        ConnectorMeta(
            "trello", "تريلو", "Trello",
            R.drawable.ic_brand_trello, 0xFF0052CC, ConnectorGroup.WORK,
            tokenLabel = "المفتاح والتوكن",
            tokenPlaceholder = "API_KEY:TOKEN",
            helpUrl = "https://trello.com/power-ups/admin",
            steps = listOf(
                "افتح trello.com/power-ups/admin ← New ← API key.",
                "اضغط Token لإصدار توكن للقراءة والكتابة.",
                "الصقهما هنا بالصيغة: المفتاح:التوكن."
            )
        ),
        ConnectorMeta(
            "asana", "أسانا", "Asana",
            R.drawable.ic_brand_asana, 0xFFF06A6A, ConnectorGroup.WORK,
            tokenPlaceholder = "Personal access token",
            helpUrl = "https://app.asana.com/0/my-apps",
            steps = listOf(
                "افتح app.asana.com ← My apps ← Create new token.",
                "اختر الاسم ثم انسخ Personal access token."
            )
        ),
        ConnectorMeta(
            "jira", "جيرا", "Jira",
            R.drawable.ic_brand_jira, 0xFF0052CC, ConnectorGroup.WORK,
            tokenLabel = "الموقع والبريد والتوكن",
            tokenPlaceholder = "https://site.atlassian.net|email|API_TOKEN",
            helpUrl = "https://id.atlassian.com/manage-profile/security/api-tokens",
            steps = listOf(
                "افتح id.atlassian.com ← Security ← Create API token.",
                "انسخ التوكن.",
                "الصقه هنا بالصيغة: https://موقعك.atlassian.net|بريدك|التوكن"
            )
        ),
        ConnectorMeta(
            "linear", "لينيار", "Linear",
            R.drawable.ic_brand_linear, 0xFF5E6AD2, ConnectorGroup.WORK,
            tokenPlaceholder = "lin_api_...",
            helpUrl = "https://linear.app/settings/api",
            steps = listOf(
                "افتح linear.app/settings/api ← Personal API keys.",
                "اضغط Create key وانسخه."
            )
        ),
        ConnectorMeta(
            "figma", "فيجما", "Figma",
            R.drawable.ic_brand_figma, 0xFFF24E1E, ConnectorGroup.WORK,
            tokenPlaceholder = "figd_...",
            helpUrl = "https://www.figma.com/developers/api",
            steps = listOf(
                "افتح figma.com/developers/api ← Personal access tokens.",
                "اضغط Generate new token وانسخه."
            )
        ),
        ConnectorMeta(
            "spotify", "سبوتيفاي", "Spotify",
            R.drawable.ic_brand_spotify, 0xFF1DB954, ConnectorGroup.OTHER,
            tokenPlaceholder = "Access token",
            helpUrl = "https://developer.spotify.com/dashboard",
            steps = listOf(
                "افتح developer.spotify.com/dashboard ← تطبيقك.",
                "احصل على Access Token بصلاحية user-read-private.",
                "ملاحظة: توكن سبوتيفاي ينتهي بعد ساعة؛ أعد الربط عند الحاجة."
            )
        ),
        ConnectorMeta(
            "stripe", "سترايب", "Stripe",
            R.drawable.ic_brand_stripe, 0xFF635BFF, ConnectorGroup.OTHER,
            tokenPlaceholder = "sk_... أو rk_...",
            helpUrl = "https://dashboard.stripe.com/apikeys",
            steps = listOf(
                "افتح dashboard.stripe.com/apikeys.",
                "أنشئ Restricted key بصلاحية قراءة فقط.",
                "انسخ المفتاح (يبدأ بـ rk_ أو sk_)."
            )
        ),
        ConnectorMeta(
            "hubspot", "هاب سبوت", "HubSpot",
            R.drawable.ic_brand_hubspot, 0xFFFF7A59, ConnectorGroup.OTHER,
            tokenPlaceholder = "pat-...",
            helpUrl = "https://developers.hubspot.com",
            steps = listOf(
                "افتح developers.hubspot.com ← Private apps ← Create app.",
                "أضف صلاحية crm.objects.contacts.read.",
                "انسخ Access token من تبويب Auth."
            )
        ),
        ConnectorMeta(
            "generic", "خدمة REST مخصّصة", "Custom REST",
            R.drawable.ic_brand_generic, 0xFF2A2A2A, ConnectorGroup.OTHER,
            steps = listOf(
                "أدخل عنوان الخدمة الذي يبدأ بـ https://.",
                "اكتب اسم رأس المصادقة مثل Authorization أو X-API-Key.",
                "أدخل قيمة الرأس، ثم اضغط «حفظ وربط»."
            )
        )
    )

    fun find(id: String): ConnectorMeta? = all.firstOrNull { it.id == id }

    fun inGroup(group: ConnectorGroup): List<ConnectorMeta> = all.filter { it.group == group }
}
