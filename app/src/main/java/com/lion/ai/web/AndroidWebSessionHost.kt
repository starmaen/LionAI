package com.lion.ai.web
import com.lion.ai.data.MediaDownloader
import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.webkit.ValueCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.os.Handler
import android.os.Message
import android.view.KeyEvent
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import org.json.JSONTokener
import org.json.JSONObject
import com.lion.ai.agent.ActiveChat
import com.lion.ai.data.UserWebSites
import com.lion.ai.providers.providerEnabled
import com.lion.ai.providers.providerInfo

/** Activity-owned browser sessions. No JavascriptInterface and no remote cookie/token forwarding. */
internal class AndroidWebSessionHost(
    private val activity: ComponentActivity,
    private val container: FrameLayout,
    private val prefs: SharedPreferences,
    private val display: (Boolean, String) -> Unit
) : WebSessionTransport.Host {
    private val main = Handler(Looper.getMainLooper())
    private val pool = linkedMapOf<String, WebView>()
    private val chatIds = mutableMapOf<String, String>()
    private val loads = mutableMapOf<WebView, WebPageLoad>()
    /** LION-WEBFIX-1: آخر رد 403/429/503 لصفحة رئيسية؛ لا يُعدّ فشلاً نهائياً قبل أن تُكمل الصفحة تحققها. */
    private val softHttp = mutableMapOf<WebView, Pair<Int, Long>>()
    private var displayedProvider: String? = null
    private val script = activity.assets.open("web-session.js").bufferedReader().use { it.readText() }
    private var pending: Pending? = null
    private var destroyed = false
    private var chooserCallback: ValueCallback<Array<Uri>>? = null
    private val chooserKey = "lion_web_files_" + System.identityHashCode(this)
    /** LION-LEARN-PERSIST: مفتاح تخزين النطاقات المتعلَّمة، بنفس prefs التي تحفظ روابط المحادثات web_chat_url_*. */
    private val learnedHostsKey = "web_learned_hosts"
    private val chooserLauncher: ActivityResultLauncher<Intent>? = runCatching {
        activity.activityResultRegistry.register(chooserKey, ActivityResultContracts.StartActivityForResult()) { res ->
            val cb = chooserCallback
            chooserCallback = null
            cb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res.resultCode, res.data))
        }
    }.getOrNull()

    /** بناء السكربت في مكان واحد. النص (prompt) يُستبدل آخراً كي لا تُحقن علامات استبدال من داخله. */
    private fun render(adapter: WebSiteAdapter, token: String, action: String, prompt: String = "", files: String = "[]"): String =
        script.replace("__LION_CONFIG__", adapter.json().toString())
            .replace("__LION_TOKEN__", JSONObject.quote(token))
            .replace("__LION_ACTION__", JSONObject.quote(action))
            .replace("__LION_INTERACTIVE__", if (interactive) "true" else "false")
            .replace("__LION_FILES__", files)
            .replace("__LION_PROMPT__", JSONObject.quote(prompt))

    /**
     * صفحة أضافها المستخدم بالرابط قد تحوّل إلى نطاق شقيق (www ← chat، أو app.<النطاق>): كان ذلك يُعدّ «صفحة
     * أخرى» فيُرفض الطلب ولا يرتبط الموقع بالجسر. نتعلّم النطاق الشقيق (نفس النطاق الجذر وبـ https فقط)
     * فوراً في الذاكرة ونحفظه في بطاقة الصفحة. المواقع المدمجة لها نطاقات معرَّفة صراحةً ولا تُمَسّ.
     */
    private fun learnRedirect(adapter: WebSiteAdapter, url: String) {
        if (!adapter.id.startsWith(UserWebSites.PREFIX) || !url.startsWith("https://") || adapter.accepts(url)) return
        val host = UserWebSites.hostOf(url)
        fun root(h: String) = h.removePrefix("www.").split('.').takeLast(2).joinToString(".")
        if (host.isBlank() || root(host) != root(UserWebSites.hostOf(adapter.url))) return
        WebSiteAdapter.learn(adapter.id, host)
        runCatching { UserWebSites.storeDetection(prefs, adapter.id, UserWebSites.Detected(), finalHost = host) }
    }

    private fun keepAlive(on: Boolean) { if (on) WebSessionService.start(activity) else WebSessionService.stop(activity) }
    private fun chatUrlKey(provider: String, chat: String) = "web_chat_url_${provider}_$chat"
    private fun saveChatUrl(p: Pending) {
        val url = p.view.url.orEmpty().substringBefore('#')
        if (p.chatId.isBlank() || url == p.adapter.url || url.length > 400 || !p.adapter.accepts(url)) return
        prefs.edit().putString(chatUrlKey(p.adapter.id, p.chatId), url).apply()
    }
    private fun level(provider: String, level: WebSessionStatus.Level, text: String) =
        WebSessionStatus.set(provider, level, text)

    private var interactive = false
    /** يمنع عكس ما أرسله التطبيق نفسه إلى الشات مرة أخرى (حلقة لا نهائية). */
    /** أول قراءة بعد فتح الجلسة تُبصم تاريخ الصفحة بدل بثّه كأنه جديد. */

    private var inputLease: WebView? = null
    private var previousFocus: View? = null

    /** انعكاس محادثة الصفحة إلى الشات: فلتر بصمات لكل (موقع|محادثة) + دورة عكس دورية للجلسة المفتوحة. */
    private val mirrors = mutableMapOf<String, WebMirrorFilter>()
    private val captureTick = object : Runnable {
        override fun run() {
            if (destroyed || !interactive) return
            if (pending == null) mirrorProbe()
            main.postDelayed(this, 600L)
        }
    }

    private fun mirrorFor(provider: String, chatId: String): WebMirrorFilter =
        mirrors.getOrPut("$provider|$chatId") { WebMirrorFilter() }

    private fun setCaptureLoop(on: Boolean) {
        if (on) main.postDelayed(captureTick, 3_000L) else main.removeCallbacks(captureTick)
    }

    /** هل كانت لوحة المفاتيح ظاهرة (بطلب المستخدم) قبل أن تأخذ الجلسة التركيز؟ */
    private var imeShownBeforeLease = false
    private var leaseReleasedAt = 0L

    private fun imeVisible(): Boolean = runCatching {
        ViewCompat.getRootWindowInsets(activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    }.getOrDefault(false)

    /**
     * حارس لوحة المفاتيح: صفحات الويب تعيد التركيز لحقلها أثناء الإرسال/الاستلام فتظهر اللوحة وتغطي الشاشة
     * دون لمس المستخدم. نُخفيها فقط عندما يكون WebView الخلفية هدفًا فعليًا للكتابة (أي أن
     * onCreateInputConnection يسمح له بالإدخال)، أو أثناء طلب نشط يستخدم عقدة التركيز، أو خلال ثوانٍ
     * من انتهاء الطلب إن لم تكن ظاهرة قبله. مجرد تركيز العرض على WebView لا يكفي لإخفاء اللوحة:
     * بعد أي تبادل تبقى الصفحة أحيانًا مركّزة دون أن تكون هدف لوحة مفاتيح، فكان إخفاء اللوحة عندها
     * يحبس الكتابة في صندوق المحادثة عند الانتقال إلى محادثة أخرى (تظهر الكيبورد ثم تخفيها فورًا)
     * ولا يزول إلا بإغلاق التطبيق. حقل الكتابة في التطبيق لا يتأثر.
     */
    private val imeGuard = ViewTreeObserver.OnGlobalLayoutListener {
        if (destroyed || interactive || !imeVisible()) return@OnGlobalLayoutListener
        // هدف لوحة المفاتيح الفعلي هو WebView يسمح له الإدخال حاليًا (عقدة تركيز نشطة أو جلسة يدوية
        // مع لمسة مستخدم حديثة)، لا مجرد تركيز العرض.
        val webOwnsIme = (activity.currentFocus as? SessionWebView)?.let {
            it.manualInput && SystemClock.uptimeMillis() - it.userTouchAt < 20_000L
        } == true
        val justReleased = !imeShownBeforeLease && SystemClock.uptimeMillis() - leaseReleasedAt < 3_000L
        if (webOwnsIme || (pending != null && inputLease != null) || justReleased) hideKeyboardIfBackground()
    }

    init {
        WebSessionStatus.hostAlive = true
        runCatching { activity.window.decorView.viewTreeObserver.addOnGlobalLayoutListener(imeGuard) }
        wireLearnedHostsPersistence()
    }

    /**
     * LION-LEARN-PERSIST: ربط تخزين النطاقات المتعلَّمة (تحويلات صفحات المستخدم www ← chat وأمثالها)
     * بنفس SharedPreferences المستخدمة لروابط المحادثات، كي لا تُنسى بعد إعادة تشغيل التطبيق
     * (كان سبباً في «اختفاء» المحادثات بعد إعادة التشغيل). التخزين JSON واحد، والقراءة كسولية
     * عند أول وصول داخل [WebSiteAdapter.learnedFor]. بلا ربط يبقى التعلم في الذاكرة فقط (اختبارات JVM).
     */
    private fun wireLearnedHostsPersistence() {
        runCatching {
            WebSiteAdapter.wirePersistence(
                store = { learned ->
                    val o = JSONObject()
                    learned.forEach { (id, hosts) -> o.put(id, org.json.JSONArray(hosts.toList())) }
                    prefs.edit().putString(learnedHostsKey, o.toString()).apply()
                },
                loader = {
                    val raw = runCatching { prefs.getString(learnedHostsKey, null) }.getOrNull().orEmpty()
                    if (raw.isBlank()) emptyMap()
                    else runCatching {
                        val o = JSONObject(raw)
                        val out = linkedMapOf<String, Set<String>>()
                        o.keys().forEach { id ->
                            val a = o.optJSONArray(id) ?: return@forEach
                            val hosts = (0 until a.length())
                                .mapNotNull { i -> a.optString(i).trim().takeIf { it.isNotEmpty() } }
                                .toSet()
                            if (hosts.isNotEmpty()) out[id] = hosts
                        }
                        out.toMap()
                    }.getOrDefault(emptyMap())
                }
            )
        }
    }

    /** Allow programmatic editor focus without creating an IME connection behind chat. */
    private class SessionWebView(activity: ComponentActivity) : WebView(activity) {
        var manualInput = false
        /** آخر لمسة مستخدم حقيقية (لمسات التطبيق الاصطناعية بلا مصدر شاشة لمس). */
        @Volatile var userTouchAt = 0L
        // بعد أول لمسة في الجلسة اليدوية تبقى الكتابة متاحة؛ المهلة القديمة (20ث) كانت تقطع
        // الإدخال إذا أعادت الصفحة بناء صندوق الكتابة أثناء الطباعة.
        private fun imeAllowed() = manualInput && userTouchAt > 0L
        override fun onCheckIsTextEditor(): Boolean = imeAllowed() && super.onCheckIsTextEditor()
        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? =
            if (imeAllowed()) super.onCreateInputConnection(outAttrs) else null
    }

    fun setInteractive(value: Boolean) {
        val was = interactive
        interactive = value
        if (was != value) setCaptureLoop(value)
        container.descendantFocusability = if (value || inputLease != null)
            ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
        pool.values.forEach { view ->
            (view as? SessionWebView)?.manualInput = value
            if (!value) (view as? SessionWebView)?.userTouchAt = 0L
            val focusAllowed = value || view === inputLease
            view.isFocusable = focusAllowed
            view.isFocusableInTouchMode = focusAllowed
            view.isClickable = focusAllowed
            view.settings.javaScriptCanOpenWindowsAutomatically = value
            if (!focusAllowed && view.hasFocus()) view.clearFocus()
        }
    }

    private fun acquireEditorFocus(view: WebView) {
        if (interactive || inputLease === view) return
        previousFocus = activity.currentFocus
        imeShownBeforeLease = imeVisible()
        inputLease = view
        setInteractive(false)
        view.requestFocus()
    }

    private fun releaseEditorFocus() {
        val leased = inputLease ?: return
        val restore = previousFocus
        val wasFocused = leased.hasFocus()
        inputLease = null
        previousFocus = null
        leaseReleasedAt = SystemClock.uptimeMillis()
        setInteractive(interactive)
        if (!interactive && wasFocused && restore?.isAttachedToWindow == true) {
            restore.requestFocus()
            // استعادة التركيز لصندوق الكتابة تفتح لوحة المفاتيح من تلقاء نفسها؛ نخفيها صراحةً
            // لأن التركيز كان مأخوذاً لجلسة الويب لا بطلب من المستخدم.
            hideKeyboardIfBackground()
        }
    }
    /** إخفاء صريح: بعض المواقع تعيد التركيز لحقلها بعد الإرسال فتظهر لوحة المفاتيح فوق الرد. */
    private fun hideKeyboardIfBackground() {
        if (interactive) return
        runCatching {
            val imm = activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            imm.hideSoftInputFromWindow(container.windowToken ?: activity.window.decorView.windowToken, 0)
        }
    }

    /** حالات ما بعد تسليم الرسالة تدل أن الصفحة حيّة وتعمل على الرد (حتى لو بلا نص مرئي بعد). */
    private val liveAfterSubmit = setOf("awaiting_ack", "clicked", "sent", "waiting", "streaming")
    /** أقصى عدد تمديدات 90ث فوق المهلة الأساسية؛ السقف المطلق hardLimit يبقى الحماية النهائية.
     *  LION-HEARTBEAT-1: كانت 4 تمديدات فقط فكانت مهمة برمجة طويلة في الصفحة (نموذج يكتب كوداً
     *  كبيراً بصمت) تُقطع بـ«لم يتم تأكيد اكتمال الجواب» رغم أن الصفحة تعمل فعلاً وترد على الاستطلاع. */
    private val maxPollExtends = 40

    private data class Pending(
        var request: WebSessionTransport.Request,
        val adapter: WebSiteAdapter,
        var view: WebView,
        val done: (WebSessionTransport.Reply) -> Unit,
        var deadline: Long,
        val chatId: String = ActiveChat.id,
        var stage: String = "probe",
        var submitted: Boolean = false,
        var lastStatus: String = "loading",
        /** Track observed streaming text for an explicit incomplete-response error at timeout. */
        var lastText: String = "",
        /** Compact page diagnostics from the injected script, appended to timeout errors. */
        var lastDiag: String = "",
        var tapped: Boolean = false,
        var enterTried: Boolean = false,
        var lastTextAt: Long = 0L,
        var hiddenTicks: Int = 0,
        /** تأكيد الاكتمال: لحظة أول «complete» بنص ثابت (يمنع إقفال الرد وسط توقف مؤقت للموقع). */
        var completeSeenAt: Long = 0L,
        var completeText: String = "",
        var outboundSent: Boolean = false,
        /** الصفحة استُعيدت إلى رابط محادثة محفوظ: نتحقق أنها ما زالت تحمل المحادثة قبل الاعتماد عليها. */
        var restored: Boolean = false,
        var restoreChecked: Boolean = false,
        val basePrompt: String = request.prompt,
        var attachedAt: Long = 0L,
        var busyTicks: Int = 0,
        var jsMisses: Int = 0,
        /** عدد التمديدات الممنوحة بعد انتهاء المهلة الأساسية ما دامت الصفحة حيّة وترد على الاستطلاع. */
        var pollExtends: Int = 0,
        /** محاولة استشفاء تلقائية واحدة فقط قبل الإرسال (لا تتكرر أبداً بعد الإرسال). */
        var recovered: Boolean = false,
        var tickRunnable: Runnable? = null,
        /** لخّ بداية الطلب لنبض الانتظار: «الصفحة تعمل منذ Xث» بدل صمت يبدو تعليقاً. */
        val startedAt: Long = System.currentTimeMillis(),
        /** منذ متى يولّد الموقع ردًا سابقًا (site_busy): صبر زمني طويل بدل عدّاد نبضات قصير. */
        var siteBusySince: Long = 0L,
        /** السقف المطلق للطلب مهما تجددت المهلة. */
        val hardLimit: Long = System.currentTimeMillis() + WebSessionTransport.ABSOLUTE_CAP_MS
    )

    private fun scheduleTick(p: Pending, delayMs: Long) {
        p.tickRunnable?.let { main.removeCallbacks(it) }
        val r = Runnable { tick(p) }
        p.tickRunnable = r
        if (delayMs <= 0L) main.post(r) else main.postDelayed(r, delayMs)
    }

    /** الصفحة ما زالت حيّة (تكتب/تولّد): نجدّد مهلة الطلب بدل أن نقطع رداً قيد الكتابة. */
    private fun bump(p: Pending) {
        val next = minOf(System.currentTimeMillis() + 150_000L, p.hardLimit)
        if (next > p.deadline) {
            p.deadline = next
            WebSessionTransport.extend(p.request.token, next)
        }
    }
    override fun isUiThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    /** Dispatch a real touch so the page receives a trusted click (JS .click() is often ignored). */
    private fun tapCss(view: WebView, cssX: Double, cssY: Double) {
        if (cssX <= 0.0 || cssY <= 0.0 || view.width <= 0 || view.height <= 0) return
        val scale = view.scale.toDouble().takeIf { it > 0.0 } ?: 1.0
        val x = (cssX * scale).toFloat().coerceIn(1f, (view.width - 1).toFloat())
        val y = (cssY * scale).toFloat().coerceIn(1f, (view.height - 1).toFloat())
        view.requestFocus()
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 40L, MotionEvent.ACTION_UP, x, y, 0)
        view.dispatchTouchEvent(down)
        view.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    private var loginPopup: WebView? = null
    private var loginPopupDialog: android.app.Dialog? = null

    private fun closeLoginPopup() {
        val dialog = loginPopupDialog
        val child = loginPopup
        loginPopupDialog = null
        loginPopup = null
        runCatching { dialog?.dismiss() }
        if (child != null) runCatching {
            (child.parent as? ViewGroup)?.removeView(child)
            child.stopLoading()
            child.destroy()
        }
    }

    /** نافذة تسجيل دخول منبثقة (Google/Microsoft) تشارك كوكيز الجلسة؛ تُغلق بـ window.close() أو زر الرجوع. */
    @SuppressLint("SetJavaScriptEnabled")
    private fun openLoginPopup(resultMsg: Message): Boolean {
        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
        closeLoginPopup()
        val child = WebView(activity)
        CookieManager.getInstance().setAcceptThirdPartyCookies(child, true)
        child.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = true
            allowFileAccess = false
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = mobileUserAgent(WebSettings.getDefaultUserAgent(activity))
        }
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(child.settings, emptySet())
            }
        } catch (_: Throwable) { }
        child.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (isAppStoreUrl(url)) return true
                if (isWebUrl(url) || isInternalScheme(url)) return false
                intentFallbackUrl(url)?.let { v.loadUrl(it) }
                return true
            }
            override fun onPageFinished(v: WebView, url: String) { CookieManager.getInstance().flush() }
        }
        child.webChromeClient = object : WebChromeClient() {
            override fun onCloseWindow(window: WebView) { closeLoginPopup() }
        }
        val dialog = android.app.Dialog(activity, android.R.style.Theme_Black_NoTitleBar)
        dialog.setContentView(child, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                if (child.canGoBack()) child.goBack() else closeLoginPopup()
                true
            } else false
        }
        loginPopup = child
        loginPopupDialog = dialog
        runCatching { dialog.show() }.onFailure { closeLoginPopup(); return false }
        transport.webView = child
        resultMsg.sendToTarget()
        return true
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun viewFor(adapter: WebSiteAdapter): WebView {
        displayedProvider = adapter.id
        pool.remove(adapter.id)?.let { pool[adapter.id] = it; show(it); return it }
        while (pool.size >= 3) {
            val entry = pool.entries.first()
            // الطلب النشط لا يُخلّى ولا يُدمَّر أبداً؛ الإخلاء أثناء مهمة أدوات يقطع السلسلة.
            if (pending?.view === entry.value) break
            pool.remove(entry.key)
            (entry.value.parent as? FrameLayout)?.removeView(entry.value)
            entry.value.destroy()
            loads.remove(entry.value)
            chatIds.remove(entry.key)
            mirrors.keys.removeAll { it.startsWith(entry.key + "|") }
            WebToolBridge.resetPage(entry.key)
        }
        val view = SessionWebView(activity).apply { manualInput = interactive }
        view.isFocusable = interactive
        view.isFocusableInTouchMode = interactive
        view.isClickable = interactive
        view.setOnTouchListener { v, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN && interactive &&
                ev.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) {
                (v as? SessionWebView)?.userTouchAt = SystemClock.uptimeMillis()
            }
            !(interactive || v === inputLease)
        }
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            loadsImagesAutomatically = true
            cacheMode = WebSettings.LOAD_DEFAULT
            textZoom = 100
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
            // نوافذ منبثقة بطلب المستخدم فقط (تسجيل الدخول بـ Google/Microsoft)؛ onCreateWindow يرفضها أثناء قيادة التطبيق للصفحة.
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            // بعض الصفحات ترفض الحاويات المحمولة (تحوّلها إلى متجر التطبيقات): وكيل سطح المكتب
            // قرار لكل موقع يقرّره المستخدم من «صفحاتي الخاصة (ويب)»، لا قائمة معرّفات مضمّنة.
            val desktopUa = runCatching { WebChatRuntime.desktopUa(prefs, adapter.id) }.getOrDefault(false)
            userAgentString = if (desktopUa) desktopUserAgent(WebSettings.getDefaultUserAgent(activity))
                else mobileUserAgent(WebSettings.getDefaultUserAgent(activity))
            if (desktopUa) applyDesktopClientHints(this, desktopMajor(WebSettings.getDefaultUserAgent(activity)))
        }
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(view.settings, emptySet())
            }
        } catch (_: Throwable) { }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        val load = WebPageLoad()
        loads[view] = load
        view.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(w: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean =
                interactive && openLoginPopup(resultMsg)

            override fun onCloseWindow(window: WebView) {
                if (window === loginPopup) closeLoginPopup()
            }

            override fun onShowFileChooser(
                w: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams
            ): Boolean {
                val launcher = chooserLauncher
                // أثناء قيادة التطبيق للصفحة لا نفتح منتقياً فجأة؛ في الجلسة اليدوية يعمل رفع الملفات والصور.
                if (launcher == null || !interactive) { cb.onReceiveValue(null); return true }
                chooserCallback?.onReceiveValue(null)
                chooserCallback = cb
                val intent = runCatching { params.createIntent() }.getOrNull()
                    ?: Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                return runCatching { launcher.launch(intent); true }.getOrElse {
                    chooserCallback = null
                    cb.onReceiveValue(null)
                    true
                }
            }
        }
        // التنزيل من صفحة المزود في الجلسة اليدوية فقط (لا تنزيلات صامتة أثناء قيادة التطبيق للصفحة).
        view.setDownloadListener { url, agent, disposition, mime, _ ->
            if (interactive) MediaDownloader.fromWeb(activity, url, agent, disposition, mime)
        }
        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView, url: String, favicon: Bitmap?) {
                learnRedirect(adapter, url)
                load.start(url)
                softHttp.remove(v)
                level(adapter.id, WebSessionStatus.Level.AMBER, "جارٍ تحميل الصفحة")
                reportLoad(adapter, "جارٍ تحميل ${load.origin}")
            }
            override fun onPageCommitVisible(v: WebView, url: String) {
                learnRedirect(adapter, url)
                load.commit(url, adapter.accepts(url))
                reportCommitted(adapter, load)
            }
            override fun onPageFinished(v: WebView, url: String) {
                learnRedirect(adapter, url)
                load.commit(url, adapter.accepts(url))
                CookieManager.getInstance().flush()
                reportCommitted(adapter, load)
            }
            override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                // رابط تطبيق مخصص (ms-copilot:// وغيره) ليس فشل صفحة: شُطب في shouldOverrideUrlLoading.
                if (error.errorCode == WebViewClient.ERROR_UNSUPPORTED_SCHEME) return
                // net::ERR_ABORTED: تنقل أُلغي بتنقل أحدث؛ ليس فشلاً حقيقياً ولا يجوز إفشال الطلب به.
                if (error.description?.contains("ERR_ABORTED") == true) return
                if (request.isForMainFrame) {
                    pageFailed(
                        adapter, v,
                        "${describeWebError(error.errorCode)} (رمز ${error.errorCode})",
                        WebPreSubmitRecovery.Trigger.PAGE_ERROR
                    )
                }
            }
            override fun onReceivedHttpError(v: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) {
                    val code = response.statusCode
                    if (code == 403 || code == 429 || code == 503) {
                        softHttp[v] = code to System.currentTimeMillis()
                        reportLoad(adapter, "HTTP $code من الموقع؛ أنتظر اكتمال تحقق الصفحة قبل الحكم")
                        return
                    }
                    val hint = if (code == 401 || code == 403)
                        " قد يحجب الموقع (Google/Microsoft) الصفحة حسب البلد أو الشبكة أو لأنها داخل تطبيق. جرّب «المتصفح» على الشبكة نفسها؛ إن فشلت هناك فالحجب من الخادم ولا يُحل من التطبيق."
                    else " افتح الجلسة للتحقق أو أعد تحميلها."
                    pageFailed(
                        adapter, v,
                        "رفض تحميل الصفحة: HTTP $code.$hint",
                        WebPreSubmitRecovery.Trigger.HTTP_ERROR,
                        httpStatus = code
                    )
                }
            }
            override fun onReceivedSslError(v: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel() // Never bypass certificate validation.
                pageFailed(
                    adapter, v,
                    "فشل التحقق من شهادة HTTPS؛ لم يُرسل نص المحادثة.",
                    WebPreSubmitRecovery.Trigger.SSL_ERROR
                )
            }
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                // Login redirects remain interactive; execution checks the exact top-level origin again.
                val target = request.url.toString()
                if (isAppStoreUrl(target)) {
                    level(adapter.id, WebSessionStatus.Level.AMBER, "تجاهلتُ تحويلاً إلى متجر التطبيقات")
                    return true
                }
                if (request.url.scheme == "https") return false
                // مواقع مثل Copilot تحاول فتح تطبيقها (intent:// أو ms-copilot://): نتبع الرابط الاحتياطي
                // إن وُجد ونتجاهل البقية بصمت بدل شاشة «رابط غير مدعوم».
                val fb = intentFallbackUrl(target)
                if (fb != null) v.loadUrl(fb)
                else level(adapter.id, WebSessionStatus.Level.AMBER, "تجاهلتُ رابط تطبيق (${request.url.scheme}://)")
                return true
            }
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                level(adapter.id, WebSessionStatus.Level.RED, "توقفت عملية المتصفح")
                val active = pending?.takeIf { it.view === v }
                pool.remove(adapter.id)
                loads.remove(v)
                (v.parent as? FrameLayout)?.removeView(v)
                v.destroy()
                if (active != null) {
                    val decision = WebPreSubmitRecovery.decide(
                        trigger = WebPreSubmitRecovery.Trigger.RENDER_GONE,
                        submitted = active.submitted,
                        alreadyRecovered = active.recovered,
                        restoredChatUrl = active.restored
                    )
                    if (!recoverPreSubmit(active, decision, recreateView = true)) {
                        fail(active, "توقفت عملية المتصفح. افتح الجلسة مجدداً.")
                    }
                }
                return true
            }
        }
        pool[adapter.id] = view
        show(view)
        load.start(adapter.url)
        view.loadUrl(adapter.url)
        // chatIds لا يُضبط هنا عمداً: أول طلب لأي محادثة يمرّ بمنطق launch (استعادة رابط محادثتها المحفوظ أو البدء من الصفر).
        return view
    }
    private fun show(view: WebView) {
        if (view.parent === container) return
        container.removeAllViews()
        (view.parent as? FrameLayout)?.removeView(view)
        container.addView(view, FrameLayout.LayoutParams(-1, -1))
        view.onResume()
        view.resumeTimers()
    }
    private fun reportLoad(adapter: WebSiteAdapter, text: String) {
        prefs.edit().putString("web_session_load_${adapter.id}", text)
            .putString("web_session_status_${adapter.id}", text).apply()
        if (displayedProvider == adapter.id) display(false, text)
    }
    private fun reportCommitted(adapter: WebSiteAdapter, load: WebPageLoad) {
        val message = when (load.phase) {
            WebPageLoad.Phase.READY -> "حُمّلت صفحة ${providerInfo(adapter.id).shortName}؛ لم يُختبر الإرسال بعد"
            WebPageLoad.Phase.REDIRECT -> "تحويل إلى ${load.origin}؛ أكمل الدخول من الجلسة ثم أعد المحاولة"
            WebPageLoad.Phase.FAILED -> load.error
            else -> return
        }
        when (load.phase) {
            WebPageLoad.Phase.READY -> level(adapter.id, WebSessionStatus.Level.GREEN, "الصفحة جاهزة")
            WebPageLoad.Phase.REDIRECT -> level(adapter.id, WebSessionStatus.Level.AMBER, "تحتاج تسجيل دخول")
            else -> level(adapter.id, WebSessionStatus.Level.RED, load.error)
        }
        reportLoad(adapter, message)
    }
    private fun pageFailed(
        adapter: WebSiteAdapter,
        view: WebView,
        message: String,
        trigger: WebPreSubmitRecovery.Trigger = WebPreSubmitRecovery.Trigger.PAGE_ERROR,
        httpStatus: Int = 0
    ) {
        loads[view]?.fail(message)
        level(adapter.id, WebSessionStatus.Level.RED, message)
        reportLoad(adapter, "⚠️ $message")
        prefs.edit().putBoolean("web_session_verified_${adapter.id}", false).apply()
        val pendingHere = pending?.takeIf { it.view === view }
        if (pendingHere == null || !pendingHere.submitted) {
            // فشل تحميل المدخل الأساسي لا يعني تعطل الخدمة: جرّب المداخل البديلة لنفس الموقع (باستثناء فشل الشهادة أو الحجب الصريح).
            if (trigger != WebPreSubmitRecovery.Trigger.SSL_ERROR &&
                httpStatus != 401 && httpStatus != 403 &&
                tryAlternate(adapter, view)
            ) return
            if (pendingHere != null) {
                val decision = WebPreSubmitRecovery.decide(
                    trigger = trigger,
                    submitted = pendingHere.submitted,
                    alreadyRecovered = pendingHere.recovered,
                    restoredChatUrl = pendingHere.restored,
                    httpStatus = httpStatus
                )
                if (recoverPreSubmit(pendingHere, decision, recreateView = false)) return
            }
        }
        pendingHere?.let { fail(it, message) }
    }

    /**
     * استشفاء تلقائي آمن لمرة واحدة فقط قبل إرسال الرسالة:
     * لا يُستدعى أبداً بعد الإرسال (submitted == true)، ولا عند أخطاء SSL أو 401/403،
     * ويعود للمدخل الأساسي مع السياق الكامل عند فشل رابط محادثة مستعاد.
     */
    private fun recoverPreSubmit(
        p: Pending,
        decision: WebPreSubmitRecovery.Decision,
        recreateView: Boolean
    ): Boolean {
        if (!decision.recover || p.submitted || p.recovered || destroyed || pending !== p) return false
        p.recovered = true
        p.stage = "probe"
        p.lastStatus = "loading"
        p.hiddenTicks = 0
        p.busyTicks = 0
        p.restoreChecked = false
        if (decision.clearSavedChatUrl && p.chatId.isNotBlank()) {
            prefs.edit().remove(chatUrlKey(p.adapter.id, p.chatId)).apply()
        }
        WebToolBridge.resetPage(p.adapter.id)
        val rehydratedBase = WebToolBridge.rehydrate(p.basePrompt)
        if (decision.fallbackToBaseUrl && p.restored) {
            p.restored = false
            val recap = p.request.recapFull
            val recapCapped = if (recap.length + rehydratedBase.length > 30_000)
                recap.take(30_000) + "\n…[اقتُطع جزء من ملخص السياق]…\n" else recap
            val fullPrompt = if (recapCapped.isBlank()) rehydratedBase else recapCapped + "\n\n" + rehydratedBase
            p.request = p.request.copy(prompt = fullPrompt)
            mirrorFor(p.adapter.id, p.chatId).markOwn(fullPrompt)
        } else {
            val rehydratedCurrent = WebToolBridge.rehydrate(p.request.prompt)
            p.request = p.request.copy(prompt = rehydratedCurrent)
            mirrorFor(p.adapter.id, p.chatId).markOwn(rehydratedCurrent)
        }
        if (recreateView) {
            p.view = viewFor(p.adapter)
            chatIds[p.adapter.id] = p.chatId
        } else {
            val target = if (decision.fallbackToBaseUrl) p.adapter.url
            else p.view.url?.takeIf { p.adapter.accepts(it) } ?: p.adapter.url
            loads[p.view]?.start(target)
            p.view.loadUrl(target)
        }
        p.deadline = minOf(maxOf(p.deadline, System.currentTimeMillis() + 60_000L), p.hardLimit)
        WebSessionTransport.extend(p.request.token, p.deadline)
        level(p.adapter.id, WebSessionStatus.Level.AMBER, "إعادة تهيئة تلقائية للجلسة")
        // LION-CHAT-KEEP-3: عند الحذف النهائي لرابط المحادثة نستبدل سبب الحالة التقني برسالة عربية واضحة
        // للمستخدم، عبر قناة الإشعار الموجودة نفسها (status ← web_session_event + WebSessionMirror)
        // ولوحة الجلسة عبر display، بلا أي نظام UI جديد.
        val notice = decision.userNotice.ifBlank { decision.reason }
        status(p, notice)
        if (decision.userNotice.isNotBlank()) display(false, decision.userNotice)
        scheduleTick(p, 700L)
        return true
    }

    /** فشل مدخل الموقع → الانتقال للمدخل البديل التالي مرة واحدة لكل مدخل؛ كوكيز الجلسة تبقى. */
    private fun tryAlternate(adapter: WebSiteAdapter, view: WebView): Boolean {
        if (view.parent == null) return false
        val entries = adapter.entries()
        if (entries.size < 2) return false
        val currentUrl = view.url.orEmpty()
        val index = entries.indexOfFirst { currentUrl.startsWith(it) }.let { if (it < 0) 0 else it }
        val next = entries[(index + 1) % entries.size]
        if (next.isBlank() || currentUrl.startsWith(next)) return false
        val key = "web_session_alt_${adapter.id}"
        val tried = prefs.getStringSet(key, emptySet()).orEmpty()
        if (next in tried || tried.size >= entries.size - 1) return false
        prefs.edit().putStringSet(key, tried + next).apply()
        loads[view]?.start(next)
        view.loadUrl(next)
        reportLoad(adapter, "⚠️ تعذّر ${WebPageLoad.originOf(currentUrl)}؛ أجرّب مدخلاً بديلاً لنفس الخدمة…")
        return true
    }
    /** Reload only the page; never replay a message and never erase login cookies. */
    fun reloadCurrent() {
        if (pending != null) {
            display(false, "ألغِ الطلب أو انتظر انتهاءه قبل إعادة تحميل الجلسة")
            return
        }
        val id = displayedProvider ?: return
        val adapter = WebSiteAdapters.get(id, prefs) ?: return
        val existing = pool[id]
        if (existing == null) { viewFor(adapter); return }
        val url = existing.url?.takeIf { it.startsWith("https://") } ?: adapter.url
        // إعادة التحميل تمسح بروتوكول الأدوات الذي حفظته الصفحة: ننسي حالة الجسر هنا وإلا وصلت
        // رسالة الاستكمال («نتائج الأدوات…») بلا ترويسة البروتوكول فيتوقف الموقع عن إصدار كتل
        // [[TOOL]] بعد التحديث إطلاقاً (سبب فعلي لفقدان اتصال الأدوات). والعودة للمدخل الأساسي
        // تعني صفحة بلا محادثتنا: تُعامل كصفحة جديدة تماماً (سياق كامل عند أول طلب قادم).
        if (url != adapter.url) WebToolBridge.resetMode(id)
        else {
            WebToolBridge.resetPage(id)
            chatIds.remove(id)
        }
        loads[existing]?.start(url)
        existing.loadUrl(url)
    }
    override fun open(provider: String) {
        main.post {
            if (destroyed) return@post
            val busy = pending
            if (busy != null && busy.adapter.id != provider) {
                display(false, "الجلسة مشغولة برد جارٍ من ${providerInfo(busy.adapter.id).shortName}؛ انتظر انتهاءه أو أوقفه ثم بدّل الموقع")
                return@post
            }
            val adapter = WebSiteAdapters.get(provider, prefs) ?: return@post
            viewFor(adapter)
            display(true, "${providerInfo(provider).shortName} • سجّل الدخول هنا عند الحاجة")
            // فور فتح الجلسة: انعكس ما هو موجود في الصفحة من محادثة سابقة إلى الشات.
            if (adapter.media.isEmpty()) scheduleCapture(adapter, chatIds[adapter.id]?.takeIf { it.isNotBlank() } ?: ActiveChat.id, 4_000L)
        }
    }
    /** يفتح الصفحة الحالية في المتصفح العادي (تسجيل الدخول والتحقق يعملان فيه أفضل من WebView). */
    fun openCurrentInBrowser() {
        val id = displayedProvider ?: return
        val url = pool[id]?.url?.takeIf { it.startsWith("https://") }
            ?: WebSiteAdapters.get(id, prefs)?.url ?: return
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)) }
    }

    fun canGoBack(): Boolean = displayedProvider?.let { pool[it]?.canGoBack() } == true
    fun goBack() { displayedProvider?.let { pool[it]?.takeIf { v -> v.canGoBack() }?.goBack() } }

    override fun inspect(provider: String) {
        main.post {
            if (destroyed || pending != null) return@post
            val adapter = WebSiteAdapters.get(provider, prefs) ?: return@post
            // امسح أي تقرير قديم حتى لا يُنسخ بالخطأ قبل اكتمال التقرير الجديد.
            prefs.edit().remove("web_session_dom_$provider").apply()
            val view = viewFor(adapter)
            display(false, "${providerInfo(provider).shortName} • جارٍ تحميل الصفحة قبل التشخيص")
            runInspection(provider, adapter, view, System.currentTimeMillis() + 30_000L)
        }
    }

    /** Diagnose only after the page has really loaded; a fresh WebView is still about:blank. */
    private fun runInspection(provider: String, adapter: WebSiteAdapter, view: WebView, deadline: Long, settledAt: Long = 0L) {
        if (destroyed || pending != null) return
        val phase = loads[view]?.phase
        val settled = phase == WebPageLoad.Phase.READY || phase == WebPageLoad.Phase.REDIRECT ||
            phase == WebPageLoad.Phase.FAILED
        if (!settled && System.currentTimeMillis() < deadline) {
            main.postDelayed({ runInspection(provider, adapter, view, deadline) }, 700)
            return
        }
        // تطبيقات الصفحة الواحدة (Gemini) ترسم حقل الكتابة بعد اكتمال التحميل؛ ننتظر حتى 8 ثوانٍ كي لا يخرج التقرير فارغاً.
        val first = if (settledAt == 0L) System.currentTimeMillis() else settledAt
        if (phase == WebPageLoad.Phase.READY && System.currentTimeMillis() - first < 8_000L) {
            main.postDelayed({ runInspection(provider, adapter, view, deadline, first) }, 700)
            return
        }
        run {
            val js = render(adapter, "diagnostic", "diagnose")
            view.evaluateJavascript(js) { raw ->
                val text = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
                val diagnostic = runCatching { JSONObject(text ?: "{}") }.getOrElse { JSONObject() }
                diagnostic.put("reportVersion", 2).put("generatedAt", System.currentTimeMillis())
                diagnostic.put("navigation", JSONObject().put("requestedOrigin", WebPageLoad.originOf(view.url.orEmpty()))
                    .put("phase", loads[view]?.phase?.name ?: "UNKNOWN")
                    .put("loadError", loads[view]?.error.orEmpty()))
                diagnostic.put("android", JSONObject().put("width", view.width).put("height", view.height)
                    .put("shown", view.isShown).put("windowFocus", view.hasWindowFocus())
                    .put("focusable", view.isFocusable).put("manual", interactive))
                prefs.edit().putString("web_session_dom_$provider", diagnostic.toString()).apply()
                display(false, "${providerInfo(provider).shortName} • تقرير البنية جاهز للنسخ من إعدادات Lion Chat")
            }
        }
    }
    /** طلبات وصلت أثناء انشغال الجلسة: تنتظر دورها بدل الرفض الفوري (سبب «تعمل أحياناً ولا تعمل أحياناً»). */
    private val queued = ArrayDeque<Pair<WebSessionTransport.Request, (WebSessionTransport.Reply) -> Unit>>()

    override fun start(request: WebSessionTransport.Request, done: (WebSessionTransport.Reply) -> Unit) {
        main.post { launch(request, done) }
    }

    private fun launch(request: WebSessionTransport.Request, done: (WebSessionTransport.Reply) -> Unit) {
        run {
            if (destroyed) {
                done(WebSessionTransport.Reply("⚠️ جلسة الويب غير متاحة.", false))
                return@run
            }
            val busy = pending
            if (busy != null) {
                // طلب عالق تجاوز مهلته بأكثر من 10 ثوانٍ: ننهيه ليبدأ هذا الطلب.
                if (System.currentTimeMillis() > busy.deadline + 10_000L) fail(busy, "انتهت مهلة الطلب السابق العالق.")
                else {
                    queued.addLast(request to done)
                    return@run
                }
            }
            val adapter = WebSiteAdapters.get(request.provider, prefs)
            if (adapter == null) {
                done(WebSessionTransport.Reply("⚠️ لا يوجد موصّل لهذا الموقع.", false))
                return@run
            }
            // LION-MANUAL-LINK: صفحة أضافها المستخدم: نضمن عملها مباشرة مع الجسر والأدوات —
            // تفعيل كامل (جسر + مزود) إن غاب، وإعادة كشف محدداتها من رابطها النهائي بحد ساعة
            // إن فشل الكشف الأول (جلب قرائي خلفي لا يفتح الصفحة ولا يكتب فيها).
            if (adapter.id.startsWith(UserWebSites.PREFIX)) {
                UserWebSites.autoLink(prefs, adapter.id)
                UserWebSites.refreshDetectionIfNeeded(prefs, adapter.id, adapter.url)
            }
            val viewExisted = pool.containsKey(adapter.id)
            val view = viewFor(adapter)
            var reloaded = false
            // معرّف المحادثة من الطلب نفسه: ActiveChat متغير عام يتبدل مع علامة التبويب فكان يعيد تحميل الصفحة ويضيّع السياق.
            val chat = request.chatId.ifBlank { ActiveChat.id }
            var restored = false
            if (request.fresh || chatIds[adapter.id] != chat || loads[view]?.phase == WebPageLoad.Phase.FAILED) {
                // نعود إلى رابط محادثة هذا التبويب المحفوظ (إن وُجد) بدل بدء محادثة جديدة فارغة في الموقع.
                val saved = if (request.fresh) "" else prefs.getString(chatUrlKey(adapter.id, chat), "").orEmpty()
                val target = saved.takeIf { it.isNotBlank() && adapter.accepts(it) } ?: adapter.url
                restored = target != adapter.url
                // الـ WebView المنشأ للتو يحمّل المدخل نفسه: loadUrl ثانية فوراً تُلغي التنقل الأول (ERR_ABORTED)
                // فكان أول إرسال يفشل بـ«تعذّر تحميل الصفحة» قبل أن يصل السؤال إليها.
                if (viewExisted || target != adapter.url) {
                    loads[view]?.start(target)
                    view.loadUrl(target)
                }
                chatIds[adapter.id] = chat
                reloaded = true
                if (restored) WebToolBridge.resetMode(adapter.id) else WebToolBridge.resetPage(adapter.id)
            }
            // صفحة جديدة لا تعرف شيئاً: نُلحق سياق المحادثة. صفحة قائمة/مستعادة: ما فاتها فقط (يُتحقق منها لاحقاً).
            val recap = if (reloaded && !restored) request.recapFull else request.recapDelta
            // بعد إعادة التحميل فقد الموقع بروتوكول الأدوات: نعيد الترويسة مع رسائل الاستكمال
            // وإلا توقفت الأدوات عند أول خطوة بعد التحديث. ونُقيّد حجم الرسالة المجمّعة كي لا
            // يرفضها حقل الموقع أو يُفعّل حدود المعدل بعد رسالتين.
            val shapedPrompt = if (reloaded) WebToolBridge.rehydrate(request.prompt) else request.prompt
            val recapCapped = if (recap.length + shapedPrompt.length > 30_000)
                recap.take(30_000) + "\n…[اقتُطع جزء من ملخص السياق]…\n" else recap
            val effective = if (recapCapped.isBlank()) request.copy(prompt = shapedPrompt)
                else request.copy(prompt = recapCapped + "\n\n" + shapedPrompt)
            val p = Pending(effective, adapter, view, done, System.currentTimeMillis() + request.timeoutMs,
                chatId = chat, restored = restored, basePrompt = shapedPrompt)
            pending = p
            keepAlive(true)
            level(adapter.id, WebSessionStatus.Level.GREEN, "يعمل الآن")
            // ربط كامل مع الشات: النص الحرفي الذي ستكتبه الصفحة يُبث فوراً، وبصمته محفوظة
            // كي لا ينعكس دور المستخدم في الصفحة كأنه رسالة جديدة.
            mirrorFor(request.provider, p.chatId).markOwn(effective.prompt)
            WebSessionMirror.outbound(p.chatId, request.provider, effective.prompt)
            status(p, "جارٍ تجهيز جلسة الموقع؛ لا حاجة لمفتاح API")
            WebSessionMirror.stage(p.chatId, request.provider, "📡 اتصال بصفحة ${providerInfo(request.provider).shortName}")
            display(false, "${providerInfo(request.provider).shortName} • اتصال بصفحة الويب")
            scheduleTick(p, 0L)
        }
    }
        private var lastStreamNoteAt = 0L
    /** ملاحظة قصيرة أثناء البث: النص الكامل يذهب عبر WebSessionMirror لا عبر القرص المشفّر. */
    private fun streamNote(p: Pending, chars: Int) {
        val now = SystemClock.uptimeMillis()
        if (now - lastStreamNoteAt < 1500L) return
        lastStreamNoteAt = now
        status(p, "يصل الرد مباشرة من الصفحة ($chars حرفاً)")
    }

    /**
     * LION-HEARTBEAT-1: نبض انتظار دوري أثناء توليد الصفحة للرد.
     * الصمت في الواجهة كان يُقرأ «الصفحة لا تجيب» رغم أنها تعمل (تفكير عميق/كتابة كود طويلة)،
     * فيبدو إغلاق الرد أو التوقف بلا مبرر. هنا نعرض أن الصفحة حيّة مع الزمن المنقضي
     * وآخر لحظة نما فيها النص، كل 6 ثوانٍ أثناء الانتظار.
     */
    private var lastWaitNoteAt = 0L
    private fun waitNote(p: Pending) {
        val now = SystemClock.uptimeMillis()
        if (now - lastWaitNoteAt < 6_000L) return
        lastWaitNoteAt = now
        val total = (System.currentTimeMillis() - p.startedAt) / 1000
        val sinceText = if (p.lastTextAt > 0L) (System.currentTimeMillis() - p.lastTextAt) / 1000 else -1
        val text = if (p.lastText.isNotBlank() && sinceText >= 0)
            "الصفحة تعمل على الرد (${total}ث)؛ آخر تقدّم في النص قبل ${sinceText}ث — لا نقطع الرد قيد الكتابة"
        else
            "الصفحة تعمل على الرد (${total}ث)؛ تفكير أو بحث قبل ظهور النص — لا نقطع الرد"
        status(p, text)
    }
    private fun status(p: Pending, text: String) {
        prefs.edit().putString("web_session_status_${p.adapter.id}", text)
            .putLong("web_session_checked_${p.adapter.id}", System.currentTimeMillis())
            .putString("web_session_event_chat", p.chatId)
            .putString("web_session_event", "${providerInfo(p.adapter.id).shortName} • $text").apply()
        WebSessionMirror.stage(p.chatId, p.adapter.id, "${providerInfo(p.adapter.id).shortName} • $text")
    }
    private fun fail(p: Pending, message: String) {
        finish(p, WebSessionTransport.Reply("⚠️ $message" +
            (if (p.submitted) " قد أُرسلت الرسالة؛ لن تُعاد تلقائياً." else "") + (if (message.startsWith("أُلغي")) "" else diagTail(p)), false, p.submitted))
    }
    /** سطر تشخيص قصير يكشف أين توقفت الرسالة: مرحلة/حالة/تحميل/نطاق الصفحة/HTTP. */
    private fun diagTail(p: Pending): String = runCatching {
        val origin = WebPageLoad.originOf(p.view.url.orEmpty())
        val phase = loads[p.view]?.phase?.name ?: "?"
        val http = softHttp[p.view]?.first?.let { " http=$it" }.orEmpty()
        "\n[تشخيص: مرحلة=${p.stage} حالة=${p.lastStatus} تحميل=$phase صفحة=$origin$http]"
    }.getOrDefault("")

    private fun finish(p: Pending, reply: WebSessionTransport.Reply) {
        if (pending !== p) return
        p.tickRunnable?.let { main.removeCallbacks(it) }
        p.tickRunnable = null
        pending = null
        releaseEditorFocus()
        hideKeyboardIfBackground()
        status(p, if (reply.success) "✅ استُقبل رد جديد من صفحة الموقع" else reply.text)
        if (reply.success) {
            prefs.edit().putBoolean("web_session_verified_${p.adapter.id}", true).apply()
            saveChatUrl(p)
            level(p.adapter.id, WebSessionStatus.Level.GREEN, "وصل الرد من الصفحة")
            display(false, "${providerInfo(p.adapter.id).shortName} • وصل الرد من الصفحة")
            // بصمة الرد كي لا ينعكس من الصفحة مكرراً، ثم استخراج أي أدوار جديدة ظهرت بعد الاكتمال.
            mirrorFor(p.adapter.id, p.chatId).markOwn(reply.text)
            if (p.lastText.isNotBlank()) mirrorFor(p.adapter.id, p.chatId).markOwn(p.lastText)
            if (p.adapter.media.isEmpty()) scheduleCapture(p.adapter, p.chatId, 1_200L)
        } else {
            prefs.edit().putBoolean("web_session_verified_${p.adapter.id}", false).apply()
            level(p.adapter.id, WebSessionStatus.Level.RED, reply.text.take(120))
            display(false, reply.text)
            // مهلة/فشل بعد إرسال الرسالة: الصفحة غالباً ما زالت تولّد الرد. نلتقطه لاحقاً إلى المحادثة بدل أن يضيع في الصفحة.
            if (p.adapter.media.isEmpty()) scheduleCapture(p.adapter, p.chatId, 25_000L)
            if (p.adapter.media.isEmpty()) scheduleCapture(p.adapter, p.chatId, 75_000L)
            if (p.adapter.media.isEmpty()) scheduleCapture(p.adapter, p.chatId, 160_000L)
        }
        CookieManager.getInstance().flush()
        p.done(reply)
        main.post {
            if (!destroyed && pending == null) {
                val next = queued.removeFirstOrNull()
                if (next != null) launch(next.first, next.second) else keepAlive(false)
            }
        }
    }
    private fun tick(p: Pending) {
        if (pending !== p || destroyed) return
        if (!WebChatRuntime.enabled(prefs, p.adapter.id) || !providerEnabled(prefs, p.adapter.id)) {
            fail(p, "تم تعطيل المزود.")
            return
        }
        if (System.currentTimeMillis() >= p.deadline) {
            // الرسالة سُلّمت والصفحة ما زالت ترد على الاستطلاع (يعني أن محرك الصفحة حيّ): نمهدد
            // الانتظار بدل قطع نموذج تفكير عميق يعمل بصمت بلا نص مرئي وبلا مؤشر توليد قابل للكشف
            // (لذلك لم يكن bump() يُستدعى أصلًا). كل تمديد 90ث وبحد 10 مرات، والسقف المطلق يبقى مطبقاً.
            // وإن أعلن الجسر «send_unconfirmed» بعد 45ث من النقرة فشل الطلب فوراً في الاستطلاع التالي.
            if (p.submitted && p.lastStatus in liveAfterSubmit && p.pollExtends < (if (p.adapter.media.isEmpty()) maxPollExtends else 6)) {
                p.pollExtends++
                p.stage = "poll"
                p.deadline = minOf(System.currentTimeMillis() + 90_000L, p.hardLimit)
                WebSessionTransport.extend(p.request.token, p.deadline)
                status(p, "الصفحة ما زالت تعمل على الرد؛ أمهلته 90ث إضافية (${p.pollExtends}/$maxPollExtends)")
                scheduleTick(p, 700L)
                return
            }
            // Send already happened and a new answer was captured — return it rather
            // than dropping a reply that is sitting on the page. لا يُنفّذ إلا بعد استنفاد
            // التمديدات أعلاه، كي لا يُعاد نص جزئي كرد ناجح بينما الصفحة تكتب فعلاً.
            if (p.submitted && p.lastText.isNotBlank() &&
                p.lastStatus in setOf("streaming", "waiting", "sent", "complete")
            ) {
                val cut = if (p.lastStatus != "complete")
                    "\n\n⚠️ انتهت مهلة الانتظار والموقع ما زال يكتب؛ قد يكون الرد ناقصاً. افتح الجلسة لرؤية بقيته." else ""
                finish(p, WebSessionTransport.Reply(p.lastText.trim() + cut, true, true))
                return
            }
            val message = when (p.lastStatus) {
                "needs_input", "origin", "loading" ->
                    if (p.adapter.id == "gemini_web")
                        "Gemini لم يفتح الدردشة في هذه الجلسة (وضع الضيف قد يعتمد على البلد أو على تسجيل الدخول، وجوجل تقيّد الدخول داخل WebView). استخدم مزود «Google Gemini (API)» المجاني من AI Studio بدلاً منه."
                    else when (p.lastDiag) {
                        "challenge" -> "الصفحة تعرض تحقق حماية (Cloudflare). افتح «الجلسة» وأكمل التحقق مرة واحدة ثم أعد المحاولة؛ لم تُرسل الرسالة."
                        "email-code" -> "الموقع يطلب رمز تحقق بالبريد (يظهر بعد عدة رسائل مجانية). افتح «الجلسة» وأدخله ثم أعد المحاولة؛ لم تُرسل الرسالة."
                        "login" -> "الصفحة تطلب تسجيل الدخول. افتح «الجلسة» وسجّل الدخول ثم أعد المحاولة؛ لم تُرسل الرسالة."
                        else -> "لم يظهر حقل الدردشة. أكمل التحقق يدوياً من «الجلسة»، أو حدّث محدد حقل الإدخال من «محددات المطور»."
                    }
                "needs_send" -> "لم يُعثر على زر إرسال جاهز. حدّث محدد زر الإرسال."
                "awaiting_ack", "clicked" -> "نُقر الإرسال لكن الموقع لم يؤكد استقبال الرسالة. لم أعِد الإرسال." +
                    (if (p.lastDiag.isNotBlank()) " [" + p.lastDiag + "]" else "")
                "streaming", "waiting" -> "لم يتم تأكيد اكتمال جواب جديد. افتح الجلسة وتأكد أن الموقع أجاب ولا يطلب تحققاً." +
                    (if (p.lastDiag.isNotBlank()) " [" + p.lastDiag + "]" else "")
                else -> "انتهت مهلة الموقع (${p.lastStatus})."
            }
            fail(p, message)
            return
        }
        val load = loads[p.view]
        when (load?.phase) {
            WebPageLoad.Phase.FAILED -> { fail(p, load.error); return }
            WebPageLoad.Phase.REDIRECT -> {
                fail(p, "الصفحة الحالية ${load.origin} ليست صفحة الدردشة؛ أكمل تسجيل الدخول يدويًا من الجلسة.")
                return
            }
            WebPageLoad.Phase.READY -> Unit
            else -> {
                p.lastStatus = "loading"
                if (load?.loadExpired(System.currentTimeMillis()) == true) {
                    val decision = WebPreSubmitRecovery.decide(
                        trigger = WebPreSubmitRecovery.Trigger.LOAD_TIMEOUT,
                        submitted = p.submitted,
                        alreadyRecovered = p.recovered,
                        restoredChatUrl = p.restored
                    )
                    if (!recoverPreSubmit(p, decision, recreateView = false)) {
                        fail(p, "لم يكتمل تحميل صفحة الموقع خلال 30 ثانية. افتح الجلسة واضغط تحديث؛ لم يُرسل النص.")
                    }
                } else scheduleTick(p, 700L)
                return
            }
        }
        if (!p.adapter.accepts(p.view.url.orEmpty())) {
            fail(p, "تغير عنوان الصفحة إلى ${WebPageLoad.originOf(p.view.url.orEmpty())}. لم أكتب الرسالة خارج الموقع المحدد.")
            return
        }
        val filesJson = if (p.stage == "attach") org.json.JSONArray().also { arr ->
            p.request.files.forEach { f ->
                arr.put(JSONObject().put("name", f.name).put("type", f.mime).put("b64", f.base64))
            }
        }.toString() else "[]"
        val js = render(p.adapter, p.request.token, p.stage, p.request.prompt, filesJson)
        if (p.stage == "attach" || p.stage == "prepare" || p.stage == "submit" || p.stage == "locate" || p.stage == "enter") {
            acquireEditorFocus(p.view)
        }
        val jsReplied = booleanArrayOf(false)
        // LION-WEBFIX-3: الصمت ليس دليل تعليق. الكتابة/الرفع/الإرسال لا تُعاد ولا تُقطع (تكرارها خطر)،
        // وبعد الإرسال لا فشل بسبب الصمت أبداً؛ نمدّ المهلة ونواصل الانتظار.
        val heavy = p.stage == "attach" || p.stage == "attach_wait" || p.stage == "prepare" || p.stage == "submit"
        val guard = object : Runnable {
            override fun run() {
                if (jsReplied[0] || pending !== p || destroyed) return
                p.jsMisses++
                bump(p)
                val limit = if (p.submitted) Int.MAX_VALUE else if (heavy) 36 else 12
                if (p.jsMisses >= limit) {
                    fail(p, "عارض الويب صامت تماماً منذ ${p.jsMisses * 10} ثانية قبل الإرسال: الصفحة معلّقة أو مخفية. أعد فتح التطبيق أو افتح الجلسة من الإعدادات ثم أعد المحاولة.")
                    return
                }
                status(p, "الصفحة مشغولة بمعالجة كبيرة؛ أواصل الانتظار (${p.jsMisses * 10}ث)")
                if (heavy) {
                    main.postDelayed(this, 10_000L)
                } else {
                    runCatching { p.view.onResume(); p.view.resumeTimers() }
                    scheduleTick(p, 500L)
                }
            }
        }
        main.postDelayed(guard, 10_000L)
        p.view.evaluateJavascript(js) { raw ->
            jsReplied[0] = true
            p.jsMisses = 0
            if (pending !== p || destroyed) return@evaluateJavascript
            val decoded = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
            val result = runCatching { JSONObject(decoded ?: "{}") }.getOrNull()
            if (result?.optString("token") != p.request.token) {
                p.lastStatus = "loading"
            } else {
                val state = result.optString("status")
                p.lastStatus = state
                // الصفحة تولّد (زر إيقاف ظاهر) حتى لو لم يظهر نص بعد (تفكير/بحث): لا نقطع الانتظار.
                if (p.submitted && result.optBoolean("generating", false)) bump(p)
                result.optString("diag").takeIf { it.isNotBlank() }?.let { p.lastDiag = it }
                if (state == "ready") softHttp.remove(p.view)
                if (!p.submitted && (state == "needs_input" || state == "loading")) {
                    val soft = softHttp[p.view]
                    if (soft != null && System.currentTimeMillis() - soft.second > 25_000L) {
                        fail(p, "الموقع رد HTTP ${soft.first} (صفحة تحقق أو حجب) ولم يظهر حقل الدردشة خلال 25 ثانية. افتح الجلسة وأكمل التحقق يدوياً، أو جرّب «المتصفح» على الشبكة نفسها؛ لم تُرسل الرسالة.")
                        return@evaluateJavascript
                    }
                }
                when (state) {
                    "origin" -> {
                        val actual = result.optString("actualOrigin", "unknown")
                        prefs.edit().putString("web_session_actual_origin_${p.adapter.id}", actual).apply()
                        fail(p, "الوثيقة الحالية $actual لا تطابق موقع الدردشة. افتح الجلسة وأعد تحميلها؛ لم تُرسل الرسالة.")
                        return@evaluateJavascript
                    }
                    "ready" -> {
                        if (p.restored && !p.restoreChecked) {
                            p.restoreChecked = true
                            // الصفحة المستعادة بلا أي رد ظاهر = فقدت المحادثة: نعيد السياق كاملاً بدل الاعتماد عليها.
                            if (result.optInt("turns", -1) == 0 && p.request.recapFull.isNotBlank()) {
                                val full = p.request.recapFull.take(30_000) + "\n\n" + p.basePrompt
                                p.request = p.request.copy(prompt = full)
                                mirrorFor(p.adapter.id, p.chatId).markOwn(full)
                                status(p, "الصفحة بلا المحادثة السابقة؛ أعدتُ السياق كاملاً")
                            }
                        }
                        p.stage = if (p.request.files.isNotEmpty() && p.attachedAt == 0L) "attach" else "prepare"
                    }
                    "attached" -> {
                        p.attachedAt = System.currentTimeMillis()
                        p.stage = "attach_wait"
                        status(p, "أُرفق الملف؛ بانتظار اكتمال رفعه في الموقع")
                    }
                    "attach_busy" -> {
                        if (System.currentTimeMillis() - p.attachedAt > 30_000L) p.stage = "prepare"
                    }
                    "attach_ready" -> {
                        if (System.currentTimeMillis() - p.attachedAt >= 2_500L) p.stage = "prepare"
                    }
                    "attach_failed" -> {
                        fail(p, "تعذّر إرفاق الملف/الصورة آلياً في هذا الموقع. أرفقه يدوياً من «الجلسة» ثم أعد المحاولة؛ لم تُرسل الرسالة.")
                        return@evaluateJavascript
                    }
                    "prepared" -> {
                        p.stage = "locate"
                        status(p, "وصل النص إلى حقل الموقع؛ جارٍ الإرسال")
                    }
                    "located" -> {
                        p.submitted = true
                        if (!p.tapped) {
                            p.tapped = true
                            tapCss(p.view, result.optDouble("x"), result.optDouble("y"))
                        }
                        p.stage = "poll"
                        releaseEditorFocus()
                        status(p, "نُقر زر الإرسال من التطبيق؛ ننتظر تأكيد الموقع")
                    }
                    "entered" -> {
                        p.submitted = true
                        p.enterTried = true
                        p.stage = "poll"
                        releaseEditorFocus()
                        status(p, "أُرسل Enter إلى حقل الموقع؛ ننتظر تأكيد الاستقبال")
                    }
                    "needs_send" -> {
                        p.submitted = false
                        when {
                            p.stage == "locate" && !p.enterTried -> p.stage = "enter"
                            p.stage == "enter" && !p.tapped -> p.stage = "submit"
                            else -> Unit
                        }
                    }
                    "clicked" -> {
                        p.submitted = true
                        p.stage = "poll"
                        releaseEditorFocus()
                        status(p, "نُقر زر الإرسال؛ ننتظر تأكيد الموقع، لا إعادة إرسال")
                    }
                    "awaiting_ack" -> status(p, "لم يؤكد الموقع استقبال الرسالة بعد")
                    "send_unconfirmed" -> {
                        fail(p, "تمت محاولة النقر لكن الموقع لم يؤكد الإرسال خلال 45 ثانية. لم أعِد المحاولة ولم أستخدم API.")
                        return@evaluateJavascript
                    }
                    "site_busy" -> {
                        // الموقع ما زال يولّد ردًا سابقًا: ننتظر انتهاءه بدل إنهاء الخطوة فوراً،
                        // وإلا تقطعت سلسلة أدوات الوكيل بعد أول تبادلين.
                        // LION-HEARTBEAT-1: عدّاد 25 ثانية كان يقطع الصفحة وهي تكتب فعلاً (كود طويل).
                        // صبر زمني 8 دقائق مع نبض دوري وتمديد المهلة: الصفحة ترد على الاستطلاع فهي حيّة.
                        p.submitted = false
                        if (p.siteBusySince == 0L) p.siteBusySince = System.currentTimeMillis()
                        val busySec = (System.currentTimeMillis() - p.siteBusySince) / 1000
                        if (System.currentTimeMillis() - p.siteBusySince > 8 * 60_000L) {
                            fail(p, "بقي الموقع يولّد ردًا سابقًا لأكثر من 8 دقائق. أوقفه من الجلسة ثم أعد المحاولة؛ لم تُرسل الرسالة.")
                            return@evaluateJavascript
                        }
                        bump(p)
                        status(p, "الموقع يولّد ردًا سابقًا؛ ننتظر انتهاءه قبل كتابة رسالتك (${busySec}ث) — الصفحة حيّة وترد")
                    }
                    "sent" -> {
                        p.submitted = true
                        p.stage = "poll"
                        p.siteBusySince = 0L
                        releaseEditorFocus()
                        status(p, "أُرسلت الرسالة إلى الصفحة؛ بانتظار جواب جديد")
                    }
                    "streaming" -> {
                        // الصفحة عادت للكتابة: أبطل أي تأكيد اكتمال سابق.
                        p.completeSeenAt = 0L
                        p.completeText = ""
                        p.siteBusySince = 0L
                        val streamed = result.optString("text")
                        if (streamed.isNotBlank()) {
                            if (streamed != p.lastText) {
                                bump(p)
                                p.lastText = streamed
                                p.lastTextAt = System.currentTimeMillis()
                                // بث حي: النص كاملاً كما في الصفحة، فقاعة تنمو لحظة بلحظة.
                                WebSessionMirror.partial(p.chatId, p.adapter.id, streamed)
                            } else {
                                waitNote(p)
                            }
                            streamNote(p, streamed.length)
                        } else {
                            waitNote(p)
                        }
                    }
                    "waiting" -> {
                        // الصفحة حيّة وتولّد (زر إيقاف/مؤشر كتابة/بث) بلا نص مرئي بعد: نبض يوضح ذلك
                        // بدل صمت يُقرأ «لا تجيب»، مع تمديد المهلة ما دامت الصفحة تعمل.
                        if (result.optBoolean("generating", false)) bump(p)
                        waitNote(p)
                    }
                                        "complete" -> {
                                        val text = result.optString("text").trim()
                        if (text.isBlank()) {
                            fail(p, "عاد جواب فارغ.")
                            return@evaluateJavascript
                        }
                        // مواقع بلا زر إيقاف/نسخ مقروء تُعدّ مكتملة بعد ثانيتين سكون؛ وقد تتوقف وسط
                        // التفكير/البحث ثم تكمل. نمهل قبل الإقفال، وأي نمو يعيدنا للبث.
                        // مع علامة إيقاف مؤكدة تكفي مهلة قصيرة فلا يتأخر الرد.
                        val confirmed = result.optBoolean("observedStop", false)
                        val grace = if (confirmed) 400L else 1800L
                        val now = System.currentTimeMillis()
                        if (p.completeText != text) { p.completeText = text; p.completeSeenAt = now }
                        if (text != p.lastText) {
                            p.lastText = text
                            p.lastTextAt = now
                            if (p.adapter.media.isEmpty()) WebSessionMirror.partial(p.chatId, p.adapter.id, text)
                        }
                        if (now - p.completeSeenAt >= grace) {
                            finish(p, WebSessionTransport.Reply(text, true, true))
                            return@evaluateJavascript
                        }
                    }
                    "input_rejected" -> {
                        p.submitted = false
                        fail(p, "لم يقبل محرر الموقع النص. افتح الجلسة ثم تشخيص الصفحة وأرسل التقرير؛ لم تُرسل الرسالة." + (if (p.lastDiag.isNotBlank()) " [" + p.lastDiag + "]" else ""))
                        return@evaluateJavascript
                    }
                    "input_disabled" -> {
                        p.submitted = false
                        fail(p, "حقل الموقع معطّل أو للقراءة فقط. أكمل تسجيل الدخول أو انتظر انتهاء الطلب السابق.")
                        return@evaluateJavascript
                    }
                    "draft", "draft_changed" -> {
                        p.submitted = false
                        fail(p, "يوجد نص في حقل الموقع. لم أستبدله. امسحه أو أرسله يدويًا ثم أعد المحاولة.")
                        return@evaluateJavascript
                    }
                    "page_hidden" -> {
                        // Just re-attached or backgrounded: wake the renderer and wait for visibility, don't type blind.
                        p.hiddenTicks++
                        p.view.onResume()
                        p.view.resumeTimers()
                        p.view.requestLayout()
                        status(p, "الصفحة ما زالت مخفية؛ أنتظر ظهورها قبل الكتابة")
                        if (p.hiddenTicks > 40) {
                            fail(p, "بقيت صفحة الموقع مخفية فلم أكتب فيها. افتح الجلسة من الإعدادات ثم أعد المحاولة.")
                            return@evaluateJavascript
                        }
                    }
                    "site_error" -> {
                        fail(p, "أعاد الموقع رسالة خطأ بدل الجواب: ${result.optString("text")}")
                        return@evaluateJavascript
                    }
                    "selector_error" -> {
                        fail(p, "محدد CSS غير صالح: ${result.optString("error")}")
                        return@evaluateJavascript
                    }
                    "lost", "not_sent" -> {
                        fail(p, "تغيّرت الصفحة وفُقد سياق الطلب. لم أكرر الإرسال.")
                        return@evaluateJavascript
                    }
                }
            }
            val delayMs = when (p.stage) {
                "poll" -> 220L
                "attach", "attach_wait", "prepare", "locate", "enter", "submit" -> 280L
                else -> 450L
            }
            scheduleTick(p, delayMs)
        }
    }
    /** استخراج محادثة الصفحة بعد جاهزيتها؛ إعادة محاولة حتى deadline إن لم تكتمل أحمال الصفحة. */
    private fun scheduleCapture(adapter: WebSiteAdapter, chatId: String, delayMs: Long) {
        if (destroyed || chatId.isBlank()) return
        val view = pool[adapter.id] ?: return
        main.postAtTime(
            { runCapture(adapter, view, chatId, System.currentTimeMillis() + 12_000L) },
            SystemClock.uptimeMillis() + delayMs
        )
    }

    private fun runCapture(adapter: WebSiteAdapter, view: WebView, chatId: String, deadline: Long) {
        if (destroyed || chatId.isBlank() || pending != null) return
        if (pool[adapter.id] !== view) return
        val load = loads[view]
        if (load?.phase != WebPageLoad.Phase.READY) {
            if (System.currentTimeMillis() < deadline && load?.phase != WebPageLoad.Phase.FAILED) {
                main.postDelayed({ runCapture(adapter, view, chatId, deadline) }, 900)
            }
            return
        }
        if (!adapter.accepts(view.url.orEmpty())) return
        val js = render(adapter, "capture", "capture")
        view.evaluateJavascript(js) { raw ->
            if (destroyed || pending != null) return@evaluateJavascript
            val decoded = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
            val obj = runCatching { JSONObject(decoded ?: "{}") }.getOrNull() ?: return@evaluateJavascript
            if (obj.optString("status") != "captured") return@evaluateJavascript
            val turns = obj.optJSONArray("turns") ?: return@evaluateJavascript
            val mirror = mirrorFor(adapter.id, chatId)
            var delivered = 0
            for (i in 0 until turns.length()) {
                val t = turns.optJSONObject(i) ?: continue
                val role = t.optString("role")
                val text = t.optString("text").trim()
                if ((role != "user" && role != "assistant") || text.isBlank()) continue
                // ما كتبه التطبيق في الصفحة (رسالة أو رد مكتمل) معلوم مسبقاً؛ الجديد فقط ينعكس للشات.
                if (mirror.admit(text)) {
                    WebSessionMirror.capturedTurn(chatId, adapter.id, role, text)
                    delivered++
                }
            }
            if (delivered > 0 && interactive) {
                display(false, "${providerInfo(adapter.id).shortName} • انعكست $delivered رسالة جديدة من الصفحة إلى الشات")
            }
        }
    }

    /** زر «ما في الصفحة» والعكس الدوري للجلسة المفتوحة: يعكس آخر تفاعل في الصفحة إلى الشات. */
    fun captureCurrent() {
        val id = displayedProvider ?: return
        val adapter = WebSiteAdapters.get(id, prefs) ?: return
        val view = pool[id] ?: return
        val chatId = chatIds[id]?.takeIf { it.isNotBlank() } ?: ActiveChat.id
        if (pending != null) return
        runCapture(adapter, view, chatId, System.currentTimeMillis() + 12_000L)
    }

    private var mirrorVer = -1L
    private var mirrorFullAt = 0L
    private var mirrorBusy = false
    private var mirrorBusyAt = 0L

    /** LION-LIVE-1: فحص خفيف بعدّاد تغيّر DOM؛ لا التقاط كامل إلا بعد هدوء الصفحة (لا فقاعات ناقصة أثناء التوليد). */
    private fun mirrorProbe() {
        val id = displayedProvider ?: return
        val adapter = WebSiteAdapters.get(id, prefs) ?: return
        val view = pool[id] ?: return
        val nowStart = SystemClock.uptimeMillis()
        if (mirrorBusy && nowStart - mirrorBusyAt < 5_000L) return
        if (loads[view]?.phase != WebPageLoad.Phase.READY || !adapter.accepts(view.url.orEmpty())) return
        mirrorBusy = true
        mirrorBusyAt = nowStart
        view.evaluateJavascript(render(adapter, "mirror", "mirror_tick")) { raw ->
            mirrorBusy = false
            if (destroyed || pending != null) return@evaluateJavascript
            val decoded = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
            val obj = runCatching { JSONObject(decoded ?: "{}") }.getOrNull() ?: return@evaluateJavascript
            if (obj.optString("status") != "mirror") return@evaluateJavascript
            val ver = obj.optLong("ver", -1L)
            val quiet = obj.optLong("quiet", 0L)
            val generating = obj.optBoolean("generating", false)
            val now = SystemClock.uptimeMillis()
            val changed = ver != mirrorVer && !generating && quiet >= 700L && now - mirrorFullAt > 1_200L
            if (changed || now - mirrorFullAt > 10_000L) {
                mirrorVer = ver
                mirrorFullAt = now
                captureCurrent()
            }
        }
    }

    override fun cancel(token: String) {
        main.post {
            queued.removeAll { it.first.token == token }
            pending?.takeIf { it.request.token == token }?.let {
                haltPage(it.view, it.adapter)
                fail(it, "أُلغي الطلب.")
            }
        }
    }

    /** ضغط فعلي على زر الإيقاف داخل الصفحة (JS أولاً، ثم لمسة حقيقية إن بقي المولّد يعمل). */
    private fun haltPage(view: WebView, adapter: WebSiteAdapter) {
        if (destroyed) return
        runCatching {
            view.evaluateJavascript(render(adapter, "halt", "halt")) { }
        }
    }

    override fun halt() {
        main.post {
            val target = pending?.let { it.view to it.adapter }
                ?: displayedProvider?.let { id ->
                    val a = WebSiteAdapters.get(id, prefs)
                    val v = pool[id]
                    if (a != null && v != null) v to a else null
                }
            target?.let { (v, a) -> haltPage(v, a) }
        }
    }
    fun cancelCurrent() { pending?.let { fail(it, "أُلغي الانتظار. يمكنك إيقاف التوليد من الصفحة.") } }
    fun destroy() {
        destroyed = true
        closeLoginPopup()
        keepAlive(false)
        chooserCallback?.onReceiveValue(null)
        chooserCallback = null
        runCatching { chooserLauncher?.unregister() }
        WebSessionStatus.markAllClosed("أُغلقت جلسة الويب")
        setCaptureLoop(false)
        runCatching { activity.window.decorView.viewTreeObserver.removeOnGlobalLayoutListener(imeGuard) }
        pending?.let { fail(it, "أُغلقت واجهة التطبيق.") }
        while (queued.isNotEmpty()) queued.removeFirst().second(WebSessionTransport.Reply("⚠️ أُغلقت واجهة التطبيق.", false))
        main.removeCallbacksAndMessages(null)
        container.removeAllViews()
        pool.values.forEach { it.stopLoading(); it.destroy() }
        pool.clear()
        loads.clear()
        WebSessionTransport.detach(this)
    }
}

