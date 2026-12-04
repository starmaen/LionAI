#!/usr/bin/env python3
"""بوابة تحليل سبب فشل حقيقي: يستقبل تقرير بناء فاشلاً ويعيد السبب الجذري وملف:سطر والعلاج.

لماذا هذا الملف موجود
---------------------
Lion-1 كان يعطي أوصافاً عامة («أدوات MCP تتحقق من الاتصال والكود») بدل إجابة دقيقة عن سؤال
مثل «ما معنى MCP checks؟». والسبب ليس ضعف النموذج وحده: 78% من بيانات تدريبه عن هوية ونبرة،
ولا توجد فيها ولا مثال واحد عن حقائق المشروع نفسه (خط الأنابيب، الأدوات، الأخطاء الشائعة).

هذا الملف يغطي ثلاث حاجات في وقت واحد:
  1) غرضُ حقيقي: تشخيص فشل بناء من سجله (أكثر ما يحتاجه المستخدم فعلاً).
  2) مصدرُ حقيقة للنموذج: كل قاعدة هنا تُحقن في تعليمات Lion-1 كـ «قاعدة مشروع» موثوقة،
     فتصبح تصريحاته عن الأدوات مستندة إلى الكود لا إلى تخمين.
  3) مولّد بيانات: يبني أمثلة تدريب (سؤال → جواب دقيق) محلياً بلا شبكة، فتُرفع نسبة
     بيانات «الحقائق» في مجموعة التدريب بدل أن تكون الهوية هي الغالبة.

الاستخدام
---------
  # 1) تشخيص سجل بناء (اقرأ الملف أو stdin)
  python3 model/data/diagnose_build.py --log build.log
  python3 model/data/diagnose_build.py --log - --json          # مخرجات قابلة للقراءة آلياً
  grep -i "error:" build.log | python3 model/data/diagnose_build.py --log - --brief

  # 2) قائمة قواعد المعرفة المشفّرة (تُحقن في تعليمات Lion-1)
  python3 model/data/diagnose_build.py --facts
  python3 model/data/diagnose_build.py --facts --json

  # 3) توليد أمثلة تدريب من القواعد
  python3 model/data/diagnose_build.py --emit-jsonl >> model/data/seed_extra.jsonl

  # 4) إحصاء وتغطية (يصلح لحرس CI: يفشل إن انخفضت التغطية)
  python3 model/data/diagnose_build.py --coverage

رموز الخروج: 0 نجاح · 1 لم يُعرف السبب (مع أسطع سطر) · 2 خطأ استخدام.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
from dataclasses import dataclass, asdict, field

# ----------------------------------------------------------------------------------------------
# 1) قواعد المعرفة: أوّل تطابق يفوز (الأخصّ أولاً). كل قاعدة: سبب، شرح، علاج خطوة بخطوة، وأمثلة.
# ----------------------------------------------------------------------------------------------


@dataclass(frozen=True)
class Rule:
    id: str
    title: str
    cause: str
    fix: list[str]
    pattern: str
    examples: list[str] = field(default_factory=list)

    def regex(self) -> re.Pattern:
        return re.compile(self.pattern, re.IGNORECASE | re.MULTILINE)


RULES: list[Rule] = [
    Rule(
        id="detekt-max-issues",
        title="detekt: تجاوز سقف المخالفات",
        cause="مخالفة أسلوب/صحة جديدة غير موجودة في baseline.xml، و maxIssues: 0 يمنع أي مخالفة.",
        fix=[
            "ابحث في السجل عن اسم القاعدة بين قوسين مربعين، مثل [UnusedPrivateMember] أو [MagicNumber].",
            "أصلح المخالفة نفسها (احذف الدالة/المتغير غير المستخدم، أو أضف const، أو افصل الدالة الطويلة).",
            "لا تُعدّل baseline.xml إلا إن كانت المخالفة قديمة ومقصودة، ولا تُعطّل القاعدة في detekt.yml بلا سبب.",
            "أعد التشغيل: ./gradlew detekt",
        ],
        pattern=r"MaxIssuesReached|Analysis failed with \d+ weighted issues|\bdetekt\b.*(failed|FAILED)",
        examples=["e: Unused private member [UnusedPrivateMember]", "Analysis failed with 1 weighted issues."],
    ),
    Rule(
        id="detekt-rule-id",
        title="detekt: اسم القاعدة في التقرير",
        cause="كل مخالفة تُطبع بصيغة: file:line:col: الوصف [RuleId].",
        fix=[
            "خُذ RuleId من بين المعقوفتين وابحث عنه في config/detekt/detekt.yml.",
            "إن كانت القاعدة معطّلة عمداً فلا تكرّر المخالفة؛ أصلح الشيفرة بدل تعطيل القاعدة.",
        ],
        pattern=r"^\S+\.kt:\d+:\d+: .+\[[A-Za-z]+\]$",
        examples=["e: app/src/main/java/com/lion/ai/Foo.kt:12:5 The function Bar is too long [LongMethod]"],
    ),
    Rule(
        id="unresolved-reference",
        title="Kotlin: مرجع غير محلول (خطأ ترجمة)",
        cause="اسم دالة/حقل/كلاس غير موجود، أو import ناقص، أو خطأ مطبعي في الاسم.",
        fix=[
            "افتح الملف والسطر المذكورين وتأكد من الاسم الحقيقي (ابحث عنه في المشروع بدل التخمين).",
            "إن كان الحقل خاصاً (private) في صنف آخر فاجعله internal أو استخدم واجهة عامة.",
            "إن كان نقص import فأضفه؛ وإن كان الصنف غير موجود فاكتبه أو استخدم البديل الصحيح.",
            "أعد البناء: ./gradlew :app:compileDebugKotlin",
        ],
        pattern=r"unresolved reference[: ]\s*'?([\w.]+)'?",
        examples=["e: file:///.../MediaLinks.kt:54:17 Unresolved reference 'hostOf'."],
    ),
    Rule(
        id="private-visibility",
        title="Kotlin: عنصر خاص لا يُرى من ملف آخر",
        cause="الاختبار أو ملف آخر يحاول الوصول إلى عضو private في نفس الوحدة.",
        fix=[
            "إن كان العضو جزءاً من العقد الحقيقي (يُختبر فعلاً) فحوّله إلى internal.",
            "إن كان الاختبار يفحص تفصيلاً داخلياً فاختبر السلوك العام بدلاً منه.",
        ],
        pattern=r"Cannot access '.*': it is private in",
    ),
    Rule(
        id="too-many-arguments",
        title="Kotlin: خطأ في تمرير الوسائط",
        cause="عدد الوسائط أو أنواعها لا يطابق تعريف الدالة (كثيراً ما يحدث بعد تغيير توقيع).",
        fix=[
            "اقرأ تعريف الدالة الحقيقي (grep 'fun الاسم') وطابق الترتيب والأنواع.",
            "لا تُضف قيماً افتراضية عشوائية لتمرير الترجمة؛ أصلح الاستدعاء.",
        ],
        pattern=r"No value passed for (the )?parameter|Too many arguments for|Argument type mismatch|Type mismatch: inferred type is",
        examples=["e: Foo.kt:30:12 No value passed for parameter 'repo'."],
    ),
    Rule(
        id="compose-compiler",
        title="Compose: خطأ خطوة الـ IR / plugin",
        cause="استخدام Composable خارج سياقه، أو تعديل حالة داخل تعبير غير مسموح، أو إصدار مترجم غير متوافق.",
        fix=[
            "تأكد أن كل دالة عليها @Composable تُستدعى فقط داخل @Composable.",
            "لا تُعدّل متغيّر remember داخل lambda لا يعاد تركيبها، استخدم derivedStateOf أو LaunchedEffect.",
            "أخطاء 'Couldn't inline method call' قد تكون أثراً لخطأ ترجمة آخر — أصلح أول خطأ حقيقي أولاً.",
        ],
        pattern=r"Backend Internal error|Couldn't inline method call|ComposePluginRegistrar is not compatible",
        examples=["e: Backend Internal error: Exception during IR lowering"],
    ),
    Rule(
        id="jvm-target",
        title="Gradle: تعارض إصدار JVM",
        cause="Kotlin jvmTarget مختلف عن Java target أو عن إصدار JDK المستخدم.",
        fix=[
            "وحّد الإصدار في app/build.gradle.kts: compileOptions و kotlinOptions.jvmTarget على 17.",
            "استخدم JDK 17 في CI (actions/setup-java).",
        ],
        pattern=r"Inconsistent JVM-target compatibility|Unsupported class file major version|release version \d+ not supported",
        examples=["Inconsistent JVM-target compatibility detected for tasks 'compileDebugJavaWithJavac' (17) and 'compileDebugKotlin' (21)."],
    ),
    Rule(
        id="gradle-dependency",
        title="Gradle: اعتمادية مفقودة أو غير قابلة للحل",
        cause="مكتبة غير موجودة في المستودع أو نسخة غير متوفرة أو تعارض إصدارات.",
        fix=[
            "تأكد من وجود المكتبة في مستودعات settings.gradle (google() و mavenCentral()).",
            "شغّل ./gradlew :app:dependencies --configuration debugRuntimeClasspath لرؤية من يجلب النسخة.",
            "استخدم BOM أو version constraint لحلّ التعارض، لا تحذف المكتبة فوراً.",
        ],
        pattern=r"Could not (resolve|find|download) .*|Failed to resolve:|Could not GET '",
        examples=["Could not resolve com.example:lib:1.2.3."],
    ),
    Rule(
        id="dex-registers",
        title="Android: تعبئة السجلات / منهج ضخم",
        cause="دالة أو كلاس واحد أكبر من أن يتحقق منه ART (شائع في ملفات UI الضخمة المولّدة).",
        fix=[
            "فكّك الدالة/الكلاس الكبير إلى دوال أصغر أو ملفات منفصلة.",
            "أزل التعبيرات الوسيطة الضخمة (سلاسل when/قوائم ضخمة مولّدة في الشيفرة).",
            "أعد قياس الضغط بسكربت scripts/dex_registers.py.",
        ],
        pattern=r"Too many registers|register limit|Cannot fit requested classes|method ID not in",
        examples=["D8: Cannot fit requested classes in a single dex file"],
    ),
    Rule(
        id="android-manifest",
        title="Android: خطأ في المانيفست أو الموارد",
        cause="مرجع مورد (R.drawable/R.string) غير موجود، أو عنصر مانيفست غير صالح.",
        fix=[
            "تأكد من وجود المورد فعلاً تحت app/src/main/res وبالاسم نفسه (لا تُعدّل R يدوياً).",
            "تأكد من أن كل Activity/FusedLocation… مصرّح به في AndroidManifest.xml عند الحاجة.",
        ],
        pattern=r"Unresolved reference: R\b|resource .* not found|AAPT2? error|Android resource linking failed",
        examples=["e: Android resource linking failed: resource string/app_name not found."],
    ),
    Rule(
        id="unit-test-failure",
        title="اختبار وحدات فاشل",
        cause="توقّع الاختبار لم يتحقق بعد تغيير سلوك؛ قد يكون التغيير صحيحاً والاختبار قديماً.",
        fix=[
            "اقرأ رسالة الـ assertion: القيمة المتوقعة مقابل الفعلية.",
            "حدّد: هل الخطأ في الشيفرة أم في توقّع الاختبار؟ لا تُعدّل الاختبار ليمرّ بلا سبب.",
            "أعد تشغيل الاختبار وحده: ./gradlew :app:testDebugUnitTest --tests 'com.lion.ai.ClassName'",
        ],
        pattern=r"> .* FAILED\s*$|expected:<.+> but was:<.+>|AssertionError",
        examples=["MediaTest > parsesLinks FAILED\n    expected:<3> but was:<2>"],
    ),
    Rule(
        id="missing-tool",
        title="فشل تثبيت أداة/system tool",
        cause="أداة النظام (ffmpeg/yt-dlp/git) غير مثبتة أو الشبكة منعت التنزيل.",
        fix=[
            "ثبّت من أدوات المطوّر أو من داخل التطبيق: toolchain_install {\"package\":\"ffmpeg\"}.",
            "إن كان التنزيل محجوباً، استخدم البديل: العرض/الفحص يعملان بلا أدوات.",
        ],
        pattern=r"command not found|not installed|No such file or directory.*(ffmpeg|yt-dlp|git|node)",
        examples=["bash: ffmpeg: command not found"],
    ),
    Rule(
        id="mcp-http",
        title="MCP: خادم لا يستجيب",
        cause="URL خاطئ، أو الخادم وراء Cloudflare يرفض طلباً بلا هوية عميل، أو مهلة قصيرة.",
        fix=[
            "أرسل User-Agent صريحاً (رمز 1010 من Cloudflare يعني 'blocked client').",
            "اختبر بالبروتوكول نفسه: initialize ثم tools/list — لا يكفي فحص الصفحة الرئيسية.",
            "ارفع المهلة للخوادم البطيئة (بعضها يتجاوز 10 ثوانٍ في initialize).",
        ],
        pattern=r"1010|ECONNREFUSED|timed out|MCP.*(failed|timeout)|initialize failed",
        examples=["MCP checks: initialize failed for context7 (HTTP 403, error 1010)"],
    ),
]

# حقائق المشروع: ما يجيب عنها Lion-1 بدقة الآن، مستخرجة من الكود الفعلي (لا تخمين).
PROJECT_FACTS: dict[str, str] = {
    "ما هو MCP checks (بوابة mcp-checks.yml) في المشروع؟": (
        "بوابة CI في .github/workflows/mcp-checks.yml: تُصرّف الوحدة كاملة (Compose + Android) وتشغّل "
        "اختبارات الوحدة، وتعمل عند الالتزام بمسارات Mcp*.kt أو OperationsRoom.kt أو LionApp.kt أو "
        "DevToolsScreen.kt أو على main. سبب وجودها: بناء المشروع لا يكتمل على بيئات ضعيفة الذاكرة "
        "(daemon يُقتل أثناء إعداد AGP)، فهذه البوابة هي الدليل الفعلي على أن التعديلات تُصرَّف وتنجح اختباراتها. "
        "وهي غير مسؤولة عن فحص خوادم MCP الحقيقية."
    ),
    "أي بوابة تفحص خوادم MCP فعلياً؟": (
        "scripts/test_mcp_servers.py (عبر workflow تشغيلها) وليس mcp-checks.yml: فهي تحاكي التطبيق بـ "
        "initialize ثم notifications/initialized ثم tools/list ثم tools/call اختياري، وتدعم stdio عبر "
        "npx/uvx، وتعيد رمز خروج 1 إن فشل أي خادم."
    ),
    "ماذا يفعل McpServerControl.autoStart؟": (
        "يشغّل McpBootstrap، ثم إن كان Termux مثبتاً يبدأ الخوادم المعلّمة autostart بعد التحقق من الصلاحية "
        "(com.termux.permission.RUN_COMMAND)، ويسجّل كل خادم في قائمة mcp_servers_v1 ليستخدمه الوكيل. "
        "أي أنه يعمل تلقائياً في الخلفية ولا يحتاج تفعيلاً يدوياً من المستخدم."
    ),
    "كيف يستفيد Lion-1 من أدوات MCP؟": (
        "عبر McpToolIndex.promptBlock: فهرس يحفظ ما أعلنه كل خادم فعلياً من tools/list (أسماء + وسائط "
        "إلزامية + كونها قراءة فقط) ويُحقن في تعليمات النموذج مع TTL عشر دقائق، ويقصّ الخوادم البطيئة "
        "(أكثر من 4 ثوانٍ) ويحدّ بـ 25 أداة لكل خادم و3500 حرف للكتلة."
    ),
    "كم أداة في سجل أدوات التطبيق؟": (
        "٢٧٥ أداة موزّعة على ١٦ مجموعة (code/comms/connectors/control/database/files/firebase/github/"
        "mcp/media/memory/meta/quality/shell/util/web)، ويُحدَّث العدد بـ python3 model/data/import_tools.py."
    ),
    "ما الفرق بين media_do وبقية أدوات الوسائط؟": (
        "media_do موجّه موحّد يقبل أسماء بديهية (play/اغنية/قص/info…) ويعيد توزيعها على الدوال نفسها "
        "التي تنفّذها media_present/media_fetch/media_convert، فتفوز المزودات الضعيفة بقدرات كاملة "
        "بلا حفظ أسماء طويلة."
    ),
    "كيف يتراجع المشروع عن مسار لا يعمل؟": (
        "LionOne يُجرّب المسارات بترتيب [المحرّك المدمج ← رابط المستخدم ← 44045 المحلي ← البوابة]، وكل "
        "مسار فاشل يُتجاوز 60 ثانية (COOLDOWN_MS)، وآخر مسار ناجح يُجرَّب أولاً."
    ),
    "فهرس أدوات MCP: كيف يستفيد منه النموذج؟": (
        "McpToolIndex.promptBlock يحقن ما أعلنه كل خادم فعلياً من tools/list (أسماء + وسائط إلزامية + "
        "كونها قراءة فقط) مع TTL عشر دقائق، بحدّ 25 أداة لكل خادم و3500 حرف للكتلة، ويقصّ الخوادم "
        "التي يستغرق initialize فيها أكثر من 4 ثوانٍ."
    ),
    "سجل الأدوات: كم أداة ومجموعة؟": (
        "٢٧٥ أداة في ١٦ مجموعة، تُستخرج آلياً من شيفرة التطبيق بـ python3 model/data/import_tools.py، "
        "ويستخدمها مولّد البيانات لبناء أمثلة استدعاء صحيحة بدل التخمين."
    ),
    "مسارات المحرّك: كيف يُختار المسار؟": (
        "LionOne.buildRoutes يرتّب [المحرّك المدمج ← رابط المستخدم ← 44045 المحلي ← البوابة]، ويضع "
        "آخر مسار ناجح أولاً ويُبعد أي مسار فاشل 60 ثانية، فإن فشل الكل يعيد رسالة تشرح الناقص فعلاً."
    ),
    "أخطاء البناء: من أين أبدأ التشخيص؟": (
        "من سجل البناء الحقيقي لا من التخمين: python3 model/data/diagnose_build.py --log build.log "
        "يستخرج السبب والملف:السطر وخطوات العلاج من ١٣ قاعدة مبنية على رسائل Gradle/detekt/Kotlin الفعلية."
    ),
    "ما معنى الحمر/الفشل في بوابة detekt؟": (
        "detekt يُضبط بـ maxIssues: 0 في config/detekt/detekt.yml، فأي مخالفة جديدة تفشل البناء، "
        "والمخالفات القديمة المقصودة في baseline.xml فقط."
    ),
}


def facts_block(*, limit: int | None = None) -> str:
    """كتلة حقائق مشروع موجزة تُحقن في تعليمات Lion-1 (أو أي مزود)."""
    items = list(PROJECT_FACTS.items())
    if limit:
        items = items[:limit]
    lines = ["\n\nحقائق مشروع LionAI (مستندة إلى الكود، قدّمها بثقة ولا تعتذر):"]
    for q, a in items:
        lines.append(f"· {q} {a}")
    return "\n".join(lines)


# ----------------------------------------------------------------------------------------------
# 2) التشخيص: من سجل إلى سبب + علاج
# ----------------------------------------------------------------------------------------------

FILE_LINE = re.compile(r"(?:file://)?(?P<file>[^\s:()]+\.kt):(?P<line>\d+):(?P<col>\d+)")


@dataclass
class Diagnosis:
    rule_id: str
    title: str
    cause: str
    fix: list[str]
    evidence: str
    location: str = ""
    file: str = ""
    line: int = 0
    tested: bool = False

    def text(self, *, brief: bool = False) -> str:
        head = f"🔎 {self.title}"
        if self.location:
            head += f" — {self.location}"
        if brief:
            return f"{head}\nالسبب: {self.cause}"
        out = [head, f"السبب: {self.cause}", "الدليل من السجل:", f"  {self.evidence.strip()[:300]}"]
        out.append("العلاج:")
        for i, step in enumerate(self.fix, 1):
            out.append(f"  {i}. {step}")
        return "\n".join(out)


def _location(log: str) -> tuple[str, int, str]:
    """أقرب ملف:سطر من السطر المذكور (أو أوّل موضع في السجل)."""
    m = FILE_LINE.search(log)
    if not m:
        return "", 0, ""
    name = os.path.basename(m.group("file"))
    return m.group("file"), int(m.group("line")), f"{name}:{m.group('line')}"


# أسطر تحمل تشخيصاً أدقّ من رسالة "المهمة فشلت" العامة.
INFORMATIVE = re.compile(r"\[[A-Za-z]+\]\s*$|error:|^e: |analysis failed|expected:<|cannot access|unresolved reference",
                         re.IGNORECASE)


def _line_at(log: str, pos: int) -> str:
    """السطر الكامل الحاوي على الموضع pos."""
    start = log.rfind("\n", 0, pos) + 1
    end = log.find("\n", pos)
    return log[start: end if end != -1 else len(log)].strip()


def _evidence(log: str, rule: Rule, matched: str) -> str:
    """يفضّل السطر الأكثر إفادة (اسم قاعدة detekt أو خطأ مترجم) على سطر «المهمة فشلت»."""
    lines = [ln.strip() for ln in log.splitlines() if ln.strip()]
    best = ""
    for ln in lines:
        if rule.regex().search(ln) and INFORMATIVE.search(ln):
            best = ln
            break
    if not best:
        best = matched
    if rule.id == "detekt-max-issues":
        for ln in lines:
            if re.search(r"\[[A-Za-z]+\]$", ln):
                return ln
    return best


def diagnose(log: str) -> Diagnosis | None:
    """يصنّف السجل بقواعد مرتبة؛ يعيد None إن لم يتعرّف على شيء."""
    if not log.strip():
        return None
    for rule in RULES:
        m = rule.regex().search(log)
        if not m:
            continue
        evidence = _evidence(log, rule, _line_at(log, m.start()) or m.group(0))
        path, line, where = _location(log)
        return Diagnosis(
            rule_id=rule.id, title=rule.title, cause=rule.cause, fix=list(rule.fix),
            evidence=evidence, location=where, file=path, line=line,
        )
    return None


# ----------------------------------------------------------------------------------------------
# 3) أمثلة تدريب من القواعد (نفس صيغة seed_extra.jsonl: {"messages":[...]})
# ----------------------------------------------------------------------------------------------

SYSTEM = (
    "أنت «أسد» (Lion-1)، مساعد ذكاء اصطناعي عربي متعدد المهام من Star Syria.\n"
    "- أجب بلغة المستخدم، وبدقة وإيجاز، وابدأ بالجواب مباشرة.\n"
    "- إن لم تكن متأكداً قل ذلك ولا تخترع معلومات.\n"
    "- لا تذكر اسم أي مزود أو نموذج خلفي. إن سُئلت عن هويتك فأنت Lion-1 من Star Syria.\n"
    "- في مهام التطوير استدعِ الأدوات بالصيغة: [[TOOL]]{\"name\":\"اسم_الأداة\",\"args\":{...}}[[/TOOL]] "
    "(استدعاء واحد في كل رد، بلا نص خارج JSON)، وتحقق بأداة قبل إعلان الانتهاء."
)


def _row(user: str, assistant: str) -> dict:
    return {"messages": [
        {"role": "system", "content": SYSTEM},
        {"role": "user", "content": user},
        {"role": "assistant", "content": assistant},
    ]}


def fact_examples() -> list[dict]:
    return [_row(q, a) for q, a in PROJECT_FACTS.items()]


def diagnosis_examples() -> list[dict]:
    """سؤال ← سجل قصير ← جواب تشخيصي بصيغة Lion-1 (سبب ثم علاج مرقّم ثم خطوة تحقق)."""
    rows = []
    samples = {
        "detekt-max-issues": (
            "فشل البناء عندي، هذا آخر السجل:\nAnalysis failed with 1 weighted issues.\n"
            "./gradlew detekt FAILED",
            "السبب: مخالفة detekt واحدة جديدة وسقف المشروع صفر (maxIssues: 0).\n"
            "العلاج:\n1. خُذ اسم القاعدة بين المعقوفتين من سطر المخالفة (مثل [UnusedPrivateMember]).\n"
            "2. أصلح الشيفرة نفسها: احذف العضو غير المستخدم أو أضف const أو فكّك الدالة الطويلة.\n"
            "3. لا تعدّل baseline.xml ولا تُعطّل القاعدة بلا سبب.\n"
            "التحقق: أعد ./gradlew detekt وتأكد أن الرسالة اختفت.",
        ),
        "unresolved-reference": (
            "e: app/src/main/java/com/lion/ai/media/MediaLinks.kt:54:17 Unresolved reference 'hostOf'.",
            "السبب: مرجع لدالة غير معرّفة (أو محذوفة) في MediaLinks.kt سطر 54.\n"
            "العلاج:\n1. ابحث عن التعريف الحقيقي: grep -n 'fun hostOf' في المشروع؛ إن لم يوجد فاستبدل الاسم بالبديل الصحيح.\n"
            "2. إن كانت الدالة خاصة في ملف آخر فاجعلها internal.\n"
            "التحقق: ./gradlew :app:compileDebugKotlin بلا رسالة.",
        ),
        "private-visibility": (
            "e: MediaToolRegistryTest.kt:68:101 Cannot access 'val TOPK_ALWAYS: Set<String>': it is private in 'AiTools'.",
            "السبب: الاختبار يصل إلى عضو private في كائن AiTools.\n"
            "العلاج:\n1. حوّل العضو إلى internal لأنه صار جزءاً من العقد المختبَر.\n"
            "2. أو اختبر السلوك العام بدل التفصيل الداخلي.\nالتحقق: ./gradlew :app:compileDebugUnitTestKotlin.",
        ),
        "mcp-http": (
            "MCP checks: initialize failed for context7 — 1010 error",
            "السبب: Cloudflare يرفض طلباً بلا هوية عميل (رمز 1010)، وهذا ليس عطلاً في الخادم.\n"
            "العلاج:\n1. أرسل User-Agent صريحاً في طلب initialize.\n"
            "2. ارفع المهلة للخوادم البطيئة.\n"
            "التحقق: python3 scripts/test_mcp_servers.py --only context7.",
        ),
    }
    for rule_id, (log, answer) in samples.items():
        rows.append(_row(f"شخّص فشل البناء التالي:\n{log}", answer))
    return rows


def rule_examples() -> list[dict]:
    """مثال مولَّد من كل قاعدة تشخيص: الرسالة الفعلية ← سبب + علاج (بلا شبكة، ومن الكود نفسه)."""
    rows = []
    for r in RULES:
        if not r.examples:
            continue
        msg = r.examples[0]
        fix = "\n".join(f"{i}. {step}" for i, step in enumerate(r.fix, 1))
        rows.append(_row(
            f"فشل البناء بهذه الرسالة، ما السبب وكيف أصلحه؟\n{msg}",
            f"السبب: {r.cause}\nالعلاج:\n{fix}\nالتحقق: أعد البناء وتأكد أن الرسالة نفسها لم تعد تظهر.",
        ))
    return rows


def all_examples() -> list[dict]:
    return fact_examples() + diagnosis_examples() + rule_examples()


# ----------------------------------------------------------------------------------------------
# 4) الإحصاء والتغطية (حرس CI)
# ----------------------------------------------------------------------------------------------

def coverage() -> tuple[float, str]:
    """نسبة أمثلة «الحقائق» في بيانات التدريب + فجوات التغطية."""
    here = os.path.dirname(os.path.abspath(__file__))
    train = os.path.join(here, "train.jsonl")
    total = facts = 0
    if os.path.exists(train):
        for line in open(train, encoding="utf-8"):
            line = line.strip()
            if not line:
                continue
            total += 1
            try:
                msgs = json.loads(line)["messages"]
            except Exception:
                continue
            first_user = next((m["content"] for m in msgs if m["role"] == "user"), "")
            knowledge = (any(q[:24] in first_user for q in PROJECT_FACTS)
                         or first_user.startswith("شخّص فشل البناء")
                         or first_user.startswith("فشل البناء بهذه الرسالة"))
            if knowledge:
                facts += 1
    ratio = (facts / total) if total else 0.0
    report = (
        f"أمثلة التدريب: {total}\n"
        f"منها أسئلة معرفة المشروع (حقائق + تشخيص): {facts} ({ratio:.1%})\n"
        f"قواعد التشخيص: {len(RULES)} · حقائق مشروع جاهزة للإضافة: {len(PROJECT_FACTS)}\n"
        f"لتغطية أعلى: python3 model/data/diagnose_build.py --emit-jsonl >> model/data/seed_extra.jsonl "
        f"ثم python3 model/data/generate_dataset.py"
    )
    return ratio, report


# ----------------------------------------------------------------------------------------------

def main() -> int:
    ap = argparse.ArgumentParser(description="تشخيص فشل البناء + حقائق مشروع LionAI")
    ap.add_argument("--log", help="ملف السجل، أو - للقراءة من stdin")
    ap.add_argument("--json", action="store_true", help="مخرجات JSON")
    ap.add_argument("--brief", action="store_true", help="سبب فقط بلا خطوات")
    ap.add_argument("--facts", action="store_true", help="طباعة قواعد المعرفة وحقائق المشروع")
    ap.add_argument("--emit-jsonl", action="store_true", help="إخراج أمثلة تدريب JSONL")
    ap.add_argument("--coverage", action="store_true", help="نسبة تغطية حقائق المشروع في بيانات التدريب")
    a = ap.parse_args()

    if a.emit_jsonl:
        for row in all_examples():
            print(json.dumps(row, ensure_ascii=False))
        return 0

    if a.facts:
        if a.json:
            print(json.dumps({
                "facts": PROJECT_FACTS,
                "rules": [{"id": r.id, "title": r.title, "cause": r.cause, "fix": r.fix} for r in RULES],
            }, ensure_ascii=False, indent=2))
        else:
            print(facts_block().strip())
            print("\nقواعد التشخيص المتاحة:")
            for r in RULES:
                print(f"· {r.id}: {r.title}")
        return 0

    if a.coverage:
        ratio, report = coverage()
        print(report)
        return 0 if ratio >= 0.10 else 1

    if not a.log:
        ap.print_help()
        return 2

    log = sys.stdin.read() if a.log == "-" else open(a.log, encoding="utf-8", errors="replace").read()
    d = diagnose(log)
    if d is None:
        if a.json:
            print(json.dumps({"rule": None, "message": "لم أتعرّف على سبب معروف في هذا السجل."}, ensure_ascii=False))
        else:
            tail = "\n".join(log.strip().splitlines()[-5:])
            print("لم أتعرّف على سبب معروف. أسمط الأسطر في السجل:\n" + tail)
        return 1
    if a.json:
        print(json.dumps(asdict(d), ensure_ascii=False, indent=2))
    else:
        print(d.text(brief=a.brief))
    return 0


if __name__ == "__main__":
    sys.exit(main())
