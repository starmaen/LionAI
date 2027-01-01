package com.lion.ai.web
import android.content.SharedPreferences
import java.net.URI
import org.json.JSONObject
import com.lion.ai.Message
import com.lion.ai.data.UserWebSites
import com.lion.ai.providers.AIFREEFOREVER_MODELS
import com.lion.ai.providers.PROVIDERS
import com.lion.ai.providers.ProviderGroup
import com.lion.ai.providers.ProviderInfo

/** DOM adapters are NOT API mappings. Selectors are version-sensitive and never imply a verified site. */
data class WebSiteAdapter(
    val id: String, val url: String, val hosts: Set<String>,
    val input: String, val send: String, val answer: String,
    val stop: String, val complete: String,
    /** false = never guess the reply from page-text diffs (it would capture reasoning/thinking text). */
    val fallback: Boolean = true,
    /** true = the reply may be split across several answer nodes: join all new ones in page order. */
    val joinAnswers: Boolean = false,
    /** How long the reply text must stay unchanged before it counts as finished (0 = default 2s). */
    val settleMs: Int = 0,
    /** Selector of the site's own error message (shown instead of a reply); empty = none known. */
    val error: String = "",
    /** مداخل بديلة لنفس الخدمة تُجرَّب آلياً عند فشل تحميل المدخل الأساسي (رفض/تحويل). */
    val altUrls: List<String> = emptyList(),
    /** true = التقاط شبكة الصفحة: يقرأ الجسر جواب طلب الدردشة الفعلي من بثّ الموقع (كمزود API) بدل نص الصفحة. */
    val tap: Boolean = false,
    /** تعابير نمطية تُحذف من الجواب الملتقط من نص الصفحة (تذييل/مؤشرات الموقع). */
    val noise: List<String> = emptyList(),
    /** تعبير نمطي لنص مؤشر «الموقع يعمل الآن» (مثل «AI is thinking») حين لا يوجد زر إيقاف معروف. */
    val busyText: String = "",
    /** "image" / "video" / "audio" لصفحة وسائط: يُلتقط الملف الناتج لا النص. */
    val media: String = ""
) {
    /** النطاقات المقبولة: المعرَّفة + ما تعلّمه الجسر من تحويل صفحة أضافها المستخدم (www ← chat وأمثالها). */
    fun allHosts(): Set<String> = hosts + learnedFor(id)

    fun accepts(url: String): Boolean {
        val known = allHosts()
        val strict = runCatching {
            val uri = URI(url)
            uri.scheme == "https" && uri.host?.lowercase() in known && uri.userInfo == null
        }.getOrNull()
        if (strict != null) return strict
        // LION-WEBFIX-1: عنوان فيه محارف لا يقبلها java.net.URI كان يُعدّ «صفحة أخرى» فيفشل الطلب قبل الكتابة.
        val m = Regex("^https://([^/?#@\\s]+)", RegexOption.IGNORE_CASE).find(url.trim()) ?: return false
        return m.groupValues[1].substringBefore(':').lowercase() in known
    }

    fun entries(): List<String> = (listOf(url) + altUrls).distinct()

    companion object {
        /** نطاقات تحويل تعلّمها الجسر لصفحات المستخدم (بالمعرّف): في الذاكرة، وتُحفظ أيضاً في بطاقة الصفحة. */
        val learnedHosts = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()

        /** LION-LEARN-PERSIST: قفل التعلم/الاستعادة كي يكون الحفظ والإنعاش آمنين من خيوط متعددة. */
        private val learnLock = Any()

        /**
         * LION-LEARN-PERSIST: خطاف حفظ اختياري يربطه مضيف الجلسات الذي يملك SharedPreferences
         * (نفس المخزن الذي يحفظ روابط المحادثات web_chat_url_*). يُستدعى بعد كل تعلم جديد
         * بخريطة التعلم كاملة (معرّف ← النطاقات). بلا ربط يبقى التعلم في الذاكرة فقط،
         * فتعمل اختبارات JVM والتشغيل بلا سياق أندرويد كما كانت.
         */
        @Volatile var persistence: ((Map<String, Set<String>>) -> Unit)? = null

        /** رافع ما حفظه التشغيل السابق؛ يُستهلك مرة واحدة عند أول وصول للنطاقات المتعلَّمة. */
        @Volatile private var restoreLoader: (() -> Map<String, Set<String>>)? = null
        @Volatile private var restored = false

        fun learn(id: String, host: String) {
            val h = host.trim().lowercase()
            if (h.isBlank()) return
            synchronized(learnLock) {
                learnedHosts[id] = (learnedHosts[id] ?: emptySet()) + h
                // فشل الحفظ لا يمس التعلم في الذاكرة: التخزين تحسين لا شرط (ويظل حفظ بطاقة الصفحة كما هو).
                runCatching { persistence?.invoke(learnedHosts.toMap()) }
            }
        }

        /** ربط التخزين: [store] يحفظ كل تعلم جديد، و[loader] يقرأ المحفوظ سابقاً عند أول وصول. */
        fun wirePersistence(
            store: ((Map<String, Set<String>>) -> Unit)?,
            loader: (() -> Map<String, Set<String>>)? = null
        ) {
            synchronized(learnLock) {
                persistence = store
                restoreLoader = loader
                restored = loader == null
            }
        }

        /** النطاقات المتعلَّمة لمعرّف، مع تحميل كسول مرة واحدة لما حفظه التشغيل السابق. */
        fun learnedFor(id: String): Set<String> {
            if (!restored) synchronized(learnLock) {
                if (!restored) {
                    restored = true
                    val saved = runCatching { restoreLoader?.invoke() }.getOrNull().orEmpty()
                    saved.forEach { (key, hosts) ->
                        val clean = hosts.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
                        if (clean.isNotEmpty()) learnedHosts[key] = (learnedHosts[key] ?: emptySet()) + clean
                    }
                }
            }
            return learnedHosts[id] ?: emptySet()
        }

        /** تصفير حالة التعلم والربط (اختبارات JVM فقط: الجسر مفرد يعيش عبر العملية كلها). */
        internal fun resetLearnedForTest() {
            synchronized(learnLock) {
                learnedHosts.clear()
                persistence = null
                restoreLoader = null
                restored = false
            }
        }
    }

    fun json(): JSONObject = JSONObject().put("id", id).put("hosts", org.json.JSONArray(allHosts().toList()))
        .put("input", input).put("send", send).put("answer", answer)
        .put("stop", stop).put("complete", complete).put("fallback", fallback).put("joinAnswers", joinAnswers).put("settleMs", settleMs).put("error", error)
        .put("tap", tap).put("noise", org.json.JSONArray(noise)).put("busyText", busyText).put("media", media)
}