/**
 * سياسة استشفاء جلسة الويب قبل إرسال الرسالة (معزولة لاختبار JVM المباشر دون WebView).
 * القاعدة الذهبية: لا إعادة محاولة مطلقاً إذا أُرسلت الرسالة (submitted == true) أو سُجّلت محاولة استشفاء سابقة،
 * ولا عند أخطاء الشهادة (SSL) أو رفض الصلاحية الصريح (HTTP 401/403).
 * LION-CHAT-KEEP-1: رابط المحادثة المحفوظ يُحذف فقط عند فشل حاسم (HTTP 404/410)؛ الأخطاء العابرة
 * (5xx/429/408، PAGE_ERROR، LOAD_TIMEOUT) تُبقيه كما هو — تحميل متعثر واحد لا يجدر به أن يفقد
 * ارتباط التطبيق بخيط المحادثة على الموقع للأبد، فالرابط قد يعمل من المحاولة التالية.
 */
internal object WebPreSubmitRecovery {
    enum class Trigger { RENDER_GONE, PAGE_ERROR, HTTP_ERROR, SSL_ERROR, LOAD_TIMEOUT }

    data class Decision(
        val recover: Boolean,
        val clearSavedChatUrl: Boolean = false,
        val fallbackToBaseUrl: Boolean = false,
        val reason: String = "",
        /** LION-CHAT-KEEP-3: رسالة عربية للمستخدم عند قرار نهائي (حذف رابط المحادثة المحفوظ 404/410).
         *  فارغة = لا إشعار خاص، وتُعرض [reason] التقنية كالمعتاد عبر قناة الحالة. */
        val userNotice: String = ""
    )

