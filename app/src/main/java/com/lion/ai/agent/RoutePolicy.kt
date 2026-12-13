package com.lion.ai.agent
import android.content.SharedPreferences
import com.lion.ai.providers.FailoverPolicy
import com.lion.ai.providers.LocalAIProxy
import com.lion.ai.providers.PROVIDERS
import com.lion.ai.providers.providerInfo
import com.lion.ai.ui.LionApp
import com.lion.ai.web.WebChatRuntime
import com.lion.ai.web.WebGateway
import com.lion.ai.web.supportsAppChat

/**
 * مصدر الحقيقة الوحيد لتوجيه الطلبات.
 *
 * تستخدمه شاشة المحادثة والخادم المحلي معاً، حتى لا يختلف قرار «اليدوي/التلقائي»
 * أو المزود الفعلي بين الواجهة والطلب المرسل. القاعدة:
 * - اليدوي: المزود المختار فقط، بلا تبديل.
 * - اليدوي + مساعدة: المزود المختار أولاً، ثم بدائل العقل المركزي عند فشله.
 * - التلقائي: العقل المركزي يختار الأنسب ثم يوسّع البدائل عند الفشل.
 */
object RoutePolicy {
    const val LOCAL_PROXY = "local_proxy"
    const val CUSTOM = "custom"

    /** مفتاح موحّد للتلقائي/اليدوي — مستخدم من غرفة العمليات والإعدادات والمسار. */
    const val PREF_AUTO = "auto_route"

    fun selectedProvider(prefs: SharedPreferences): String {
        val raw = (prefs.getString("provider", "gemini") ?: "gemini").trim().ifBlank { "gemini" }
        val info = PROVIDERS.firstOrNull { it.id == raw }
        return if (info != null && info.supportsAppChat) raw else "gemini"
    }

    /** اليدوي = غير تلقائي. الافتراضي تلقائي، مثل الواجهة والإعدادات. */
    fun isManual(prefs: SharedPreferences): Boolean = !prefs.getBoolean(PREF_AUTO, true)

    fun assistEnabled(prefs: SharedPreferences): Boolean =
        isManual(prefs) && FailoverPolicy.enabled(prefs)

    fun modelFor(prefs: SharedPreferences, provider: String): String =
        if (WebChatRuntime.isWeb(provider)) WebChatRuntime.model(prefs, provider)
        else (prefs.getString("model_$provider", "") ?: "").trim()

    // ===== قنوات التنفيذ (مباشر / خادم خارجي / خادم محلي) =====
    //
    // الفكرة: اختيار المزود شيء، والطريق إليه شيء آخر. يمكن تشغيل المزود
    // مباشرة، أو عبر الخادم المحلي، أو عبر الخادم الخارجي، أو عبر أي تركيبة
    // منها — يجرّبها التطبيق بالترتيب حتى يرد أحدها، فلا ينقطع الرد بتعطّل
    // طريق واحد.

    private const val KEY_CHANNEL = "channel_"

    /** هل قناة التنفيذ مفعّلة؟ (مباشر افتراضياً، والخارجي إن كان مضبوطاً، والمحلي بطلب المستخدم). */
    fun channelEnabled(prefs: SharedPreferences, via: String): Boolean {
        val key = KEY_CHANNEL + via
        return when (via) {
            Channel.DIRECT -> prefs.getBoolean(key, true)
            Channel.GATEWAY -> if (prefs.contains(key)) {
                prefs.getBoolean(key, false)
            } else {
                // لم يضبطها المستخدم بعد: تعمل تلقائياً إن كان الخادم مضبوطاً ومفعّلاً.
                val config = WebGateway.load(prefs)
                config.enabled && config.mode != WebGateway.MODE_OFF && config.configured && config.token.isNotBlank()
            }
            Channel.LOCAL -> prefs.getBoolean(key, false)
            else -> true
        }
    }