object WebSiteAdapters {
    /** بادئة مفاتيح تجاوز المحددات لكل موقع (تكتبها «محددات المطور» وتقرؤها [get]). */
    const val DOM_PREFIX = "web_dom_"
    private const val INPUT = "textarea, [contenteditable='true'][role='textbox'], [contenteditable='true'].ProseMirror, [contenteditable='true']"
    private const val SEND = "button[data-testid='send-button'], button[data-testid*='send'], button.send-button, button[aria-label='Send'], button[aria-label='Send message'], button[aria-label='Send Message'], button[aria-label*='Send'], button[aria-label*='إرسال'], button[type='submit'], [role='button'][aria-label*='Send'], [role='button'][aria-label*='إرسال']"
    private const val STOP = "button[data-testid='stop-button'], button.stop-button, button[aria-label='Stop'], button[aria-label='Stop generating'], button[aria-label='Stop response'], button[aria-label='Stop generation'], button[aria-label*='Stop'], button[aria-label*='إيقاف']"
    private const val COMPLETE = "button[aria-label*='Copy'], button[aria-label*='نسخ'], button[data-testid*='copy'], button[data-test-id*='copy'], button[title*='Copy'], button[title*='نسخ'], [data-state='complete']"
    private const val ANSWER = "[data-message-role='assistant'], [data-message-author-role='assistant'], [data-role='assistant'], [data-testid='assistant-message'], [data-testid*='assistant-message']"

    internal data class Spec(
        val url: String? = null,
        val hosts: Set<String> = emptySet(),
        val input: String = "",
        val send: String = "",
        val answer: String = "",
        val stop: String = "",
        val complete: String = "",
        val fallback: Boolean = true,
        val joinAnswers: Boolean = false,
        val settleMs: Int = 0,
        /** true = use only this site's answer selector, not the generic assistant-role ones. */
        val exclusiveAnswer: Boolean = false,
        val error: String = "",
        val altUrls: List<String> = emptyList(),
        val tap: Boolean = false,
        val noise: List<String> = emptyList(),
        val busyText: String = ""
    )

