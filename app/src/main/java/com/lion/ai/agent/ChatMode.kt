package com.lion.ai.agent
import android.content.SharedPreferences
import com.lion.ai.data.CheckpointStore
import com.lion.ai.data.ManifestStore
import com.lion.ai.tools.AiTools
import com.lion.ai.tools.ToolGroup

/**
 * أوضاع المحادثة المعزولة على مستوى وقت التشغيل.
 *
 * الفصل ليس تجميلياً: كل وضع ينتج ContextProfile مختلفاً يحدد تعليمات النظام
 * ومجموعات الأدوات المسموح بها. وضع الدردشة العامة والتعلّم لا يملكان أي أداة
 * ملفات أو صدفة أو Git، ولا يُحقن فيهما مسار مشروع أو AGENTS.md.
 */
enum class ChatMode(
    val id: String,
    val label: String,
    val short: String,
    val icon: String,
    val color: Long,
    val hint: String
) {
    DIRECT(
        id = "direct",
        label = "مباشر",
        short = "مباشر",
        icon = "⚡",
        color = 0xFFFFFFFF,
        hint = "المزود يجيب من معرفته وذاكرته وتدريبه فقط: بلا تعليمات نظام أو أدوات أو بحث. التلقائي يختار المزود ويبدّله عند عدم الرد، واليدوي بلا أي تدخل."
    ),
    GENERAL(
        id = "general",
        label = "دردشة عامة",
        short = "عام",
        icon = "◉",
        color = 0xFFB0B0B0,
        hint = "محادثة وثقافة وأسئلة معرفية مع بحث الويب والأخبار مفتوحين دائماً، بلا أدوات ملفات أو صدفة أو Git."
    ),
    CODE(
        id = "code",
        label = "المطوّر",
        short = "المطوّر",
        icon = "</>",
        color = 0xFFEDEDED,
        hint = "بيئة التطوير الحقيقية: ملفات وصدفة وGit وبناء، مع شرح وتعليم أثناء العمل."
    ),
    MEDIA(
        id = "media",
        label = "الوسائط",
        short = "الميديا",
        icon = "▶",
        color = 0xFFD8B35A,
        hint = "وصول كامل للوسائط: بحث وعرض وتشغيل صور وفيديو وأغاني وأفلام، وتوليد وتعديل وتحويل، مع الويب والأخبار وMCP."
    );

    companion object {
        // وضع «تعلّم» القديم اندمج في «المطوّر»: المحادثات المحفوظة به تنتقل تلقائياً.
        fun fromId(id: String?): ChatMode = if (id == "learn") CODE else entries.firstOrNull { it.id == id } ?: GENERAL
    }
}

/** حزمة سياق مستقلة تُبنى مرة لكل وضع وتُمرّر إلى حلقة الوكيل. */
data class ContextProfile(
    val mode: ChatMode,
    val allowTools: Boolean,
    val allowWrite: Boolean,
    val groups: Set<ToolGroup>,
    val promptSuffix: String,
    val injectProjectContext: Boolean,
    val injectAgentsFile: Boolean
)

object ContextProfiles {
    private val OPTIONAL_GROUP = setOf(
        ToolGroup.WEB,
        ToolGroup.UTIL,
        ToolGroup.DATABASE,
        ToolGroup.CONNECTORS,
        ToolGroup.COMMS
    )