    fun decide(
        trigger: Trigger,
        submitted: Boolean,
        alreadyRecovered: Boolean,
        restoredChatUrl: Boolean,
        httpStatus: Int = 0
    ): Decision {
        if (submitted || alreadyRecovered) return Decision(false)
        return when (trigger) {
            Trigger.SSL_ERROR -> Decision(false)
            Trigger.HTTP_ERROR -> when {
                httpStatus == 401 || httpStatus == 403 -> Decision(false)
                (httpStatus == 404 || httpStatus == 410) && restoredChatUrl -> Decision(
                    recover = true,
                    clearSavedChatUrl = true,
                    fallbackToBaseUrl = true,
                    reason = "رابط المحادثة المحفوظ لم يعد صالحاً (HTTP $httpStatus)؛ أعود للمدخل الأساسي مع السياق الكامل",
                    // LION-CHAT-KEEP-3: الحذف هنا قرار نهائي لا رجعة فيه، فيوجب إبلاغ المستخدم برسالة واضحة.
                    userNotice = "رابط محادثة الموقع لم يعد صالحاً؛ أنشأتُ سياقاً جديداً من السجل"
                )
                httpStatus in 500..599 || httpStatus == 429 || httpStatus == 408 -> Decision(
                    recover = true,
                    // LION-CHAT-KEEP-1: خطأ خادم عابر لا يحذف رابط المحادثة المحفوظ.
                    clearSavedChatUrl = false,
                    fallbackToBaseUrl = restoredChatUrl,
                    reason = "خطأ خادم عابر (HTTP $httpStatus) قبل الإرسال؛ أعيد التحميل مرة واحدة (رابط محادثتك يبقى محفوظاً)"
                )
                else -> Decision(false)
            }
            Trigger.RENDER_GONE -> Decision(
                recover = true,
                clearSavedChatUrl = false,
                fallbackToBaseUrl = restoredChatUrl,
                reason = "توقفت عملية عارض المتصفح قبل الإرسال؛ أعيد تشغيل الجلسة تلقائياً مرة واحدة"
            )
            Trigger.PAGE_ERROR -> Decision(
                recover = true,
                // LION-CHAT-KEEP-1: فشل تحميل عابر لا يحذف رابط المحادثة المحفوظ.
                clearSavedChatUrl = false,
                fallbackToBaseUrl = restoredChatUrl,
                reason = "تعذّر التحميل الأولي قبل الإرسال؛ أعيد التحميل تلقائياً مرة واحدة (رابط محادثتك يبقى محفوظاً)"
            )
            Trigger.LOAD_TIMEOUT -> Decision(
                recover = true,
                // LION-CHAT-KEEP-1: مهلة تحميل عابرة لا تحذف رابط المحادثة المحفوظ.
                clearSavedChatUrl = false,
                fallbackToBaseUrl = true,
                reason = "تأخر التحميل الأولي 30ث قبل الإرسال؛ أعيد فتح المدخل الأساسي مرة واحدة (رابط محادثتك يبقى محفوظاً)"
            )
        }
    }
}