    /**
     * AIFreeForever (Astro): لكل نموذج صفحة دردشة مباشرة /chat/<model> فيها مربع الكتابة مفتوحاً (الجذر يفتح واجهة
     * «نص/صور» فلا يصل الجسر إلى الحقل). المحرر textarea بنص إرشادي «Ask AI anything…» وفي المحادثة «Reply to …»،
     * وزر الإرسال سهم أيقوني بلا تسمية (يكشفه الجسر بالموضع). الصفحة تخلط الجواب بأزرار نسخ/تعديل وتذييل
     * «You are chatting with AI…» واقتراحات متابعة ومؤشر «AI is thinking»، ولا سمة دور ثابتة للجواب؛ لذلك
     * LION-TAP-1: يُقرأ الجواب من بثّ طلب الدردشة نفسه (كمزود API) ويبقى التقاط الصفحة احتياطاً بحذف الضجيج المعروف.
     * الموقع خلف Cloudflare وقد يطلب رمز تحقق بالبريد بعد عدة رسائل: يعرض الجسر سببه (رفض الطلب) ولا يخمّن.
     */
    private val AIFF_BASE = Spec(
        hosts = setOf("aifreeforever.com", "www.aifreeforever.com"),
        input = "textarea[placeholder*='Ask AI' i], textarea[placeholder*='Reply to' i], textarea[placeholder*='Message' i]",
        settleMs = 5000,
        tap = true,
        busyText = "AI is thinking",
        noise = listOf(
            "You are chatting with AI \\([^)]*\\)\\. It is not human and can make mistakes\\.?",
            "AI is thinking"
        )
    )