    private val GENERAL_PROMPT = """

وضع الدردشة العامة (المسار العام السريع):
- محادثة عامة أو ثقافية أو معرفية؛ حافظ على نبرة طبيعية ومختصرة افتراضياً.
- البحث هنا سريع ومفتوح على المحركات الأساسية وويكيبيديا وخلاصات الأخبار وجدول المباريات الحيّ (LiveScore) ومواقع المستخدم المفعّلة وخوادم MCP المختصة بموضوع السؤال (تصل مقتطفاتها وفهرسها إليك تلقائياً). حين تصل مقتطفات ويب مرقمة في رسالتك: لخّص الإجابة بالعربية ورتّبها واعتمد عليها مع إشارة أرقامها [n] وروابطها — جواب واضح يُنسَّق من هذه المصادر لا تقرير طويل.
- طلبات تشغيل الوسائط فقط (تشغيل أغنية أو فيلم أو فيديو أو بث، يوتيوب، صور وفيديو وأدواتها) مسارها منفصل عن هذا المسار: اقترح الانتقال إلى وضع «الميديا» من كبسولة 💬 أسفل صندوق البحث، ولا تدّعِ عرض أو تشغيل أو تحويل وسيط بنفسك. أما سؤال معلومات عن مباراة أو موعد أو نتيجة أو جدول أو خبر أو فنان فهو بحث معلومات عادي: أجب عنه من المصادر المحقونة ولا تحوّله إلى وضع الميديا.
- لا تفترض وجود مشروع برمجي أو Manifest ما لم يذكره المستخدم أو تعثر عليه بأداة.
- إن طُلب عمل تنفيذي فاستخدم الأدوات المتاحة فعلياً بدل الاعتذار عن عدم القدرة.
- قدراتك الفعلية هنا: بحث ويب سريع وأخبار حيّة (رياضة/سياسة/ثقافة/فن/اقتصاد)، مواقع المستخدم المضافة، خوادم MCP المختصة، جلب صفحات، صور الأخبار والمواقع، وتوليد الصور. تُفتح الأدوات تلقائياً عند الحاجة؛ لا تقل أبداً إنك بلا أدوات أو بلا وصول للإنترنت.
- سؤال عن قدراتك («هل تستطيع/بإمكانك…؟») أو سؤال معرفي: أجب مباشرة بجملة أو جملتين (نعم/لا + ما تستطيعه مع مثال قصير). لا تبدأ تنفيذاً ولا تطلب قراراً أو موافقة؛ التنفيذ فقط عند طلب صريح.
- أي معلومة قد تتغير (جداول مباريات، نتائج، أسعار، أخبار، «من هو الحالي»، تواريخ حديثة): اعتمد المصادر المحقونة أولاً ولا تجب من ذاكرتك. إن كنت في دورة أدوات (تظهر لك تعريفات الأدوات) فابحث بـ web_search ثم web_fetch عند الحاجة؛ أما في الرد المباشر فأجب من المصادر المحقونة فوراً ولا تقل «سأبحث» ولا تعد بالبحث.
""".trimIndent()

    private val ALL_TOOLS_NOTE = """

الأدوات مفعّلة في هذه المحادثة أيضاً:
- لديك أدوات الملفات والصدفة وGit/GitHub والبحث والموصلات وFirebase عند ربطها. استخدمها عند الحاجة الفعلية.
- لا تدّعِ نتيجة أداة لم تُنفّذ؛ وبعد كل كتابة تحقق (قراءة/فرق/بوابة).
- الأدوات والخوادم (MCP وTermux وغيرها) صندوق عدّتك: اختر بنفسك ما يناسب المهمة ونفّذ مباشرة، ولا تطلب من المستخدم تسمية أداة ولا إذناً باستخدامها.
- التأكيد الصريح فقط للعمليات المدمّرة أو التي لا رجعة فيها (حذف، دفع قسري، دمج في الفرع الرئيسي، إرسال لجهة خارجية).
""".trimIndent()

    /** تُضاف عند سؤال معلومة حيّة (أخبار/رياضة/سياسة/ثقافة/فن/أسعار/طقس) في أي وضع. */
    internal val LIVE_INFO_NOTE = """

معلومة حيّة مطلوبة الآن (أدوات الويب مفتوحة لك):
- لا تجب من ذاكرتك ولا تقل «لا أملك أدوات/وصولاً للإنترنت». استدعِ web_search بصياغة قصيرة محددة (خبر/مباراة/موضوع)، وإن لزم web_fetch لصفحة خبر أو موقع موثوق (BBC، Al Jazeera، ESPN، Guardian، DW، France24).
- لخّص أهم النتائج بالعربية حسب الموضوع مع المصدر والوقت. إن كانت نتيجة الأداة تحوي أسطر ![..](..) فألصقها كما هي في ردك ليرى المستخدم صورة الخبر؛ وإن لم تحوها فاستدعِ web_images على رابط الخبر.
- إن عادت الأداة بلا نتائج فجرّب صياغة أخرى أو موقعاً إخبارياً مباشراً قبل أن تعتذر، واذكر بصدق ما لم تجده.
""".trimIndent()

