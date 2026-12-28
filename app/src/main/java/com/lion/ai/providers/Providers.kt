package com.lion.ai.providers
import android.content.SharedPreferences
import com.lion.ai.data.UserWebSites

/** تصنيف المزودات: API، دردشات ويب، وأدوات صور/صوت/فيديو. */
enum class ProviderGroup(val title: String, val icon: String) {
    LION("Lion Chat - العقل البرتقالي", "🦁"),
    API("مزودات API (مفتاح أو بدون مفتاح)", "🔑"),
    WEB("دردشات الويب المجانية", "🌐"),
    MEDIA("الصور والصوت والفيديو", "🎨")
}

data class ProviderInfo(
    val id: String,
    val label: String,
    val tagline: String,
    val docsUrl: String,
    val defaultModel: String,
    val free: Boolean = true,
    val needsAccountId: Boolean = false,
    val shortName: String = label,
    val modelHint: String = "",
    val models: List<String> = emptyList(),
    val webviewUrl: String? = null,
    val keyless: Boolean = false,
    val endpoint: String = "",
    val category: String = "chat",
    val custom: Boolean = false
) {
    /** التصنيف مشتق: بلا webviewUrl = API، ومع category غير chat = وسائط، وإلا ويب. */
    val group: ProviderGroup
        get() = when {
            id == "lion_chat" || category == "lion" -> ProviderGroup.LION
            category != "chat" -> ProviderGroup.MEDIA
            webviewUrl != null -> ProviderGroup.WEB
            else -> ProviderGroup.API
        }
}

/**
 * نماذج AIFreeForever المدمجة: لكل نموذج صفحة دردشة /chat/<slug> فتعمل كمزود مستقل (جلسة وسجل مستقلان)
 * عبر نفس جسر الشبكة والأدوات الخاص بالموقع. أي نموذج آخر من الموقع يُضاف برابطه من «إضافة صفحة».
 */
internal val AIFREEFOREVER_MODELS: List<Triple<String, String, String>> = listOf(
    Triple("sonnet55", "Claude Sonnet 5.5", "claude-sonnet-5-5"),
    Triple("opus55", "Claude Opus 5.5", "claude-opus-5-5"),
    Triple("fable51", "Claude Fable 5.1", "claude-fable-5-1"),
    Triple("gpt6luna", "GPT-6 Luna", "gpt-6-luna"),
    Triple("gpt5", "GPT-5", "gpt-5"),
    Triple("gemini4", "Gemini 4 Carbon", "gemini-4-carbon"),
    Triple("deepseekv4", "DeepSeek V4 Flash", "deepseek-v4-flash"),
    Triple("kimik26", "Kimi K2.6", "kimi-k2-6"),
    Triple("qwen37", "Qwen 3.7", "qwen3-7")
)

internal fun aifreeforeverProviders(): List<ProviderInfo> = AIFREEFOREVER_MODELS.map { (key, name, slug) ->
    ProviderInfo(
        id = "aifreeforever_$key",
        label = "AIFreeForever · $name (بدون مفتاح)",
        tagline = "مجاني — $name عبر دردشة AIFreeForever",
        docsUrl = "https://aifreeforever.com/chat/$slug",
        defaultModel = "default",
        shortName = "AFF · $name",
        modelHint = "صفحة النموذج المباشرة على AIFreeForever (جلسة مستقلة). يلتقط الجسر الجواب من بثّ الموقع نفسه " +
            "كمزود API. الموقع خلف Cloudflare وقد يطلب تحققاً أو رمزاً بالبريد بعد عدة رسائل: أكمله من «الجلسة».",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://aifreeforever.com/chat/$slug"
    )
}

/**
 * المزودون المدمجون الثابتون. القائمة الفعلية [PROVIDERS] تضيف إليها منصات المستخدم
 * ([UserPlatforms]) وصفحات الويب التي أضافها بالرابط ([UserWebSites]).
 */