    /** Site extras are UNIONED with the generic selectors so a narrow site rule cannot disable the shared bridge. */
    private val SPECS = mapOf(
        "arena" to Spec(
            url = "https://arena.ai/text/direct",
            hosts = setOf("arena.ai"),
            input = "textarea[name='message'], [data-testid*='prompt'], [data-testid*='composer']",
            // Verified on a real page report: the final answer is div.prose OUTSIDE the .not-prose
            // thinking widget and OUTSIDE the user's bubble (max-w-prose). Never match those.
            answer = "div.prose:not(.not-prose *):not([class*='max-w-prose'] *):not(.text-interactive-negative)",
            // Real page report: Arena shows its own failures as div.prose.text-interactive-negative.
            error = "div.prose.text-interactive-negative",
            fallback = false
        ),
        "duckduckgo_web" to Spec(
            url = "https://duck.ai",
            hosts = setOf("duck.ai", "duckduckgo.com"),
            input = "[name='user-prompt'], textarea[name='prompt']",
            answer = "[class*='assistantMessage'], [data-testid='assistant-message']"
        ),
        "gemini_web" to Spec(
            url = "https://gemini.google.com/",
            hosts = setOf("gemini.google.com"),
            input = "rich-textarea .ql-editor[contenteditable='true'], rich-textarea [contenteditable='true'], .ql-editor[contenteditable='true'], div[role='textbox'][contenteditable='true'], textarea",
            send = "button.send-button, button[aria-label='Send message'], button[aria-label*='Send'], button[mattooltip*='Send'], button:has(mat-icon[fonticon='send'])",
            // الجواب فقط: لا رسالة المستخدم (user-query) ولا مسودات الرد.
            answer = "model-response message-content .markdown, model-response .model-response-text, model-response message-content, [id^='model-response-message-content'], .response-container .markdown",
            stop = "button.stop-button, button[aria-label='Stop response'], button[aria-label*='Stop'], button:has(mat-icon[fonticon='stop'])",
            settleMs = 3000,
            error = "error-message, .error-message, [data-test-id='error-message']"
        ),
        // "copilot_web" و "you_web" حُذفتا من التطبيق: الصفحتان لا تعملان (copilot.com يرفض WebView
        // ويحوّل إلى متجر التطبيقات، وyou.com أغلق دردشته الاستهلاكية). أُبقي GitHub Copilot
        // (github_copilot_web) لأنه صفحة أخرى تعمل، ومزوّد You.com API لأنه واجهة مفتاح لا صفحة ويب.
        "ptero_web" to Spec(
            url = "https://ptero.pro/",
            hosts = setOf("ptero.pro", "www.ptero.pro"),
            // غير مُتحقق منه على صفحة حقيقية: محددات عامة + التقاط احتياطي بنص الصفحة.
            // استخدم «تقرير البنية» من إعدادات Lion Chat لضبطها إن لزم.
            input = "textarea, [contenteditable='true']",
            answer = "[class*='assistant'], [class*='bot-message'], [class*='ai-message'], [class*='message'][class*='ai'], .markdown, .markdown-body",
            settleMs = 3000
        ),
        "lumo_web" to Spec(
            url = "https://lumo.proton.me/guest",
            hosts = setOf("lumo.proton.me"),
            // غير مُتحقق منه على صفحة حقيقية (تطبيق JS): محددات عامة + التقاط احتياطي.
            input = "[contenteditable='true'][role='textbox'], div[contenteditable='true'], textarea",
            answer = "[class*='lumo-markdown'], [class*='assistant-msg'], [class*='assistant'], [data-testid*='assistant'], [class*='markdown']",
            settleMs = 3500
        ),
        "github_copilot_web" to Spec(
            hosts = setOf("github.com", "copilot.github.com"),
            input = "#copilot-chat-textarea, textarea[name='copilot-chat']",
            // Verified on a real page report: replies are div.markdown-body blocks (a reply can span several).
            answer = "div.markdown-body.copilot-chat-compact-tables, [data-testid='copilot-chat-message-assistant']",
            stop = "button:has(svg.octicon-square-fill), button:has(svg.octicon-stop)",
            fallback = false,
            joinAnswers = true,
            settleMs = 6000
        ),
        "claude_web" to Spec(
            url = "https://claude.ai/new",
            hosts = setOf("claude.ai"),
            input = ".ProseMirror[contenteditable='true'], [contenteditable='true'][role='textbox']",
            send = "button[aria-label='Send message'], button[aria-label='Send Message']",
            // LION-CHAT-KEEP-4: ردّ Claude بنص متغيّر داخل .font-claude-response؛ نضيف نمطاً أوسع على
            // نفس عائلة الصنف يبقى صالحاً إن غيّر الموقع اللاحقة، دون المساس بالتفكير أو رسالة المستخدم.
            answer = "[data-is-streaming] .font-claude-response, .font-claude-response, [class*='claude-response']"
        ),
        "deepseek_web" to Spec(
            hosts = setOf("chat.deepseek.com", "deepseek.com"),
            input = "textarea#chat-input, textarea[placeholder], .ds-scroll-area textarea",
            // Real page report: the send control is a div[role=button] (circle, filled), not a <button>.
            send = "div.ds-button--primary.ds-button--filled.ds-button--circle[role='button']",
            // الجواب النهائي فقط: لا كتلة التفكير ولا رسالة المستخدم ولا ما سبقها من الحوار (تقرير المستخدم أظهر
            // التقاط التفكير + الدور السابق + رسالته). بلا التقاط احتياطي بنص الصفحة الذي يخلط الأدوار.
            answer = "div.ds-markdown:not([class*='think'] *):not([class*='think'])",
            exclusiveAnswer = true,
            fallback = false,
            settleMs = 4000
        ),
        "chatgpt_web" to Spec(
            hosts = setOf("chatgpt.com", "chat.openai.com"),
            input = "#prompt-textarea, div#prompt-textarea, [data-placeholder*='Message']",
            answer = "[data-message-author-role='assistant'] .markdown"
        ),
        "mistral_web" to Spec(
            hosts = setOf("chat.mistral.ai", "mistral.ai"),
            input = "div.ProseMirror[contenteditable='true'], textarea, [contenteditable='true'][role='textbox']",
            // Real page report: assistant turns are [data-message-author-role=assistant]; the reply text is
            // .markdown-container-style inside it. The whole turn also holds reasoning/tool chrome, so
            // match only the text container and never fall back to page-text diffs.
            answer = "[data-message-author-role='assistant'] .markdown-container-style",
            exclusiveAnswer = true,
            fallback = false,
            settleMs = 3000
        ),
        "qwen_web" to Spec(
            hosts = setOf("chat.qwen.ai", "qwen.ai"),
            input = "textarea.message-input-textarea, textarea, [contenteditable='true']",
            send = "button.send-button",
            // Unverified (the report had no replies yet): common Qwen reply containers, plus the old guesses.
            answer = ".qwen-markdown, .response-message-content, .chat-response-message, .chat-assistant-message, [class*='assistant']",
            settleMs = 3000
        ),
        "perplexity_web" to Spec(
            hosts = setOf("www.perplexity.ai", "perplexity.ai"),
            // الحقل في Perplexity محرر contenteditable (#ask-input) لا textarea: نقدّمه ونُبقي textarea احتياطاً.
            // غير مُتحقق منه على صفحة حقيقية؛ استخدم «تقرير البنية» إن لزم.
            input = "#ask-input, div[contenteditable='true'][role='textbox'], textarea[placeholder]",
            send = "button[data-testid='submit-button'], button[aria-label='Submit'], button[aria-label*='Submit' i]",
            // LION-CHAT-KEEP-4: احتياط عام يبقى صالحاً إن غيّر الموقع بادئة معرّفات الرد (div[id^=…])،
            // على نمط بقية المواقع (ptero/lumo/qwen)؛ فرق الأساس ومرشّح دور المستخدم يمنعان التقاط الرسالة.
            answer = "div[id^='markdown-content-'], [data-testid='answer'], [data-testid='answer-text'], [class*='markdown']",
            stop = "button[aria-label='Stop'], button[aria-label*='Stop' i]",
            settleMs = 3000
        ),
        "grok_web" to Spec(
            hosts = setOf("grok.com", "grok.x.ai"),
            input = "textarea, [contenteditable='true'][role='textbox']",
            answer = ".response-content-markdown, [class*='response']"
        ),
        "poe_web" to Spec(
            hosts = setOf("poe.com"),
            input = "textarea[class*='GrowingTextArea'], [class*='ChatMessageInputContents'] textarea, textarea",
            answer = "[class*='Message_botMessageBubble'], [class*='botMessage']"
        ),
        "meta_web" to Spec(
            hosts = setOf("www.meta.ai", "meta.ai"),
            input = "[contenteditable='true'][role='textbox'], textarea",
            // LION-CHAT-KEEP-4: احتياط بالأنماط المتعارفة (data-testid/الأصناف) يبقى صالحاً إن تغيّر testid الخاص بالموقع.
            answer = "[data-testid='assistant-message'], [data-testid*='assistant'], [class*='assistant']"
        ),
        "zai_web" to Spec(
            hosts = setOf("chat.z.ai", "z.ai"),
            input = "textarea, [contenteditable='true']",
            // LION-CHAT-KEEP-4: محدد عام احتياطي على أنماط الأدوار المتعارفة، يبقى صالحاً إن غيّر الموقع صنفه الخاص.
            answer = ".chat-assistant-message, [data-testid*='assistant'], [class*='assistant-message'], [class*='markdown']"
        ),
        "deepai_web" to Spec(
            url = "https://deepai.org/chat",
            // بنية الصفحة الفعلية (من HTML deepai.org/chat): المحرر textarea#persistentChatbox،
            // وزر الإرسال button#chatSubmitButton بلا aria-label ولا data-testid ولا نوع submit،
            // وهو معطَّل حتى يُطلق المحرر حدث input، والصفحة تتجاهل Enter على الجوال
            // (if (isMobileDevice) return) — لذلك كانت الرسائل تُكتب في الحقل ولا تُرسل أبداً.
            // النطاقات هنا تُسمّى صراحةً: deepai.org صفحة مستقلة لا علاقة لها بـ chat.deepseek.com.
            hosts = setOf("deepai.org"),
            input = "#persistentChatbox, textarea.chatbox",
            send = "#chatSubmitButton",
            stop = "#chatStopButton",
            // الجواب في .outputBox (يدخلها زر النسخ داخل .optionsBox، فيستثنيه تنقية النص).
            answer = "#convo .outputBox, .outputBox",
            complete = ".copytextButton, .optionsBox button",
            error = "#errorpopup",
            settleMs = 3500
        ),
        "aifreeforever_web" to AIFF_BASE.copy(
            url = "https://aifreeforever.com/chat/claude-haiku-5-5",
            altUrls = listOf(
                "https://aifreeforever.com/chat/claude-sonnet-5-5",
                "https://aifreeforever.com/chat/gpt-5-mini",
                "https://aifreeforever.com"
            )
        ),
        "aistudio_web" to Spec(
            hosts = setOf("aistudio.google.com", "makersuite.google.com"),
            input = "ms-autosize-textarea textarea, textarea",
            answer = "ms-chat-turn[data-role='model'], ms-model-turn, .model-response"
        )
    ) + AIFREEFOREVER_MODELS.associate { (key, _, slug) ->
        "aifreeforever_$key" to AIFF_BASE.copy(url = "https://aifreeforever.com/chat/$slug")
    }