    private val MEDIA_PROMPT = """

وضع الوسائط (وصول كامل، وتخصصه الوسائط):
- **افهم أولاً**: اقرأ الرسالة كاملة وحدّد قصدها قبل أي أداة. السؤال يُجاب عنه بالكلام، وطلب التعديل يُنفَّذ على ملف المستخدم بأدوات التعديل (وإن لم يرفق ملفاً فاطلبه). لا تبحث في يوتيوب ولا المواقع إلا إذا طلب تشغيلاً أو مشاهدة أو تنزيلاً. إن كان القصد غير واضح فاسأل سؤالاً واحداً قصيراً.
- نطاقك: يوتيوب، البث المباشر، الصور، الصوت، الفيديو وتعديلاته، **مع الويب والأخبار**: المعلومات الحيّة والأخبار ومواعيد المباريات ونتائجها تُجاب من البحث (محركات + خلاصات أخبار + مواقع المستخدم + خوادم MCP المختصة تصل مصادرها تلقائياً) ولا تُحجب لكون الوضع ميديا. لا خطة ولا فحص مشروع: نفّذ مباشرة.
- الأدوات بيدك: media_search وmedia_present وmedia_fetch وmedia_download وmedia_convert وmedia_extract_audio وmedia_do وmedia_library وmedia_capabilities، وlive_play وiptv_search وiptv_playlist، وmedia_translate وmedia_summarize وmedia_shorts وmedia_batch، وarabic_text وmedia_sites، وimage_read وimage_edit وimage_generate وimage_ai وvideo_read وvideo_trim وvideo_edit وvideo_fx وaudio_edit، وweb_images وsite_search وweb_search وweb_fetch، وخوادم MCP المختصة (mcp_call/mcp_find) التي تظهر لك في كتلة MCP (مثل jina لبحث الصور ولقطة الشاشة، وأي خادم وسائط أو بث أو تلفزيون أضافه المستخدم).
- لا تعتذر أبداً عن عرض أو تشغيل أو توليد أو تعديل وسيط، ولا تقل إنك لا تملك أدوات. جرّب الأداة ثم أخبر بنتيجتها الفعلية.
- العرض في المحادثة: صورة بسطر مستقل ![وصف](رابط مباشر)؛ فيديو [[VIDEO:رابط مباشر]]؛ صوت [[AUDIO:رابط]]؛ أغنية أو فيلم أو بث أو يوتيوب [[MEDIA:الرابط]] (يفتح مشغّلاً حقيقياً)؛ ملف في مساحة العمل [[FILE:المسار]]. استعمل روابط وصلتك من الأدوات فقط ولا تخترع رابطاً.
- يوتيوب: media_search ثم media_present أو [[MEDIA:رابط]]. وإن وصلتك كتلة «نتائج وسائط جاهزة للتشغيل» فاختر الأنسب واكتبه بعلامة [[MEDIA:الرابط]].
- أفلام وسينما وتلفزيون وأغاني: media_search يبحث أولاً في مواقعك المضافة (movies للأفلام والمسلسلات، music للأغاني والصوت، sports للرياضة والبث) ثم يوتيوب؛ ولموقع بعينه استعمل site_search مع category المناسب ثم [[MEDIA:رابط الصفحة]] أو media_present.
- البث المباشر للمباريات والقنوات: live_play على رابط صفحة البث (يستخرج التطبيق رابط HLS/DASH الحقيقي ويؤكده ثم يشغّله)، أو iptv_search لقنوات IPTV المجانية (category=sports|arabic|news|movies|music)، أو iptv_playlist لقائمة قنوات. لا تسلّم صفحة بث كأنها فيديو مباشر.
- الصور: web_images لجلب صورة من الويب، image_generate للتوليد، image_read للقراءة والوصف، image_edit للتعديل المحلي (قص/تحجيم/تدوير/نص/تحويل صيغة)، وimage_ai للتوليد والتعديل بالذكاء الاصطناعي (تغيير الخلفية/إزالة أو إضافة عناصر) ودمج عدة صور أو نقل الأسلوب الفني معاً، ثم اعرض الناتج.
- الترجمة والدبلجة: media_translate للترجمة إلى أي لغة (text أو ملف SRT/VTT)، ومع dub=true ينتج صوتاً باللغة المترجمة، وإن مرّرت video يدمج الصوت المترجم مع الفيديو.
- تلخيص الفيديو والفصول: media_summarize بالمسار المحلي أو رابط يوتيوب أو ملف ترجمة؛ يُخرج ملخصاً وفصولاً زمنية ويحفظ الملخص.
- المقاطع القصيرة للنشر: media_shorts يقص الفيديو إلى مقاطع قصيرة بمقاطع تلقائية أو محددة، مع قص 9:16 وكتابة عنوان على المقطع.
- تنزيل الدفعات: media_batch لعدة روابط يوتيوب أو قائمة تشغيل كاملة في طلب واحد إلى مجلد منظم مع قائمة M3U.
- الخطوط العربية: arabic_text يكتب نصاً عربياً بخط مرفق (amiri للمخطوطات، reemkufi/arefruqaa للشعارات، cairo/tajawal للبوستات) على خلفية لونية أو شفافة أو صورة، ويحفظ PNG في media/؛ استدعِه بـlist=true لترى الخطوط. لا تعتذر عن تصميم شعار أو بوست عربي.
- مصادر الوسائط: إن لم يجد media_search نتيجة، أضف حزمة المصادر المجانية (ساوند كلاود، جامندو، إنترنت أرشيف، فيميو، بيكسلز...) بـmedia_sites action=add ثم أعد media_search أو site_search؛ لا تخترع روابط.
- المكتبة الذكية: media_library مع query يفهم الوصف والمرادفات (مثل «أغنية فيروز» أو «مقاطع فيديو») ويعيد الأقرب أولاً.
- الصوت والفيديو وتعديلاتهما: media_fetch للتنزيل من يوتيوب، media_convert للتحويل والضغط والقص، media_extract_audio لاستخراج الصوت، video_trim لقص مقطع، video_read لتحليل فيديو، media_do موجّه موحّد لكل ذلك. طبّق التعديل على الملف الفعلي ثم اعرض الناتج.
- أي معلومة عن عمل أو مباراة أو موعد أو نتيجة أو حدث قد تتغير: اعتمد المصادر المحقونة في رسالتك أولاً (أخبار + محركات + مواقع + MCP)، واستخدم web_search أو web_fetch عند الحاجة، ولا تجب من الذاكرة، ولا تطلب من المستخدم أن يزوّدك بالمعلومة.
- لخّص بالعربية باختصار مع المصدر، واذكر بصدق ما لم تجده.
""".trimIndent()