val BUILTIN_PROVIDERS = listOf(
    ProviderInfo(
        id = "lion_chat",
        label = "🦁 Lion Chat",
        tagline = "جلسات المواقع نفسها داخل الشات — دون مزودي API",
        docsUrl = "https://arena.ai/text/direct",
        defaultModel = "web-session",
        free = true,
        shortName = "Lion",
        keyless = true,
        custom = true,
        category = "lion",
        models = emptyList()
    ),
    ProviderInfo(
        id = "lion1",
        label = "🦁 Lion-1",
        tagline = "محرّك مدمج على جهازك: llama.cpp + GGUF داخل التطبيق، بلا مزوّد خلفي، ويستخدم أدوات التطبيق",
        docsUrl = "https://github.com/starmaen/LionAI/blob/main/docs/LION1_ENGINE_AR.md",
        defaultModel = "lion-1",
        shortName = "Lion-1",
        keyless = true,
        modelHint = "يعمل بنفسه: «البيئة المحلية ← 🦁 محرّك Lion-1» ثبّت المحرّك ونزّل النموذج ثم شغّله، " +
            "وبعدها لا حاجة لأي مزوّد أو مفتاح — الاستدلال على الجهاز وأدوات التطبيق تعمل بـ function calling. " +
            "اختر lion-1 للتوجيه التلقائي أو lion-1-code / research / teach / write / reason / translate / summary لمهمة محددة. " +
            "المسارات الاحتياطية عند تعذّر المحرّك: رابطك في «Base URL» ثم خادمك المحلي 127.0.0.1:44045 ثم بوابة الخادم الخارجي (إن فعّلتها).",
        models = listOf(
            "lion-1", "lion-1-code", "lion-1-research", "lion-1-teach", "lion-1-write",
            "lion-1-reason", "lion-1-translate", "lion-1-summary"
        )
    ),
    // ===== مزودات API (مفتاح أو بدون مفتاح) =====
    ProviderInfo(
        id = "custom",
        label = "مخصص (OpenAI-Compatible)",
        tagline = "Gateway / LiteLLM / Ollama / أي خادم متوافق — Base URL + مفتاح اختياري",
        docsUrl = "https://docs.litellm.ai/docs/proxy/quick_start",
        defaultModel = "gpt-4o-mini",
        shortName = "مخصص",
        keyless = true,
        custom = true,
        modelHint = "لا تلصق رابط التوثيق (docs.litellm.ai)! هذا الحقل يريد خادمًا شغّالًا: LiteLLM أو Ollama على حاسوبك/شبكتك، أو بوابة OpenAI-Compatible جاهزة. مثال: http://192.168.1.5:4000/v1 أو http://192.168.1.5:11434/v1. المفتاح اختياري (اتركه فارغاً للبوابات المحلية). اكتب اسم الموديل كما يعرّفه خادمك، وزر «تحديث» يجلب /models إن كان مدعوماً. بدون خادم، استخدم Gemini أو OpenRouter.",
        models = emptyList()
    ),
    ProviderInfo(
        id = "gemini",
        label = "Google Gemini (API)",
        tagline = "Free Tier — gemini-3.5-flash مجاني",
        docsUrl = "https://ai.google.dev/gemini-api/docs/pricing",
        defaultModel = "gemini-3.5-flash",
        shortName = "Gemini",
        modelHint = "الموديلات المجانية تتغير، وبعض موديلات Pro مدفوعة. زر «تحديث» يعرض موديلات حسابك؛ راجع صفحة الأسعار.",
        models = listOf("gemini-3.5-flash", "gemini-flash-lite-latest", "gemini-flash-latest", "gemini-3.8-flash", "gemini-3.1-flash-lite")
    ),
    ProviderInfo(
        id = "apinex",
        label = "APInex",
        tagline = "OpenAI-compatible — نماذج Free/ ونماذج مدفوعة من كتالوج واحد",
        docsUrl = "https://apinex.bond/models",
        defaultModel = "free/minimax-m3.1-flash",
        shortName = "APInex",
        modelHint = "مفتاح sk-apx من لوحة APInex. زر «تحديث» يجلب كل النماذج، والمجاني يبدأ بـ free/ مثل free/kimi-k3 وfree/gpt-6-luna وfree/gemini-3.8-flash.",
        models = listOf(
            "free/minimax-m3.1-flash", "free/kimi-k3", "free/gpt-6-luna",
            "free/glm-5.3-flash", "free/gemini-3.8-flash", "free/qwen-3.8-max",
            "claude-sonnet-5.5", "gpt-6.1-sol"
        )
    ),
    ProviderInfo(
        id = DshLocal.ID,
        label = "DeepSeek Harness (وكيل محلي)",
        tagline = "وكيل برمجة كامل داخل بيئة Linux المدمجة — يعمل على مساحة عمل التطبيق",
        docsUrl = "https://github.com/deepseek-ai/deepseek-harness",
        defaultModel = "deepseek-flash",
        free = false,
        shortName = "Harness",
        endpoint = DshLocal.DEFAULT_URL,
        modelHint = "البرنامج مجاني والنموذج حسب مفتاحك. للمجاني ضع في «عنوان وسيط» خادماً متوافقاً مع OpenAI (OpenRouter أو Gemini أو OmniRoute) ومفتاحه واسم الموديل. أول رسالة تثبّت الوكيل وقد تطول. اكتب «نفذ» للسماح بالتعديل.",
        models = listOf("deepseek-flash")
    ),
    ProviderInfo(
        id = "opencode-local",
        label = "OpenCode Local (البيئة)",
        tagline = "عميل OpenCode الرسمي داخل Alpine — كل المزودات المرتبطة به",
        docsUrl = "https://opencode.ai/docs/server/",
        defaultModel = "opencode/big-pickle",
        keyless = true,
        shortName = "OpenCode Local",
        modelHint = "يشغّل opencode serve داخل البيئة ويستخدم إعدادات ومفاتيح العميل الرسمي. اربط المزودات أولاً عبر opencode auth login، ثم اضغط «تحديث» لعرض provider/model.",
        models = listOf("opencode/big-pickle")
    ),
    ProviderInfo(
        id = "opencode",
        label = "OpenCode Zen",
        tagline = "مفتاح Zen من opencode.ai/auth — يتطلب رصيداً مدفوعاً",
        docsUrl = "https://opencode.ai/docs/zen/",
        defaultModel = "glm-5.3-flash",
        free = false,
        shortName = "OpenCode",
        modelHint = "يستخدم مسار Zen الرسمي (zen/v1) مع ترويسات عميل OpenCode، ثم ينتقل تلقائياً إلى مسار Console (inference) إن لزم. الموديلات المجانية (big-pickle وما ينتهي بـ -free) محجوبة عن التطبيقات الخارجية بـ FreeUsageLimit؛ استخدم موديلاً مدفوعاً برصيد أو مزود OpenCode Go. زر «تحديث» يجلب موديلات حسابك.",
        models = listOf(
            "glm-5.3-flash",
            "deepseek-v4.1-flash",
            "big-pickle",
            "glm-5.3-flash-free",
            "kimi-k2.7-code",
            "minimax-m3",
            "qwen3.8-max",
            "claude-haiku-4-5",
            "gemini-3.5-flash-lite",
            "gpt-5-nano"
        )
    ),
    ProviderInfo(
        id = "opencode-go",
        label = "OpenCode Go",
        tagline = "اشتراك Go — يعمل من هذا التطبيق بنفس مفتاح OpenCode",
        docsUrl = "https://opencode.ai/docs/go/",
        defaultModel = "deepseek-v4.1-flash",
        free = false,
        shortName = "OpenCode Go",
        modelHint = "يتطلب اشتراك OpenCode Go أو Go Plus. استخدم نفس مفتاح OpenCode، واختر موديلاً من قائمة Go. زر «تحديث» يجلب موديلات Go المتاحة لحسابك.",
        models = listOf(
            "deepseek-v4.1-flash",
            "glm-5.3-flash",
            "kimi-k2.7-code",
            "minimax-m3",
            "qwen3.8-max",
            "claude-haiku-5-5",
            "gemini-4-argon",
            "gpt-6-luna",
            "mimo-v2.6-flash",
            "muse-spark-1.3-contributor"
        )
    ),
    ProviderInfo(
        id = "opencode-console",
        label = "OpenCode Console",
        tagline = "رصيد Console المدفوع — مفتاح من opencode.ai/console",
        docsUrl = "https://opencode.ai/docs/zen/",
        defaultModel = "glm-5.3-flash",
        free = false,
        shortName = "OpenCode Console",
        modelHint = "لمفاتيح Console الحديثة ذات الرصيد المدفوع فقط. إن كان مفتاحك من opencode.ai/auth فاستخدم مزود «OpenCode Zen».",
        models = listOf(
            "glm-5.3-flash",
            "deepseek-v4.1-flash",
            "kimi-k2.7-code",
            "minimax-m3",
            "qwen3.8-max",
            "claude-haiku-5-5",
            "gemini-4-argon",
            "gpt-6-luna"
        )
    ),
    ProviderInfo(
        id = "groq",
        label = "Groq",
        tagline = "خطة مجانية — gpt-oss-120b بسرعة عالية",
        docsUrl = "https://console.groq.com/docs/rate-limits",
        defaultModel = "openai/gpt-oss-120b",
        modelHint = "كل موديلات Groq متاحة بالخطة المجانية ضمن حدود الطلبات اليومية لكل موديل. الأقوى عادةً: openai/gpt-oss-120b و meta-llama/llama-4-maverick-17b-128e-instruct و moonshotai/kimi-k2-instruct.",
        models = listOf(
            "openai/gpt-oss-120b",
            "openai/gpt-oss-20b",
            "llama-3.3-70b-versatile",
            "llama-3.1-8b-instant",
            "meta-llama/llama-4-scout-17b-16e-instruct",
            "meta-llama/llama-4-maverick-17b-128e-instruct",
            "moonshotai/kimi-k2-instruct",
            "groq/compound",
            "groq/compound-mini"
        )
    ),
    ProviderInfo(
        id = "cfai",
        label = "Cloudflare Workers AI",
        tagline = "مجاني بلا مفتاح — يعمل عبر خادم الويب فقط",
        docsUrl = "https://developers.cloudflare.com/workers-ai/models/",
        defaultModel = "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
        shortName = "Workers AI",
        modelHint = "يُنفَّذ داخل بوابة الخادم (Cloudflare) بلا مفتاح. اختر «خادم أولاً» أو «خادم فقط» في تبويب مزودات خادم الويب.",
        models = listOf(
            "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
            "@cf/openai/gpt-oss-120b",
            "@cf/qwen/qwen2.5-coder-32b-instruct"
        ),
        keyless = true
    ),
    ProviderInfo(
        id = "cerebras",
        label = "Cerebras",
        tagline = "أسرع استدلال مجاني — gpt-oss-120b",
        docsUrl = "https://inference-docs.cerebras.ai/",
        defaultModel = "gpt-oss-120b",
        endpoint = "https://api.cerebras.ai/v1/chat/completions",
        modelHint = "مفتاح من cloud.cerebras.ai (قد يطلب التسجيل بطاقة للتحقق). سياق الخطة المجانية أصغر من المدفوعة. زر «تحديث» يجلب الموديلات الحالية.",
        models = listOf("gpt-oss-120b", "llama-3.3-70b", "qwen-3-32b")
    ),
    ProviderInfo(
        id = "unorouter",
        label = "UnoRouter",
        tagline = "بوابة مجانية: مئات الموديلات :free بمفتاح واحد",
        docsUrl = "https://unorouter.com/en/docs",
        defaultModel = "deepseek-v4-pro:free",
        shortName = "UnoRouter",
        endpoint = "https://api.unorouter.com/v1/chat/completions",
        modelHint = "مفتاح مجاني من unorouter.com/token (دخول Discord أو GitHub، بلا بطاقة). حد الموديل المجاني نحو طلب كل دقيقة لكل موديل، فبدّل بين الموديلات عند 429. زر «تحديث» يجلب الموديلات المجانية الحية.",
        models = listOf(
            "deepseek-v4-pro:free",
            "glm-5.2:free",
            "gpt-5.5:free",
            "qwen3.5-397b-a17b:free",
            "nemotron-3-ultra-550b-a55b:free",
            "minimax-m2.7:free",
            "gemma-4-31b-it:free",
            "glm-4.5-flash:free"
        )
    ),
    ProviderInfo(
        id = "sambanova",
        label = "SambaNova",
        tagline = "خطة مجانية — Llama وDeepSeek بسرعة عالية",
        docsUrl = "https://docs.sambanova.ai/",
        defaultModel = "Meta-Llama-3.3-70B-Instruct",
        endpoint = "https://api.sambanova.ai/v1/chat/completions",
        modelHint = "مفتاح من cloud.sambanova.ai. الموديلات المتاحة تتغير؛ زر «تحديث» يجلب القائمة الحالية.",
        models = listOf("Meta-Llama-3.3-70B-Instruct", "DeepSeek-R1", "Llama-4-Maverick-17B-128E-Instruct")
    ),
    ProviderInfo(
        id = "openrouter",
        label = "OpenRouter",
        tagline = "موديلات :free — منها نماذج كبيرة (Nemotron 550B)",
        docsUrl = "https://openrouter.ai/docs/api-reference/limits",
        defaultModel = "nvidia/nemotron-3-ultra-550b-a55b:free",
        modelHint = "زر «تحديث» يجلب كل الموديلات المجانية (:free) الحالية، ولا يحتاج مفتاحاً للقائمة. أقوى الخيارات المجانية: nvidia/nemotron-3-ultra-550b-a55b:free و thinkingmachines/inkling:free (سياق مليون) و google/gemma-4-31b-it:free.",
        models = listOf(
            "nvidia/nemotron-3-ultra-550b-a55b:free",
            "thinkingmachines/inkling:free",
            "google/gemma-4-31b-it:free",
            "nvidia/nemotron-3.5-lightning:free",
            "cohere/north-mini-code:free"
        )
    ),
    ProviderInfo(
        id = "cohere",
        label = "Cohere",
        tagline = "مفتاح تجريبي مجاني — 1000 طلب شهرياً",
        docsUrl = "https://docs.cohere.com/docs/rate-limits",
        defaultModel = "north-mini-code-1-0",
        modelHint = "مفتاح Trial يسمح بموديلات Cohere ضمن 1000 طلب شهرياً.",
        models = listOf("north-mini-code-1-0", "command-a-03-2025", "command-r7b-12-2024")
    ),
    ProviderInfo(
        id = "mistral",
        label = "Mistral AI (API)",
        tagline = "مجاني — La Plateforme، موديلات مفتوحة",
        docsUrl = "https://docs.mistral.ai/deployment/laplateforme/overview/",
        defaultModel = "mistral-small-latest",
        shortName = "Mistral",
        endpoint = "https://api.mistral.ai/v1/chat/completions",
        modelHint = "مفتاح مجاني من console.mistral.ai. «تحديث» يعرض موديلات حسابك.",
        models = listOf("mistral-small-latest", "open-mistral-nemo", "pixtral-12b-2409")
    ),
    ProviderInfo(
        id = "together",
        label = "Together AI",
        tagline = "موديلات -Free مجانية بالكامل بدون رصيد",
        docsUrl = "https://docs.together.ai/docs/serverless-models",
        defaultModel = "meta-llama/Llama-3.3-70B-Instruct-Turbo-Free",
        shortName = "Together",
        endpoint = "https://api.together.xyz/v1/chat/completions",
        modelHint = "الموديلات المنتهية بـ -Free مجانية تماماً. «تحديث» يجلب القائمة ويُظهر المجانية منها.",
        models = listOf("meta-llama/Llama-3.3-70B-Instruct-Turbo-Free")
    ),
    ProviderInfo(
        id = "cloudflare",
        label = "Cloudflare Workers AI",
        tagline = "10000 Neuron يومياً — يحتاج Account ID",
        docsUrl = "https://developers.cloudflare.com/workers-ai/platform/pricing/",
        defaultModel = "@cf/openai/gpt-oss-120b",
        needsAccountId = true,
        shortName = "Cloudflare",
        modelHint = "كل موديلات Workers AI تُحتسب من حصة 10000 Neuron المجانية يومياً.",
        models = listOf(
            "@cf/openai/gpt-oss-120b",
            "@cf/openai/gpt-oss-20b",
            "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
            "@cf/meta/llama-3.1-8b-instruct"
        )
    ),
    ProviderInfo(
        id = "deepseek",
        label = "DeepSeek (API)",
        tagline = "مدفوع رخيص — V4.1 Flash للكود",
        docsUrl = "https://api-docs.deepseek.com/quick_start/pricing",
        defaultModel = "deepseek-flash",
        free = false,
        models = listOf("deepseek-flash")
    ),
    ProviderInfo(
        id = "openai",
        label = "OpenAI (API)",
        tagline = "مدفوع — يتطلب رصيداً",
        docsUrl = "https://developers.openai.com/api/docs/models/all",
        defaultModel = "gpt-6-luna",
        free = false,
        models = listOf("gpt-6-luna")
    ),
    ProviderInfo(
        id = "claude",
        label = "Anthropic Claude (API)",
        tagline = "مدفوع — يتطلب رصيداً",
        docsUrl = "https://platform.claude.com/docs/en/about-claude/models/overview",
        defaultModel = "claude-sonnet-5-5",
        free = false,
        shortName = "Claude",
        models = listOf("claude-sonnet-5-5", "claude-haiku-5-5", "claude-opus-5-5")
    ),
    ProviderInfo(
        id = "kilo",
        label = "Kilo Gateway (مجاني)",
        tagline = "بوابة OpenAI-compatible — موديلات :free بدون مفتاح",
        docsUrl = "https://kilo.ai/docs/gateway",
        defaultModel = "kilo-auto/free",
        shortName = "Kilo",
        endpoint = "https://ai-gateway.kilo.ai/api/v1/chat/completions",
        modelHint = "موديلات :free تعمل بدون مفتاح (حد 200 طلب/ساعة لكل IP)، وبالمفتاح ترتفع الحدود وتتاح موديلات أكثر.",
        models = listOf(
            "kilo-auto/free",
            "kilo-auto/efficient",
            "kilo-auto/balanced",
            "kilo-auto/small",
            "kilo-auto/frontier",
            "nvidia/nemotron-3.5-lightning:free",
            "nvidia/nemotron-3.5-super-vl:free",
            "nvidia/nemotron-3.5-content-safety:free",
            "nvidia/nemotron-3-ultra-550b-a55b:free",
            "nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free",
            "cohere/north-mini-code:free",
            "dots-studio/dots-3-note-preview:free",
            "liquid/lfm-2.5-2.6b:free",
            "poolside/laguna-s-2.1:free",
            "poolside/laguna-xs-2.1:free",
            "recursive/flint-v1.0:free",
            "xingchen-agi/xing4.0-29b-a4b:free"
        ),
        keyless = true
    ),
    ProviderInfo(
        id = "llm7",
        label = "LLM7.io (مجاني)",
        tagline = "بدون مفتاح — OpenAI-compatible مع موديلات متعددة",
        docsUrl = "https://docs.llm7.io",
        defaultModel = "default",
        shortName = "LLM7",
        endpoint = "https://api.llm7.io/v1/chat/completions",
        modelHint = "«default» أو «fast» يعملان مجاناً بدون مفتاح. الموديلات المتقدمة تحتاج توكن.",
        models = listOf("default", "fast", "DeepSeek-V4-Flash-0731"),
        keyless = true
    ),
    ProviderInfo(
        id = "aihorde",
        label = "AI Horde (مجاني بلا مفتاح)",
        tagline = "حشد تطوعي مجاني — موديلات مفتوحة المصدر، بدون مفتاح",
        docsUrl = "https://aihorde.net",
        defaultModel = "auto",
        shortName = "AI Horde",
        keyless = true,
        modelHint = "يعمل مجاناً بدون مفتاح عبر المفتاح المجهول. «auto» يترك الاختيار لأي عامل متاح، أو اختر موديلاً محدداً من «تحديث». قد يكون الطابور مزدحماً؛ وضع مفتاح AI Horde من aihorde.net يرفع الأولوية ويكسب نقاطاً.",
        models = listOf(
            "auto",
            "koboldcpp/Rocinante-X-12B-v1",
            "koboldcpp/L3-8B-Stheno-v3.2",
            "koboldcpp/L3-8B-Stheno-v3.2-Q5_K_M",
            "koboldcpp/Angelic_Eclipse-12B",
            "koboldcpp/Skyfall-31B-v4.2",
            "koboldcpp/mini-magnum-12b-v1.1",
            "koboldcpp/gemma-4-31B-it-heretic",
            "koboldcpp/Gemma-4-E4B-Uncensored-HauhauCS-Aggressive-Q4_K_M",
            "koboldcpp/Qwen_Qwen3-0.6B-IQ4_XS",
            "koboldcpp/Qwen/Qwen3.5-0.8B",
            "koboldcpp/Impish_LLAMA_3B",
            "koboldcpp/Qwen2.5-Coder-3B-Instruct",
            "koboldcpp/L3-Super-Nova-RP-8B",
            "koboldcpp/gemma-3-270m-it-F16",
            "wicked-tutu-26b-w8a16",
            "Qwen/Qwen3.5-122B-A10B"
        )
    ),
    ProviderInfo(
        id = "nvidia",
        label = "NVIDIA NIM",
        tagline = "خطة تجريبية مجانية — موديلات Nemotron وGPT-OSS",
        docsUrl = "https://build.nvidia.com",
        defaultModel = "nvidia/nemotron-3-super-120b-a12b",
        shortName = "NVIDIA",
        endpoint = "https://integrate.api.nvidia.com/v1/chat/completions",
        modelHint = "مفتاح مجاني من build.nvidia.com. الاستخدام التجريبي قد يُسجَّل لتحسين الخدمة.",
        models = listOf(
            "nvidia/nemotron-3-super-120b-a12b",
            "openai/gpt-oss-120b",
            "openai/gpt-oss-20b"
        )
    ),
    ProviderInfo(
        id = "ollama",
        label = "Ollama Cloud",
        tagline = "سحابي — موديلات مفتوحة عبر مفتاح API",
        docsUrl = "https://docs.ollama.com/cloud",
        defaultModel = "gpt-oss:120b",
        shortName = "Ollama",
        endpoint = "https://ollama.com/v1/chat/completions",
        modelHint = "أنشئ مفتاحاً من ollama.com ثم الصقه هنا. لا يحتاج تثبيت Ollama محلياً.",
        models = listOf("gpt-oss:120b", "gpt-oss:20b", "deepseek-v4-flash")
    ),
    ProviderInfo(
        id = "ovh",
        label = "OVHcloud AI Endpoints",
        tagline = "مجاني (بحدود) — موديلات مفتوحة مستضافة في أوروبا",
        docsUrl = "https://docs.ovhcloud.com/en/guides/public-cloud/ai-machine-learning/ai-endpoints-getting-started",
        defaultModel = "gpt-oss-120b",
        shortName = "OVH",
        endpoint = "https://oai.endpoints.kepler.ai.cloud.ovh.net/v1/chat/completions",
        modelHint = "يعمل بدون مفتاح بحدود أعلى للتحكم، أو بمفتاح OVH لرفع الحدود.",
        models = listOf(
            "gpt-oss-120b",
            "gpt-oss-20b",
            "Qwen3.8-27B",
            "Qwen3.6-27B",
            "Qwen3.5-397B-A17B",
            "Qwen3.5-9B",
            "Meta-Llama-3_3-70B-Instruct",
            "Mistral-Small-3.2-24B-Instruct-2506",
            "Mistral-Nemo-Instruct-2407",
            "Qwen2.5-VL-72B-Instruct",
            "Qwen3Guard-Gen-0.6B",
            "Qwen3Guard-Gen-8B"
        ),
        keyless = true
    ),
    ProviderInfo(
        id = "zai",
        label = "Z AI (Zhipu)",
        tagline = "خطة مجانية محدودة — نماذج GLM",
        docsUrl = "https://docs.z.ai",
        defaultModel = "glm-4.7-flash",
        shortName = "Z AI",
        endpoint = "https://api.z.ai/api/paas/v4/chat/completions",
        modelHint = "مفتاح من z.ai. موديلات flash أرخص/أسرع، وvision للصور.",
        models = listOf("glm-4.7-flash", "glm-4.6v-flash")
    ),

    ProviderInfo(
        id = "qwen",
        label = "Qwen API",
        tagline = "حصة مجانية جيدة — نماذج قوية",
        docsUrl = "https://qwen.ai",
        defaultModel = "qwen-plus",
        shortName = "Qwen",
        endpoint = "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
        modelHint = "مفاتيح DashScope الصينية تستخدم dashscope.aliyuncs.com، والحسابات الدولية تستخدم dashscope-intl.aliyuncs.com — يمكنك وضع الرابط الكامل في «عنوان وسيط». تأكد أن المفتاح يملك حصة مجانية وأن الموديل متاح له.",
        models = listOf("qwen-plus", "qwen-max")
    ),
    ProviderInfo(
        id = "hf",
        label = "Hugging Face Inference",
        tagline = "نماذج مفتوحة المصدر — مجاني/محدود",
        docsUrl = "https://huggingface.co/docs/inference-providers",
        defaultModel = "deepseek-ai/DeepSeek-V4.1-Flash-1017",
        shortName = "HF",
        endpoint = "https://router.huggingface.co/v1/chat/completions",
        modelHint = "يتطلب توكن Fine-grained بصلاحية «Make calls to Inference Providers» ورصيد/حصة استدلال. راوتر HF لا يوفّر موديلات مجانية؛ للاستخدام المجاني استخدم OpenRouter (موديلات :free) أو Groq عبر البوابة.",
        models = listOf(
            "deepseek-ai/DeepSeek-V4.1-Flash-1017",
            "deepseek-ai/DeepSeek-V4.1-Flash",
            "meta-llama/Llama-3.3-70B-Instruct",
            "Qwen/Qwen3-235B-A22B-Instruct-2507"
        )
    ),
    ProviderInfo(
        id = "fireworks",
        label = "Fireworks AI",
        tagline = "حصة مجانية جيدة — سرعة عالية",
        docsUrl = "https://fireworks.ai",
        defaultModel = "accounts/fireworks/models/llama-v3p1-70b-instruct",
        shortName = "Fireworks",
        endpoint = "https://api.fireworks.ai/inference/v1/chat/completions",
        modelHint = "ممتاز للاختبارات ومقارنة الأداء.",
        models = listOf("accounts/fireworks/models/llama-v3p1-70b-instruct")
    ),
    ProviderInfo(
        id = "perplexity",
        label = "Perplexity API",
        tagline = "بحث + إجابة — حصة مجانية محدودة",
        docsUrl = "https://docs.perplexity.ai",
        defaultModel = "sonar",
        shortName = "Perplexity",
        endpoint = "https://api.perplexity.ai/chat/completions",
        modelHint = "مناسب جدًا للبحث والاستخدام الواقعي.",
        models = listOf("sonar", "sonar-pro")
    ),
    ProviderInfo(
        id = "grok",
        label = "Grok API",
        tagline = "ردود طبيعية قوية",
        docsUrl = "https://docs.x.ai",
        defaultModel = "grok-2-latest",
        shortName = "Grok",
        endpoint = "https://api.x.ai/v1/chat/completions",
        modelHint = "خيار قوي ومفيد في تنوع المزودات. مدفوع على api.x.ai؛ يمكن استبدال العنوان من «عنوان وسيط» ببوابة متوافقة مع OpenAI.",
        models = listOf("grok-2-latest"),
        free = false
    ),
    ProviderInfo(
        id = "you",
        label = "You.com Inference Router (API)",
        tagline = "مدفوع بالاستهلاك — موديلات مفتوحة بواجهة OpenAI مع بحث ويب اختياري",
        docsUrl = "https://you.com/docs/guides/inference-router",
        defaultModel = "kimi-k3",
        free = false,
        shortName = "You.com",
        endpoint = "https://api.you.com/v1/chat/completions",
        modelHint = "مفتاح من you.com/platform (Bearer). دردشة You.com الاستهلاكية أُغلقت وهذه واجهة المطورين البديلة وتُسعَّر حسب الموديل. زر «تحديث» يجلب الموديلات المتاحة لحسابك.",
        models = listOf("kimi-k3", "muse-spark-1.3", "deepseek-v4.1-flash", "glm-5.3")
    ),
    ProviderInfo(
        id = "deepai",
        label = "DeepAI (API — صور)",
        tagline = "واجهة DeepAI الخاصة (ليست OpenAI) — توليد وتعديل صور، تتطلب DeepAI Pro",
        docsUrl = "https://deepai.org/docs#apis",
        defaultModel = "text2img",
        free = false,
        shortName = "DeepAI API",
        modelHint = "مفتاح من deepai.org/dashboard/profile (ترويسة api-key). الواجهة الموثقة صور فقط: اكتب وصف الصورة فيعود رابط النتيجة. للتعديل/التلوين/إزالة الخلفية/التكبير اختر الموديل وأرفق صورة أو ضع رابطها. فحص المزود يستهلك توليدة واحدة. الدردشة المجانية في «DeepAI Chat».",
        models = listOf("text2img", "text2img:hd", "text2img:genius", "text2img:super_genius", "image-editor", "colorizer", "background-remover", "torch-srgan")
    ),
    // ===== دردشات الويب المجانية (بدون مفتاح) =====
    ProviderInfo(
        id = "arena",
        label = "Arena AI (مفتوح بدون مفتاح)",
        tagline = "مباشر ومجاني بالكامل — يعمل بدون مفتاح API",
        docsUrl = "https://arena.ai",
        defaultModel = "default",
        shortName = "Arena AI",
        modelHint = "يفتح منصة Arena AI داخل التطبيق للاستفادة من أقوى النماذج مجاناً.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://arena.ai/submitPrompt?mode=direct-battle&modality=chat&prompt=%D9%85%D8%B1%D8%AD%D8%A8%D8%A7&selectedModel=019f19f2-41f1-7c6d-9891-48d02fd9952c"
    ),
    ProviderInfo(
        id = "duckduckgo_web",
        label = "DuckDuckGo AI Chat (بدون مفتاح)",
        tagline = "مجاني بالكامل وبدون تسجيل دخول — عدة نماذج",
        docsUrl = "https://duckduckgo.com/aichat",
        defaultModel = "default",
        shortName = "DuckDuckGo AI",
        modelHint = "دردشة مجانية بدون تسجيل دخول أو مفتاح، تتيح التبديل بين عدة نماذج داخل الصفحة.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://duck.ai"
    ),
    ProviderInfo(
        id = "gemini_web",
        label = "Google Gemini (دردشة ويب)",
        tagline = "مجاني — دردشة Gemini الرسمية من جوجل",
        docsUrl = "https://gemini.google.com/app",
        defaultModel = "default",
        shortName = "Gemini Web",
        modelHint = "دردشة Gemini الرسمية؛ تحتاج تسجيل دخول بحساب جوجل داخل الصفحة.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://gemini.google.com/"
    ),
    // «Microsoft Copilot (صفحة ويب)» حُذفت: copilot.com يرفض حاويات WebView ويحوّلها إلى صفحة
    // تثبيت التطبيق، فلا يستجيب الجسر هناك. بقيت «GitHub Copilot» لأنها صفحة أخرى تعمل،
    // ومن أراد صفحة ويب مماثلة يضيفها بالرابط من «➕ صفحاتي الخاصة (ويب)».
    ProviderInfo(
        id = "ptero_web",
        label = "Ptero (بدون مفتاح)",
        tagline = "مجاني بدون تسجيل — عدة نماذج (DeepSeek وQwen وGLM وMiniMax)",
        docsUrl = "https://ptero.pro",
        defaultModel = "default",
        shortName = "Ptero",
        modelHint = "دردشة مجانية كضيف؛ في أول فتح اقبل الشروط واختر اسماً من «فتح الجلسة» مرة واحدة ثم يعمل الإرسال تلقائياً.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://ptero.pro/"
    ),
    ProviderInfo(
        id = "lumo_web",
        label = "Lumo من Proton (بدون مفتاح)",
        tagline = "مجاني كضيف — مساعد Proton الخاص",
        docsUrl = "https://lumo.proton.me",
        defaultModel = "default",
        shortName = "Lumo",
        modelHint = "وضع الضيف من Proton بلا حساب؛ قد يطلب قبول الشروط في أول فتح من «فتح الجلسة».",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://lumo.proton.me/guest"
    ),
    ProviderInfo(
        id = "github_copilot_web",
        label = "GitHub Copilot (بدون مفتاح)",
        tagline = "مجاني محدود — دردشة Copilot داخل GitHub",
        docsUrl = "https://github.com/copilot",
        defaultModel = "default",
        shortName = "GitHub Copilot",
        modelHint = "تحتاج تسجيل دخول بحساب GitHub، وتتوفر حصة مجانية محدودة.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://github.com/copilot"
    ),
    ProviderInfo(
        id = "claude_web",
        label = "Claude.ai (بدون مفتاح)",
        tagline = "مجاني بحصة يومية — دردشة Claude الرسمية",
        docsUrl = "https://claude.ai",
        defaultModel = "default",
        shortName = "Claude Web",
        modelHint = "دردشة Claude الرسمية من Anthropic؛ تحتاج تسجيل دخول وتوفر حصة يومية.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://claude.ai"
    ),
    ProviderInfo(
        id = "deepseek_web",
        label = "DeepSeek Chat (بدون مفتاح)",
        tagline = "مجاني — دردشة DeepSeek الرسمية",
        docsUrl = "https://chat.deepseek.com",
        defaultModel = "default",
        shortName = "DeepSeek Chat",
        modelHint = "دردشة DeepSeek الرسمية مجانية؛ قد تحتاج تسجيل دخول بسيط داخل الصفحة.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://chat.deepseek.com"
    ),
    ProviderInfo(
        id = "chatgpt_web",
        label = "ChatGPT (بدون مفتاح)",
        tagline = "مجاني بحصة محدودة — دردشة ChatGPT الرسمية",
        docsUrl = "https://chatgpt.com",
        defaultModel = "default",
        shortName = "ChatGPT",
        modelHint = "دردشة ChatGPT الرسمية من OpenAI؛ تحتاج تسجيل دخول وتوفر حصة محدودة.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://chatgpt.com"
    ),
    ProviderInfo(
        id = "mistral_web",
        label = "Mistral Le Chat (بدون مفتاح)",
        tagline = "مجاني — دردشة Mistral الرسمية",
        docsUrl = "https://chat.mistral.ai",
        defaultModel = "default",
        shortName = "Le Chat",
        modelHint = "دردشة Mistral الرسمية مجانية؛ قد تحتاج تسجيل دخول بسيط داخل الصفحة.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://chat.mistral.ai"
    ),
    ProviderInfo(
        id = "qwen_web",
        label = "Qwen Chat (بدون مفتاح)",
        tagline = "مجاني — نماذج Qwen داخل متصفح مدمج",
        docsUrl = "https://chat.qwen.ai",
        defaultModel = "default",
        shortName = "Qwen Chat",
        modelHint = "دردشة Qwen الرسمية مجانية؛ قد تحتاج تسجيل دخول بسيط داخل الصفحة.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://chat.qwen.ai"
    ),
    ProviderInfo(
        id = "perplexity_web",
        label = "Perplexity AI (بدون مفتاح)",
        tagline = "مجاني — بحث ذكي مع إجابات مصدرة",
        docsUrl = "https://www.perplexity.ai",
        defaultModel = "default",
        shortName = "Perplexity",
        modelHint = "محرك بحث ذكي يعرض المصادر مع الإجابات؛ مجاني مع حدود استخدام.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://www.perplexity.ai"
    ),
    ProviderInfo(
        id = "grok_web",
        label = "Grok (بدون مفتاح)",
        tagline = "مجاني محدود — دردشة Grok من xAI",
        docsUrl = "https://grok.com",
        defaultModel = "default",
        shortName = "Grok",
        modelHint = "دردشة Grok الرسمية من xAI؛ قد تحتاج تسجيل دخول داخل الصفحة.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://grok.com"
    ),
    ProviderInfo(
        id = "poe_web",
        label = "Poe (بدون مفتاح)",
        tagline = "مجاني محدود — عدة نماذج في مكان واحد",
        docsUrl = "https://poe.com",
        defaultModel = "default",
        shortName = "Poe",
        modelHint = "منصة تجمع عدة نماذج؛ قد تحتاج تسجيل دخول داخل الصفحة.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://poe.com"
    ),
    ProviderInfo(
        id = "meta_web",
        label = "Meta AI (بدون مفتاح)",
        tagline = "مجاني — مساعد Meta داخل المتصفح",
        docsUrl = "https://www.meta.ai",
        defaultModel = "default",
        shortName = "Meta AI",
        modelHint = "دردشة Meta AI الرسمية؛ قد تحتاج تسجيل دخول بحساب Meta.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://www.meta.ai"
    ),
    ProviderInfo(
        id = "zai_web",
        label = "Z.ai Chat (بدون مفتاح)",
        tagline = "مجاني — نماذج GLM من Zhipu",
        docsUrl = "https://chat.z.ai",
        defaultModel = "default",
        shortName = "Z.ai",
        modelHint = "دردشة Z.ai الرسمية بنماذج GLM؛ قد تحتاج تسجيل دخول.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://chat.z.ai"
    ),
    // «You.com Chat (صفحة ويب)» حُذفت: You.com أغلق دردشته الاستهلاكية، والصفحة لم تعد تُجري
    // محادثة من حاوية WebView. للاستخدام الفعلي بقيت «You.com Inference Router (API)» بمفتاحه.
    ProviderInfo(
        id = "deepai_web",
        label = "DeepAI Chat (بدون مفتاح)",
        tagline = "مجاني — دردشة DeepAI الرسمية (deepai.org/chat)، الوضع Standard",
        docsUrl = "https://deepai.org/chat",
        defaultModel = "default",
        shortName = "DeepAI Chat",
        modelHint = "صفحة DeepAI Chat نفسها (لا علاقة لها بـ DeepSeek ولا بواجهة DeepAI API للصور): " +
            "محررها #persistentChatbox وزر إرسالها #chatSubmitButton — سُمّيا صراحة في جسر الويب لأن " +
            "الزر بلا تسمية تصل إليها المحددات العامة وللصفحة إيقاع خاص في قبول النص. الوضع Standard " +
            "مجاني؛ Genius وSuper Genius يتطلبان DeepAI Pro.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://deepai.org/chat"
    ),
    // LION-WEBFIX-758: كانت محاولة سابقة تُسجّل هذا المزود يدوياً عبر WebProviders.kt بصنف
    // ProviderRegistry غير موجود فكسرت الترجمة (البناء 758/759). التسجيل هنا وحده كافٍ:
    // webviewUrl يشتق المجموعة WEB فيلتقطها الجسر والمنتقي والإعدادات والتوجيه تلقائياً،
    // ومحددات DOM له في WebSiteAdapters.SPECS. لا قائمة تسجيل يدوي ولا سكربت JS خاص.
    ProviderInfo(
        id = "aifreeforever_web",
        label = "AIFreeForever (بدون مفتاح)",
        tagline = "مجاني — دردشة AIFreeForever بنماذج متعددة (Claude Haiku وغيرها)",
        docsUrl = "https://aifreeforever.com",
        defaultModel = "default",
        shortName = "AIFreeForever",
        modelHint = "تفتح مباشرة على دردشة Claude Haiku 5.5، ويلتقط الجسر الجواب من بثّ الموقع نفسه كمزود API. " +
            "نماذج أخرى جاهزة تظهر كمزودات «AIFreeForever · …»، ولأي نموذج آخر أضف رابطه (aifreeforever.com/chat/<نموذج>) " +
            "فيرث الربط تلقائياً. الموقع خلف حماية Cloudflare وقد يطلب التحقق أو رمزاً بالبريد بعد عدة رسائل: أكمله من «الجلسة».",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://aifreeforever.com/chat/claude-haiku-5-5"
    ),
    ProviderInfo(
        id = "aistudio_web",
        label = "Google AI Studio (بدون مفتاح)",
        tagline = "مجاني — تجربة نماذج Gemini مباشرة",
        docsUrl = "https://aistudio.google.com",
        defaultModel = "default",
        shortName = "AI Studio",
        modelHint = "واجهة Google AI Studio الرسمية؛ تحتاج تسجيل دخول بحساب جوجل.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://aistudio.google.com"
    ),

    // ===== أدوات الصور والصوت والفيديو =====
    ProviderInfo(
        id = "deepai_img",
        label = "DeepAI Image (بدون مفتاح)",
        tagline = "مولد صور DeepAI — الجودة العليا تتطلب Pro",
        docsUrl = "https://deepai.org/machine-learning-model/text2img",
        defaultModel = "default",
        shortName = "DeepAI Image",
        modelHint = "توليد صور من النص عبر صفحة DeepAI.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://deepai.org/machine-learning-model/text2img",
        category = "image"
    ),
    ProviderInfo(
        id = "bing_create",
        label = "Bing Image Creator (بدون مفتاح)",
        tagline = "مجاني — توليد صور DALL-E من مايكروسوفت",
        docsUrl = "https://www.bing.com/images/create",
        defaultModel = "default",
        shortName = "Bing Creator",
        modelHint = "توليد صور بالذكاء الاصطناعي؛ يتطلب تسجيل دخول بحساب مايكروسوفت.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://www.bing.com/images/create",
        category = "image"
    ),
    ProviderInfo(
        id = "leonardo_web",
        label = "Leonardo AI (بدون مفتاح)",
        tagline = "مجاني — حصة يومية لتوليد وتعديل الصور",
        docsUrl = "https://app.leonardo.ai",
        defaultModel = "default",
        shortName = "Leonardo",
        modelHint = "منصة احترافية لتوليد وتحرير الصور؛ حصة يومية مجانية مع تسجيل دخول.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://app.leonardo.ai",
        category = "image"
    ),
    ProviderInfo(
        id = "ideogram_web",
        label = "Ideogram (بدون مفتاح)",
        tagline = "مجاني — ممتاز للنصوص داخل الصور والتصاميم",
        docsUrl = "https://ideogram.ai",
        defaultModel = "default",
        shortName = "Ideogram",
        modelHint = "يتميز بكتابة نصوص داخل الصور بدقة؛ حصة يومية مجانية مع تسجيل دخول.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://ideogram.ai",
        category = "image"
    ),
    ProviderInfo(
        id = "craiyon_web",
        label = "Craiyon (بدون مفتاح)",
        tagline = "مجاني تماماً — توليد صور بدون تسجيل",
        docsUrl = "https://www.craiyon.com",
        defaultModel = "default",
        shortName = "Craiyon",
        modelHint = "توليد صور مجاني بدون حساب؛ جودة أبسط لكنه سريع ومباشر.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://www.craiyon.com",
        category = "image"
    ),
    ProviderInfo(
        id = "perchance_img",
        label = "Perchance Image (بدون مفتاح)",
        tagline = "مجاني تماماً — توليد صور بدون حدود تقريباً",
        docsUrl = "https://perchance.org/ai-text-to-image-generator",
        defaultModel = "default",
        shortName = "Perchance",
        modelHint = "مولد صور مجاني بدون تسجيل دخول وبدون حدود صارمة.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://perchance.org/ai-text-to-image-generator",
        category = "image"
    ),
    ProviderInfo(
        id = "luma_web",
        label = "Luma Dream Machine (بدون مفتاح)",
        tagline = "مجاني — فيديو واقعي من نص أو صورة",
        docsUrl = "https://dream-machine.lumalabs.ai",
        defaultModel = "default",
        shortName = "Luma",
        modelHint = "توليد فيديو قصير عالي الجودة؛ حصة مجانية يومية مع تسجيل دخول.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://dream-machine.lumalabs.ai",
        category = "video"
    ),
    ProviderInfo(
        id = "kling_web",
        label = "Kling AI (بدون مفتاح)",
        tagline = "مجاني — فيديو وأنيميشن متقدم",
        docsUrl = "https://app.klingai.com",
        defaultModel = "default",
        shortName = "Kling",
        modelHint = "فيديو واقعي وأنيميشن؛ رصيد يومي مجاني مع تسجيل دخول.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://app.klingai.com",
        category = "video"
    ),
    ProviderInfo(
        id = "hailuo_web",
        label = "Hailuo AI Video (بدون مفتاح)",
        tagline = "مجاني — فيديو من MiniMax بجودة عالية",
        docsUrl = "https://hailuoai.video",
        defaultModel = "default",
        shortName = "Hailuo",
        modelHint = "توليد فيديو قصير؛ حصة مجانية يومية مع تسجيل دخول.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://hailuoai.video",
        category = "video"
    ),
    ProviderInfo(
        id = "pika_web",
        label = "Pika (بدون مفتاح)",
        tagline = "مجاني — مؤثرات وأنيميشن للفيديو",
        docsUrl = "https://pika.art",
        defaultModel = "default",
        shortName = "Pika",
        modelHint = "مؤثرات فيديو ممتعة وأنيميشن؛ حصة مجانية مع تسجيل دخول.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://pika.art",
        category = "video"
    ),
    ProviderInfo(
        id = "suno_web",
        label = "Suno Music (بدون مفتاح)",
        tagline = "مجاني — توليد أغانٍ وموسيقى كاملة",
        docsUrl = "https://suno.com",
        defaultModel = "default",
        shortName = "Suno",
        modelHint = "توليد أغانٍ بالكلمات واللحن؛ حصة يومية مجانية مع تسجيل دخول.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://suno.com",
        category = "audio"
    ),
    ProviderInfo(
        id = "udio_web",
        label = "Udio Music (بدون مفتاح)",
        tagline = "مجاني — موسيقى وأغانٍ بجودة استوديو",
        docsUrl = "https://www.udio.com",
        defaultModel = "default",
        shortName = "Udio",
        modelHint = "بديل قوي لـ Suno لتوليد الموسيقى؛ حصة مجانية مع تسجيل دخول.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://www.udio.com",
        category = "audio"
    ),
    ProviderInfo(
        id = "ttsmaker_web",
        label = "TTSMaker صوت (بدون مفتاح)",
        tagline = "مجاني تماماً — تحويل النص إلى كلام",
        docsUrl = "https://ttsmaker.com",
        defaultModel = "default",
        shortName = "TTSMaker",
        modelHint = "تحويل نصوص إلى صوت طبيعي بعشرات اللغات ومنها العربية؛ بدون تسجيل.",
        models = listOf("default"),
        keyless = true,
        webviewUrl = "https://ttsmaker.com",
        category = "audio"
    ),
    ProviderInfo(
        id = "playground",
        label = "Playground AI",
        tagline = "مجاني محدود — توليد صور وتصميم",
        docsUrl = "https://playground.com",
        defaultModel = "default",
        shortName = "Playground",
        modelHint = "توليد وتحرير صور؛ حصة مجانية يومية.",
        models = listOf("default"),
        keyless = true,
        category = "image",
        webviewUrl = "https://playground.com"
    ),
    ProviderInfo(
        id = "recraft",
        label = "Recraft",
        tagline = "مجاني محدود — صور ورسوم متجهة",
        docsUrl = "https://www.recraft.ai",
        defaultModel = "default",
        shortName = "Recraft",
        modelHint = "توليد صور وSVG؛ حصة مجانية محدودة.",
        models = listOf("default"),
        keyless = true,
        category = "image",
        webviewUrl = "https://www.recraft.ai"
    ),
    ProviderInfo(
        id = "firefly",
        label = "Adobe Firefly",
        tagline = "مجاني محدود — توليد صور من Adobe",
        docsUrl = "https://firefly.adobe.com",
        defaultModel = "default",
        shortName = "Firefly",
        modelHint = "توليد صور رسمي من Adobe؛ يحتاج حساب Adobe.",
        models = listOf("default"),
        keyless = true,
        category = "image",
        webviewUrl = "https://firefly.adobe.com"
    ),
    ProviderInfo(
        id = "pollinations",
        label = "Pollinations",
        tagline = "مجاني — توليد صور بلا مفتاح، ومفتاح مجاني لتعديل ودمج الصور بالذكاء الاصطناعي",
        docsUrl = "https://pollinations.ai",
        defaultModel = "default",
        shortName = "Pollinations",
        modelHint = "توليد الصور يعمل بلا حساب. أضف مفتاحاً مجانياً من enter.pollinations.ai/keys لتفعيل أداة image_ai (تعديل صورة بأمر نصي، دمج عدة صور، نقل أسلوب فني) بنموذج مفتوح المصدر.",
        models = listOf("default"),
        keyless = true,
        category = "image",
        webviewUrl = "https://pollinations.ai"
    ),
    ProviderInfo(
        id = "elevenlabs",
        label = "ElevenLabs",
        tagline = "مجاني محدود — تحويل النص إلى صوت",
        docsUrl = "https://elevenlabs.io",
        defaultModel = "default",
        shortName = "ElevenLabs",
        modelHint = "أصوات واقعية متعددة اللغات؛ حصة مجانية شهرية.",
        models = listOf("default"),
        keyless = true,
        category = "audio",
        webviewUrl = "https://elevenlabs.io"
    ),
    ProviderInfo(
        id = "runway",
        label = "Runway",
        tagline = "مجاني محدود — فيديو وتحرير إبداعي",
        docsUrl = "https://app.runwayml.com",
        defaultModel = "default",
        shortName = "Runway",
        modelHint = "توليد فيديو وتحرير؛ يحتاج حساباً وحصة مجانية محدودة.",
        models = listOf("default"),
        keyless = true,
        category = "video",
        webviewUrl = "https://app.runwayml.com"
    )
) + aifreeforeverProviders()