    fun setChannelEnabled(prefs: SharedPreferences, via: String, enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CHANNEL + via, enabled).apply()
    }

    /** القنوات المفعّلة فعلاً: السليمة أولاً، ثم التي تعطّلت مؤقتاً كشبكة أمان أخيرة. */
    fun channels(prefs: SharedPreferences, provider: String): List<String> {
        WebGateway.load(prefs)
        val enabled = Channel.ORDER.filter { channelEnabled(prefs, it) }
        val healthy = enabled.filter { SmartRouter.channelFailures(provider, it) < 2 }
        return healthy + enabled.filterNot { it in healthy }
    }

    /**
     * بدائل قناة الوصول لمزود واحد: نفس المزود عبر كل قناة مفعّلة.
     * الخادم المحلي لا يتكرر (له بطاقة واحدة) ويظهر مرة واحدة كشبكة أمان.
     */
    fun channelVariants(
        prefs: SharedPreferences,
        route: Route,
        allowLocal: Boolean = true
    ): List<Route> {
        if (WebChatRuntime.handles(route.provider)) return listOf(route.copy(via = Channel.WEB))
        if (route.provider == LOCAL_PROXY) return listOf(Route(LOCAL_PROXY, "", Channel.LOCAL))
        if (route.provider == CUSTOM) return listOf(route.copy(via = Channel.DIRECT))
        // اليدوي: القناة المباشرة لمزودك تبقى أولاً دائماً. كان ترتيب «الأسلم أولاً» يُقدّم الخادم
        // المحلي/الخارجي بعد فشلين متتاليين (وهو أمر شائع في مهام المطوّر الطويلة)، فيُجيب عبرهما
        // مزود غير الذي اخترته. القنوات الأخرى تبقى احتياطاً بعد فشل المباشر فقط.
        val vias = channels(prefs, route.provider).let { list ->
            if (isManual(prefs) && Channel.DIRECT in list) {
                listOf(Channel.DIRECT) + list.filter { it != Channel.DIRECT }
            } else list
        }
        return vias.mapNotNull { via ->
            when (via) {
                Channel.GATEWAY -> route.copy(via = Channel.GATEWAY)
                    .takeIf { WebGateway.shouldRoute(route.provider) }
                Channel.LOCAL -> Route(LOCAL_PROXY, "", Channel.LOCAL)
                    .takeIf { allowLocal && LocalAIProxy.isRunning() }
                else -> route.copy(via = Channel.DIRECT)
            }
        }
    }

    /** المسار اليدوي كما تراه شاشة المحادثة: قد يكون الخادم المحلي نفسه. */
    fun appManualRoute(prefs: SharedPreferences): Route {
        val provider = selectedProvider(prefs)
        return Route(provider, modelFor(prefs, provider))
    }

    fun shortName(provider: String): String =
        if (provider == "openai") "ChatGPT" else providerInfo(provider).shortName

    /** المزود الخلفي الذي ينفّذ الطلب فعلياً داخل الخادم المحلي. */
    fun serverBackendRoute(prefs: SharedPreferences): Route {
        val provider = LocalAIProxy.backendProvider(prefs)
        return Route(provider, modelFor(prefs, provider))
    }

    /**
     * خطة شاشة المحادثة.
     * - التلقائي: العقل المركزي يختار مباشرة من المزودات (لا يفرض الخادم المحلي).
     * - اليدوي: المزود المختار أولاً، ثم بدائل تلقائية فقط إذا فشل. لا يتدخل
     *   العقل المركزي في الاختيار طالما المزود المختار يرد.
     */
    fun appPlan(
        prefs: SharedPreferences,
        kind: TaskKind,
        mode: AnswerMode,
        chatId: String = ActiveChat.id,
        chatMode: ChatMode = ChatMode.GENERAL
    ): List<Route> {
        WebGateway.load(prefs)
        val chosen = appManualRoute(prefs)
        // An explicit website selection must never turn into an API answer, even in auto/assist mode.
        // العزل كامل: صفحة الويب المختارة (صفحة دخول الموقع) مزود مستقل بذاته — لا تُلحق خلفها
        // بدائل فشل من مزودات API. إن كانت الصفحة بطيئة أو تحتاج تسجيل دخول فالمهمة تبقى عليها
        // (يظهر سبب الفشل للمستخدم) ولا تُنفَّذ بصمت على مزود آخر. قنوات الفشل للمزودات API
        // تعمل عبر assistEnabled/rescueRoutes في LionApp ولا تمس هذا الفرع.
        if (isManual(prefs) && WebChatRuntime.handles(chosen.provider)) return listOf(chosen.copy(via = Channel.WEB))
        if (isManual(prefs)) {
            ProviderStick.clear(prefs, chatId)
            // Keep LastRoute so a later return to auto stays on the working provider.
            // Do not let central ranking replace the user's pick.
            // اليدوي: مزودك المختار فقط عبر القنوات التي فعّلتها (مباشر/خارجي — لا محلي).
            // لا يبدّل العقل المركزي مزودك أبداً في الوضع اليدوي، حتى مع «مساعدة العقل المركزي».
            // المساعدة في اليدوي = إعادة المحاولة عبر قنوات أخرى لنفس المزود فقط.
            // إن أغلق المستخدم كل القنوات نبقي المباشر مفعّلاً حتى لا تتعطل المحادثة.
            // allowLocal = false: في اليدوي لا نضيف LOCAL_PROXY لأنه يستخدم مزوداً خلفياً مختلفاً.
            val chain = channelVariants(prefs, chosen, allowLocal = false).ifEmpty { listOf(chosen.copy(via = Channel.DIRECT)) }
            return chain
                .distinctBy { it.provider + "|" + it.via }
                .take(8)
        }
        if (!AutoProviderPool.isValid(prefs)) return emptyList()
        // التلقائي: العقل المركزي يختار المزود الأنسب، ثم يوسّعه عبر كل قناة مفعّلة
        // قبل الانتقال إلى مزود آخر — فلا يُستبدل مزود قوي لمجرّد تعطّل طريق واحد إليه.
        val ranked = applySticky(
            prefs, kind, chatId,
            CentralBrain.rankRoutes(
                prefs, kind,
                SmartRouter.plan(prefs, kind, mode)
                    .filterNot { it.provider == LOCAL_PROXY },
                chatMode
            )
        )
        val central = mutableListOf<Route>()
        for (candidate in ranked.filter { AutoProviderPool.allows(prefs, it.provider) }.take(AutoProviderPool.MAX)) {
            central += channelVariants(prefs, candidate, allowLocal = false)
        }
        // No implicit local proxy: its backend may be outside the explicit allow-list.
        return central.distinctBy { it.provider + "|" + it.via }
    }

    /**
     * ثبات المزود: في التلقائي، المزود الذي أجاب آخر مرة في هذه المحادثة يبقى هو المزود طالما يرد،
     * فلا يبدّله العقل المركزي من تلقاء نفسه. يتغير فقط عند فشله أو عند تغيير المستخدم الاختيار يدوياً
     * (يتغير توقيع الإعدادات فيبطل الثبات). أسئلة المجاملة السريعة والصور تُستثنى.
     */
    fun applySticky(prefs: SharedPreferences, kind: TaskKind, chatId: String, routes: List<Route>): List<Route> {
        if (chatId.isBlank() || isManual(prefs)) return routes
        if (kind == TaskKind.VISION || kind == TaskKind.IMAGE_EDIT) return routes
        val stick = ProviderStick.get(prefs, chatId)
            ?: LastRoute.get(prefs, chatId)?.provider
            ?: return routes
        if (stick == LOCAL_PROXY || !AutoProviderPool.allows(prefs, stick)) return routes
        if (!isManual(prefs) && WebChatRuntime.isWeb(stick) &&
            (!prefs.getBoolean(WebChatRuntime.CENTRAL, true) ||
                !prefs.getBoolean("web_session_verified_$stick", false))) return routes
        WebGateway.load(prefs)
        // Skip only when the provider is disabled or has no key — not because another chat saw a blip.
        if (!SmartRouter.available(prefs, stick)) return routes
        val existing = routes.firstOrNull { it.provider == stick }
        val savedModel = prefs.getString("route_stick_model_$chatId", "").orEmpty()
        val route = (existing ?: Route(
            stick,
            SmartRouter.candidates(kind).firstOrNull { it.provider == stick }?.model
                ?.takeIf { it.isNotBlank() } ?: modelFor(prefs, stick)
        )).let { candidate ->
            val configured = modelFor(prefs, stick)
            candidate.copy(model = configured.ifBlank { savedModel.ifBlank { candidate.model } })
        }
        return listOf(route) + routes.filter { it.provider != stick }
    }

    /**
     * خطة الخادم المحلي. التلقائي يستخدم العقل المركزي، واليدوي يبقى يدوياً،
     * ومساعدة العقل المركزي تضيف البدائل فقط عند فشل المزود المختار.
     */
    fun serverPlan(
        prefs: SharedPreferences,
        kind: TaskKind,
        mode: AnswerMode,
        chatMode: ChatMode,
        chatId: String = ActiveChat.id,
        image: Boolean = false
    ): List<Route> {
        WebGateway.load(prefs)
        val manual = isManual(prefs)
        val assist = assistEnabled(prefs)
        val chosen = serverBackendRoute(prefs)
        if (manual && WebChatRuntime.handles(chosen.provider)) return listOf(chosen.copy(via = Channel.WEB))
        if (!manual && !AutoProviderPool.isValid(prefs)) return emptyList()
        if (manual) ProviderStick.clear(prefs, chatId)
        val central = applySticky(
            prefs, kind, chatId,
            SmartRouter.plan(prefs, kind, mode).filterNot { it.provider == LOCAL_PROXY }
        )
        val expand = CentralBrain.policy(kind, chatMode, central = true).expandFallbacks
        // اليدوي: المزود المختار أولاً ثم بدائل عند فشله فقط إن فعّل المستخدم المساعدة.
        // التلقائي: العقل المركزي ثم البدائل.
        val rescue = if ((manual && assist) || (!manual && expand)) {
            CentralBrain.rescueRoutes(prefs, kind, if (manual) listOf(chosen) else central, image = image)
                .filterNot { it.provider == LOCAL_PROXY }
        } else {
            emptyList()
        }
        // داخل الخادم المحلي: القنوات المفعّلة تُطبَّق على المزود المختار أيضاً،
        // باستثناء القناة المحلية نفسها حتى لا يعود الطلب إلى الخادم في حلقة.
        val manualChain = if (manual) {
            channelVariants(prefs, chosen, allowLocal = false)
                .ifEmpty { listOf(chosen.copy(via = Channel.DIRECT)) }
        } else {
            emptyList()
        }
        val routes = if (manual) {
            // لا تعِد إضافة chosen المباشر هنا: ربما أوقف المستخدم القناة المباشرة عمداً.
            manualChain + rescue
        } else {
            (central + rescue).filter { AutoProviderPool.allows(prefs, it.provider) }
                .distinctBy { it.provider }.take(AutoProviderPool.MAX)
        }
        return routes
            .distinctBy { it.provider + "|" + it.via }
            .filterNot { it.provider == LOCAL_PROXY }
    }

    /** دمج محاولات التنفيذ دون إسقاط القنوات المختلفة للمزود نفسه. */
    fun mergeAttempts(plan: List<Route>, rescue: List<Route>, stickProvider: String? = null): List<Route> {
        val merged = (plan + rescue).distinctBy { it.provider + "|" + it.via }
        if (stickProvider.isNullOrBlank()) return merged
        return merged.filter { it.provider == stickProvider } + merged.filter { it.provider != stickProvider }
    }

    /**
     * دمج المسارات مع الحفاظ على الترتيب ومنع التكرار.
     * منفصل عن SharedPreferences ليكون قابلاً للاختبار مباشرة.
     */
    fun combine(
        manual: Boolean,
        assist: Boolean,
        chosen: Route,
        central: List<Route>,
        rescue: List<Route>,
        limit: Int = 6
    ): List<Route> {
        val routes = when {
            !manual -> central + rescue
            !assist -> listOf(chosen)
            else -> listOf(chosen) + central + rescue
        }
        return routes.distinctBy { it.provider }.take(limit.coerceAtLeast(1))
    }
}