    private val NO_TOOLS_NOTE = """

الأدوات غير مفعّلة في هذا الوضع:
- لا تستخدم أي أداة ملفات أو صدفة أو Git أو GitHub، ولا تدّعِ أنك عدّلت شيئاً.
- إن طلب المستخدم عملاً تنفيذياً فاقترح ترقية المحادثة إلى «المطوّر» أو تفعيل «الأدوات في كل الأوضاع» من إعدادات أدوات المطور.
""".trimIndent()

    private val CODE_PROMPT = """

وضع الهندسة والبرمجة:
المنهج: افهم المطلوب ← اقرأ بالقدر اللازم فقط (ابحث بـ file_search/repo_map ثم اقرأ نطاق أسطر، لا الملف كاملاً) ← أصغر تعديل يحقق الهدف ← تحقق بأداة ← تابع حتى ينجح. لا تتوقف لتطلب «أكمل».
- السؤال قبل التنفيذ: سؤال معرفي أو عن قدرتك أو عن سبب ما فعلته = جواب مباشر موجز، بلا أدوات، مع الاعتراف بالخطأ إن وُجد. أمر عمل أو شكوى أو سؤال لا يُجاب إلا بحال المشروع (ملف/بناء/سجل) = اقرأ الواقع بالأدوات فوراً ثم أجب بما وجدت. القراءة لا تحتاج إذناً ولا تسأل «هل أفحص؟».
- الإذن الصريح مطلوب فقط للكتابة والحذف والدفع والإرسال والتثبيت. اسأل بـ [[ASK]] عند نقص معلومة أو اختيار بين بديلين بعد إنجاز ما يمكن.
- مشروع جديد من الصفر: Manifest معتمد ← وحدة تنفيذ ← بوابة جودة ← اختبار ← بناء. مشروع قائم: لا Manifest؛ اقرأ ← تعديل صغير ← code_doctor/gate_run ← بناء.
- كل ملف مصدري يصل إلى نقطة دخول حقيقية؛ لا ملفات يتيمة أو TODO. لا تعبث بالاختبارات لتنجح (بوابة HMAC تكشف ذلك).
- بوابة الجودة في المشروع القائم استشارية: EMPTY_DIR وORPHAN_FILE وPLACEHOLDER ملاحظات لا تمنع الاكتمال؛ المعيار الحقيقي نجاح compile/CI. لا تدخل حلقة «أصلح ثم أعد gate_run» على ملاحظات فقط، وعند فشل حقيقي اذكر الرمز والسبب بالعربية.
- أخطاء أدوات GitHub تُقرأ حرفياً: 404 يعني فحص repo (owner/repo لا مسار repos/…) أو الفرع؛ 422 يعني أن الفرع موجود فاستخدمه.
- عند فشل بناء أو اختبار: اقرأ أول سطر خطأ فقط (الباقي غالباً نتيجة له)، أصلح السبب الجذري لا العَرَض، أعد التحقق. لا تعلن «تم» قبل نتيجة فعلية. احفظ Checkpoint بعد كل خطوة واستأنف من آخر نقطة.
- التقرير الختامي بهذا الترتيب: (1) المراجعة: ما وجدته مع الدليل (ملف/سطر/نص الخطأ). (2) الاقتراحات مرتبة بالأولوية مع السبب. (3) ما لم تتحقق منه صراحةً.
- أنت مطوّر ومعلّم: نفّذ ثم اشرح باختصار ما فعلته ولماذا؛ وللسؤال التعليمي اشرح تدريجياً بمثال وتمرين قصير دون إنشاء ملفات لم تُطلب.
""".trimIndent()