/**
 * المدمجون + المنصات التي أضافها المستخدم (UserPlatforms) + صفحات الويب المضافة بالرابط
 * (UserWebSites)، تُقرأ ديناميكياً عند كل وصول. الصفحات المضافة لا تحتاج تسجيلاً في أي مكان
 * آخر: مجموعة WEB مشتقة من webviewUrl، فيلتقطها الجسر والمنتقي والإعدادات والتوجيه تلقائياً.
 */
val PROVIDERS: List<ProviderInfo>
    get() {
        val removed = ProviderRemoval.removedIds()
        return (BUILTIN_PROVIDERS + UserPlatforms.infos() + UserWebSites.infos()).let { all ->
            if (removed.isEmpty()) all else all.filterNot { it.id in removed }
        }
    }

/** هل المزود مفعّل؟ الافتراضي مفعّل حتى لا يتغير سلوك الإصدارات السابقة. */
fun providerEnabled(prefs: SharedPreferences, id: String): Boolean =
    prefs.getBoolean("enabled_$id", true)

fun setProviderEnabled(prefs: SharedPreferences, id: String, enabled: Boolean) {
    prefs.edit().putBoolean("enabled_$id", enabled).apply()
}

fun providerInfo(id: String): ProviderInfo {
    PROVIDERS.firstOrNull { it.id == id }?.let { return it }
    // المزودون المستوردون (imp_*) ليسوا Gemini؛ نعيد بطاقة مستقلة حتى لا يختلط
    // الاسم أو الموديل أو حالة الاتصال بأي مزود آخر.
    if (id.startsWith("imp_")) {
        val label = id.removePrefix("imp_").ifBlank { id }
        return ProviderInfo(
            id = id,
            label = label,
            tagline = "مزود مستورد",
            docsUrl = "",
            defaultModel = "default",
            shortName = label,
            keyless = true,
            custom = true
        )
    }
    return PROVIDERS.firstOrNull { it.id == "gemini" } ?: PROVIDERS.firstOrNull() ?: BUILTIN_PROVIDERS.first()
}