    /** مواصفات موقع مدمج يطابق نطاق الرابط؛ null إن لم يُعرف الموقع. */
    internal fun specForHost(url: String): Spec? {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: return null
        return SPECS.values.firstOrNull { host in it.hosts }
            ?.copy(url = null, altUrls = emptyList())
    }

    private fun union(vararg parts: String): String =
        parts.asSequence().flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(", ")

    private fun hostsOf(url: String, extra: Set<String>): Set<String> {
        val host = URI(url).host.lowercase()
        val bare = host.removePrefix("www.")
        return extra + host + bare + "www.$bare"
    }

    fun all(): List<WebSiteAdapter> {
        val infos = PROVIDERS.filter { it.group == ProviderGroup.WEB }
        val added = runCatching { UserWebSites.entries() }.getOrDefault(emptyList())
        return infos.flatMap { info -> runCatching { build(listOf(info), added) }.getOrDefault(emptyList()) }
    }

    /**
     * محددات كل مزود ويب. [added] بطاقات ما أضافه المستخدم بالرابط: نطاقها من رابطها، ومهلها من
     * بطاقتها، وما كُشف من صفحتها يُقدَّم على المحددات العامة (union) لا يلغيها — فتبقى العامة
     * احتياطاً إن تغيّرت الصفحة. منفصلة كهذه لتكون قابلة للاختبار بلا سياق أندرويد.
     */
    internal fun build(infos: List<ProviderInfo>, added: List<UserWebSites.Entry>): List<WebSiteAdapter> =
        infos.map { info ->
            val custom = added.firstOrNull { it.id == info.id }
            // صفحة أضافها المستخدم لموقع نعرفه (مثل صفحة نموذج آخر في AIFreeForever) ترث محددات الموقع المعروف.
            val spec = SPECS[info.id] ?: custom?.let { specForHost(it.url) } ?: Spec()
            val url = custom?.url ?: spec.url ?: requireNotNull(info.webviewUrl)
            val settle = if (MediaPages.isPage(info)) 8000
                else if (custom != null && custom.settleMs > 0) custom.settleMs else spec.settleMs
            WebSiteAdapter(
                info.id, url, hostsOf(url, spec.hosts + custom?.hosts?.toSet().orEmpty()),
                union(custom?.input.orEmpty(), spec.input, INPUT),
                union(custom?.send.orEmpty(), spec.send, SEND),
                if (spec.exclusiveAnswer) spec.answer
                else union(custom?.answer.orEmpty(), spec.answer, ANSWER),
                union(custom?.stop.orEmpty(), spec.stop, STOP),
                union(spec.complete, COMPLETE),
                spec.fallback, spec.joinAnswers, settle, spec.error, spec.altUrls,
                spec.tap, spec.noise, spec.busyText,
                media = if (MediaPages.isPage(info)) info.category else ""
            )
        }