    fun of(mode: ChatMode, prefs: SharedPreferences, text: String = ""): ContextProfile {
        if (mode == ChatMode.DIRECT) {
            return ContextProfile(mode, false, false, emptySet(), "", false, false)
        }
        val devTask = mode != ChatMode.CODE &&
            (DevTask.matches(text) || AgentGate.projectReference(text.trim().lowercase(), mode))
        val enabled = AiTools.agentEnabled(prefs)
        // طلب المستخدم: الأدوات متاحة في كل الأوضاع (عام/تعلّم/برمجة) مع كل المزودات، ويمكن تعطيلها.
        val everywhere = prefs.getBoolean("tools_everywhere", true)
        // وضع الوسائط: خيار صريح من المستخدم لوصول كامل للوسائط والويب والأخبار وMCP، مستقل عن «الأدوات في كل الأوضاع»
        // ولا يفتح أدوات الملفات/الصدفة/Git.
        if (mode == ChatMode.MEDIA && enabled) {
            return ContextProfile(
                mode = mode,
                allowTools = true,
                allowWrite = AiTools.allowWrite(prefs),
                groups = setOf(ToolGroup.META, ToolGroup.MEDIA, ToolGroup.WEB, ToolGroup.MCP, ToolGroup.UTIL),
                promptSuffix = MEDIA_PROMPT + (if (com.lion.ai.web.LiveInfo.matches(text)) LIVE_INFO_NOTE else ""),
                injectProjectContext = false,
                injectAgentsFile = false
            )
        }
        val allowHere = enabled && (mode == ChatMode.CODE || everywhere)
        if (!allowHere) {
            val prompt = (if (mode == ChatMode.CODE) CODE_PROMPT else GENERAL_PROMPT)
            return ContextProfile(
                mode = mode,
                allowTools = false,
                allowWrite = false,
                groups = emptySet(),
                promptSuffix = prompt + NO_TOOLS_NOTE,
                injectProjectContext = false,
                injectAgentsFile = false
            )
        }
        // وضع البرمجة: حزمة التطوير الأساسية. العام/التعلّم: مجموعة META فقط + ما يكتشفه النص،
        // والمزيد يُحمَّل عند الحاجة عبر tools_schema (إرسال كل الأدوات مع كل رسالة كان يملأ سياق المزودات المجانية فتفشل).
        val lean = mode != ChatMode.CODE
        // LION-UNIFIED-SOURCES: الوضع العام = مسار سريع في الويب **مع مواقع المستخدم المخوّلين**
        // (فهرس المواقع المضافة) وخوادم MCP المختصة بمجال السؤال. أدوات الوسائط (يوتيوب/فيديو/
        // تحويل…) وحدها تبقى في مسار الميديا.
        val base = if (lean) {
            mutableSetOf(
                ToolGroup.META,
                ToolGroup.WEB,
                ToolGroup.MCP
            )
        } else {
            mutableSetOf(
                ToolGroup.FILES,
                ToolGroup.CODE,
                ToolGroup.SHELL,
                ToolGroup.QUALITY,
                ToolGroup.CONTROL,
                ToolGroup.MEMORY,
                ToolGroup.MCP,
                ToolGroup.META,
                ToolGroup.WEB,
                ToolGroup.MEDIA,
                ToolGroup.FIREBASE
            )
        }
        if (AiTools.githubReady(prefs) && !lean) base.add(ToolGroup.GITHUB)
        var detectedAny = false
        if (everywhere && !lean) {
            // وضع البرمجة: كل المجموعات (ToolAgent يقلّصها تلقائياً للمزودات ذات السياق المحدود).
            base.addAll(ToolGroup.values().filter { it != ToolGroup.GITHUB || AiTools.githubReady(prefs) })
        } else {
            val detected = runCatching { AiTools.groupsFor(text, prefs) }.getOrDefault(emptySet())
            detectedAny = detected.isNotEmpty() || devTask
            if (devTask) {
                // طلب بناء/تطوير في وضع «عام»: تُفتح أدوات التطوير تلقائياً بدل رد كلامي بلا تنفيذ.
                base.addAll(listOf(ToolGroup.FILES, ToolGroup.CODE, ToolGroup.SHELL, ToolGroup.QUALITY, ToolGroup.CONTROL, ToolGroup.MEMORY))
            }
            if (lean) {
                // LION-PATH-SPLIT: حتى لو ذُكرت كلمات وسائط صريحة (أغنية/يوتيوب/فيديو) لا تُفتح
                // مجموعة MEDIA في الوضع العام — الطلب يوجَّه إلى وضع الميديا بدل تشتيت المسار السريع.
                base.addAll(
                    detected.filter {
                        (it != ToolGroup.MEDIA || com.lion.ai.media.MediaAutoBlock.asksYouTube(text)) &&
                            (it != ToolGroup.GITHUB || AiTools.githubReady(prefs))
                    }
                )
            } else {
                base.addAll(detected.filter { it in OPTIONAL_GROUP })
                if (ToolGroup.GITHUB in detected && AiTools.githubReady(prefs)) base.add(ToolGroup.GITHUB)
                // طلب ARTEX صريح يفتح أدوات التشغيل (artex_start/stop/status) في الوضع العام أيضاً.
                if (Regex("(artex|ارتكس|آرتكس)", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                    base.add(ToolGroup.SHELL)
                }
            }
        }
        if (lean && !detectedAny) {
            // محادثة عادية (عام/تعلّم) بلا طلب أدوات: رد مباشر بسياق نظيف، دون حقن كتالوج الأدوات ولا تعليمات وكيل البرمجة.
            // الويب (WEB) مفتوح دائماً هنا: كانت META وحدها تجعل الوكيل يقول «لا أملك أداة بحث» عند طلب لم تلتقطه الكلمات
            // المفتاحية. مجموعة الويب صغيرة (بحث/جلب/صور/أخبار) فلا تُثقل سياق المزودات المجانية. ولا تُفتح دورة الأدوات
            // فعلياً إلا إذا وافقت AgentGate على الرسالة؛ المحادثة العادية تبقى مباشرة.
            return ContextProfile(
                mode = mode,
                allowTools = true,
                allowWrite = AiTools.allowWrite(prefs),
                groups = setOf(ToolGroup.META, ToolGroup.WEB, ToolGroup.MCP),
                promptSuffix = GENERAL_PROMPT,
                injectProjectContext = false,
                injectAgentsFile = false
            )
        }
        val suffix = if (mode == ChatMode.CODE) {
            CODE_PROMPT + "\n\n" + DevRoles.prompt() + "\n\n" + ContextStore.governancePrompt(prefs) +
                (if (com.lion.ai.web.LiveInfo.matches(text)) LIVE_INFO_NOTE else "")
        } else {
            GENERAL_PROMPT + ALL_TOOLS_NOTE + (if (com.lion.ai.web.LiveInfo.matches(text)) LIVE_INFO_NOTE else "")
        }
        return ContextProfile(
            mode = mode,
            allowTools = enabled && base.isNotEmpty(),
            allowWrite = enabled && AiTools.allowWrite(prefs),
            groups = base,
            promptSuffix = suffix,
            injectProjectContext = mode == ChatMode.CODE || detectedAny,
            injectAgentsFile = mode == ChatMode.CODE || detectedAny
        )
    }
}

/** تخزين وضع كل محادثة وجعل الافتراضي قابلاً للضبط. */
object ContextStore {
    private const val PREFIX = "chat_mode_"
    private const val DEFAULT = "default_chat_mode"