/** معرّف المحادثة النشطة (تضبطه شاشة المحادثة قبل الإرسال ويقرؤه الخادم المحلي داخل التطبيق). */
object ActiveChat {
    @Volatile
    var id: String = ""
}

/** يحفظ لكل محادثة المزود الذي نجح آخر مرة في التلقائي، مع توقيع الإعدادات لإبطاله عند أي تغيير يدوي. */
object ProviderStick {
    private fun key(chatId: String) = "route_stick_$chatId"

    private fun signature(prefs: SharedPreferences): String =
        if (RoutePolicy.isManual(prefs)) "m|" + RoutePolicy.selectedProvider(prefs) else "a"

    fun get(prefs: SharedPreferences, chatId: String): String? {
        if (chatId.isBlank()) return null
        val raw = prefs.getString(key(chatId), null) ?: return null
        val provider = raw.substringBefore('|')
        val sig = raw.substringAfter('|', "")
        return if (provider.isNotBlank() && sig == signature(prefs)) provider else null
    }

    fun set(prefs: SharedPreferences, chatId: String, provider: String, model: String = "") {
        if (chatId.isBlank() || provider.isBlank()) return
        if (provider == RoutePolicy.LOCAL_PROXY || provider == RoutePolicy.CUSTOM) return
        if (RoutePolicy.isManual(prefs)) return
        if (model.isNotBlank()) prefs.edit().putString("route_stick_model_$chatId", model).apply()
        val value = provider + "|" + signature(prefs)
        if (prefs.getString(key(chatId), null) != value) prefs.edit().putString(key(chatId), value).apply()
    }