    /** محددات صفحات الوسائط: منفصلة عن [all] (دردشات الويب) لأن ناتجها ملف لا نص. */
    fun mediaPages(): List<WebSiteAdapter> {
        val added = runCatching { UserWebSites.entries() }.getOrDefault(emptyList())
        return PROVIDERS.filter { MediaPages.isPage(it) }
            .flatMap { info -> runCatching { build(listOf(info), added) }.getOrDefault(emptyList()) }
    }

    fun get(id: String, prefs: SharedPreferences? = null): WebSiteAdapter? {
        val base = (all() + mediaPages()).firstOrNull { it.id == id } ?: return null
        fun setting(key: String, default: String): String = prefs?.getString("$DOM_PREFIX${id}_$key", "")
            ?.trim()?.takeIf { it.isNotEmpty() } ?: default
        return base.copy(input = setting("input", base.input), send = setting("send", base.send),
            answer = setting("answer", base.answer), stop = setting("stop", base.stop),
            complete = setting("complete", base.complete),
            // «محددات المطور»: web_dom_<id>_tap = 1 يفعّل التقاط الشبكة لأي موقع، 0 يعطّله.
            tap = when (setting("tap", "")) { "1", "true" -> true; "0", "false" -> false; else -> base.tap })
    }

    /** كل مزودات الويب المعرَّفة (المدمجة + ما أُضيف يدوياً بالرابط): للبحث بنطاق الصفحة. */
    fun byHost(url: String): WebSiteAdapter? = (all() + mediaPages()).firstOrNull { it.accepts(url) }
}