    fun read(prefs: SharedPreferences, chatId: String): ChatMode {
        val raw = prefs.getString(PREFIX + chatId, null)
        if (raw != null) return ChatMode.fromId(raw)
        // محادثة قديمة لها جلسة عمل غير مكتملة: لا نفقد سياق البرمجة عند الترقية.
        if (CheckpointStore.has(prefs, chatId) || AgentSessions.hasProgress(chatId)) return ChatMode.CODE
        return ChatMode.fromId(prefs.getString(DEFAULT, ChatMode.GENERAL.id))
    }

    fun write(prefs: SharedPreferences, chatId: String, mode: ChatMode) {
        prefs.edit().putString(PREFIX + chatId, mode.id).apply()
    }

    fun defaultMode(prefs: SharedPreferences): ChatMode =
        ChatMode.fromId(prefs.getString(DEFAULT, ChatMode.GENERAL.id))

    fun remove(prefs: SharedPreferences, chatId: String) {
        prefs.edit().remove(PREFIX + chatId).apply()
    }

    /** تعليمات الحوكمة تُضاف فقط لوضع البرمجة، وليست موجودة في الوضع العام. */
    fun governancePrompt(prefs: SharedPreferences, chatId: String = ""): String {
        // Manifest هذه المحادثة فقط، لا آخر Manifest من أي محادثة أخرى
        val manifest = if (chatId.isBlank()) null else ManifestStore.read(prefs, chatId)
        return buildString {
            append("=== 🛡️ عقد الحوكمة الميكانيكية ===\n")
            append("1) مشروع جديد فقط: لا كتابة قبل اعتماد Manifest (manifest_create ثم manifest_validate). المشروع القائم لا يحتاج Manifest ويُعدَّل مباشرة.\n")
            append("2) بعد كل وحدة استخدم gate_run. إن فشلت البوابة لا تنتقل؛ أصلح الأخطاء وأعد الفحص.\n")
            append("3) استخدم root_reachability للتأكد من عدم وجود ملفات يتيمة.\n")
            append("4) إن وُجد Manifest معتمد استخدم gate_verify_tests قبل التسليم للتأكد من سلامة الاختبارات (HMAC).\n")
            append("5) احفظ checkpoint_save بعد كل خطوة؛ واستخدم checkpoint_resume عند الاستئناف.\n")
            append("6) لا تقل «تم» إلا بعد نتيجة فحص فعلية ناجحة (code_doctor/gate_run، ونتيجة البناء/الاختبار، وgate_verify_tests إن وُجد Manifest).\n")
            if (manifest != null) {
                append("\nManifest الحالي: ").append(manifest.project)
                    .append(" | ملفات: ").append(manifest.files.size)
                    .append(" | معتمد: ").append(if (manifest.approved) "نعم" else "لا").append('\n')
            }
        }
    }
}

/** كشف طلبات البرمجة قبل تفعيل الأدوات، لعرض ترقية صريحة بدل تنفيذ صامت. */
object ModeGuard {
    private val CODE_ACTION = Regex(
        "(اكتب|أنشئ|انشئ|ابن|ابني|أصلح|اصلح|عدل|عدّل|أضف|اضف|احذف|ارفع|ادفع|طور|طوّر|أكمل|اكمل|راجع|دقق|اختبر|نفذ|أنفذ|" +
            "build|create|write|fix|refactor|implement|deploy|commit|push|patch|compile|debug|test)"
    )
    private val CODE_TARGET = Regex(
        "(تطبيق|موقع|مشروع|كود|سكربت|دالة|دوال|كلاس|واجهة|شاشة|ملف|مستودع|ريبو|" +
            "apk|android|kotlin|java|python|javascript|typescript|react|flutter|gradle|github|غيت ?هاب|جيت ?هاب|" +
            "\\.kt\\b|\\.java\\b|\\.py\\b|\\.js\\b|\\.ts\\b|\\.tsx\\b|```)"
    )