    fun clear(prefs: SharedPreferences, chatId: String) {
        if (chatId.isNotBlank() && prefs.contains(key(chatId))) prefs.edit().remove(key(chatId)).apply()
    }
}

/** آخر مزود أجاب فعلياً في المحادثة، لعرض المزود العامل أسفل صندوق الكتابة. */
object LastRoute {
    private fun key(chatId: String) = "route_last_$chatId"

    fun get(prefs: SharedPreferences, chatId: String): Route? {
        if (chatId.isBlank()) return null
        val raw = prefs.getString(key(chatId), null) ?: return null
        val provider = raw.substringBefore('|').trim()
        if (provider.isBlank()) return null
        // الصيغة: provider|model|via (القيم القديمة بلا via تُقرأ كقناة تلقائية).
        val rest = raw.substringAfter('|', "")
        val model = rest.substringBefore('|').trim()
        val via = rest.substringAfter('|', "").trim()
        return Route(provider, model, via)
    }

    fun set(prefs: SharedPreferences, chatId: String, route: Route) {
        if (chatId.isBlank() || route.provider.isBlank()) return
        val value = route.provider + "|" + route.model + "|" + route.via
        if (prefs.getString(key(chatId), null) != value) prefs.edit().putString(key(chatId), value).apply()
    }

    fun clear(prefs: SharedPreferences, chatId: String) {
        if (chatId.isNotBlank() && prefs.contains(key(chatId))) prefs.edit().remove(key(chatId)).apply()
    }
}