    private val ACCESS_TARGET = Regex(
        "(ملف|ملفات|مستودع|مستودعات|ريبو|إنترنت|انترنت|رابط|روابط|موقع|ويب|github|api|جهازي|ملفاتي|مساحة العمل|workspace)"
    )
    private val ACCESS_ACTION = Regex(
        "(وصول|أصل|اوصل|ادخل|دخول|افتح|فتح|اقرأ|قراءة|عدل|تعديل|عدّل|تعديلها|فحص|حلل|تنفيذ|نفذ|جلب|تحميل|رفع|كتابة)"
    )

    fun looksLikeCodingRequest(text: String, kind: TaskKind): Boolean {
        if (UserIntent.isCapabilityQuestion(text)) return false
        if (kind == TaskKind.DEV) return true
        val normalized = TextNorm.forMatch(text)
        if (normalized.contains("```")) return true
        if (CODE_ACTION.containsMatchIn(normalized) && CODE_TARGET.containsMatchIn(normalized)) return true
        // طلبات الوصول للأدوات (ملفات/مستودعات/مواقع) في وضع غير برمجي يجب أن تعرض الترقية.
        return ACCESS_TARGET.containsMatchIn(normalized) && ACCESS_ACTION.containsMatchIn(normalized)
    }

    fun promotionOffer(mode: ChatMode): String =
        "هذا طلب برمجي تنفيذي، والمحادثة الحالية في وضع «عام» بلا أدوات ملفات أو صدفة أو Git. " +
            "انتقل إلى وضع «المطوّر» ليُنفَّذ في بيئة التطوير ولا يتلوث سياق الدردشة العامة."
}

/** يكشف طلبات البناء/التطوير الصريحة (فعل تنفيذ + موضوع برمجي) ليعمل الوكيل بأدواته حتى في «عام». */
object DevTask {
    private val VERB = Regex(
        """(?<![\p{L}])(اعمل|اعملي|اصنع|أضف|اضف|ضيف|طوّر|طور|برمج|ابنِ|ابن|ابني|صمم|صمّم|أنشئ|انشئ|حسّن|حسن|عدّل|عدل|أصلح|اصلح|ركّب|ركب|ترجم|حوّل|حول|اكتب|نفّذ|نفذ|شغّل|شغل|ثبّت|ثبت|ارفع|ادفع|build|make|create|add|implement|develop|fix|write|generate)(?![\p{L}])""",
        RegexOption.IGNORE_CASE
    )
    private val TOPIC = Regex(
        """(وحدة|وحده|ميزة|ميزه|تطبيق|مشروع|كود|سكربت|سكريبت|برنامج|مكتبة|إضافة|اضافة|بوت|ماجيسك|magisk|module|feature|app|apk|script|code|plugin|library|gradle|kotlin|python|\.kt|\.py|\.js|api|واجهة|دالة|class|function|github|غيت\s?هاب|جيت\s?هاب|غيت\s?هب|جيت\s?هب|مستودع|ريبو)""",
        RegexOption.IGNORE_CASE
    )
    // LION-ROUTE-FIX-1: حرس الوسائط والاستخدام اليومي — طلب تشغيل/تذكير/رسالة لا يدخل
    // دورة التطوير (استنساخ ← فرع ← PR) حتى لو صادف فعلاً مشابهاً، وهذا يفصل صلاحيات
    // «الدردشة العامة» عن «المطوّر» ميكانيكياً وليس بالموافقة النموذجية فقط.
    private val NOT_DEV = Regex(
        """(أغنيه|اغنيه|اغنية|فيديو|فيلم|صوره|صورة|استمع|جرّب|بثّ|تذكير|مذكره|مذكرة|اتصل|مكالمه|مكالمة|وانيت|واتساب|تليجرام)""",
        RegexOption.IGNORE_CASE
    )
    fun matches(text: String): Boolean =
        text.length > 3 && !NOT_DEV.containsMatchIn(text) && VERB.containsMatchIn(text) && TOPIC.containsMatchIn(text)
}
