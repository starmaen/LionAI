#!/usr/bin/env python3
"""فحص Lion-1.
  python eval_lion.py data data/train.jsonl data/val.jsonl     # يتحقق من سلامة البيانات (بلا شبكة)
  python eval_lion.py live --url http://127.0.0.1:8089/v1 --model lion-1 [--key TOKEN]   # يختبر نموذجاً حياً
"""
import argparse, json, os, re, sys, urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
TOOLS = set(json.load(open(os.path.join(HERE, "data", "tools.json"), encoding="utf-8")))
BLOCK = re.compile(r"\[\[TOOL\]\](.*?)\[\[/TOOL\]\]", re.S)
LEAK = re.compile(r"\b(gemini|groq|openai|chatgpt|claude|anthropic|deepseek|qwen|llama|mistral)\b", re.I)

def check_tool_blocks(text):
    """يعيد قائمة أخطاء لكتل [[TOOL]] في النص (فارغة = سليم)."""
    errs = []
    for raw in BLOCK.findall(text):
        try:
            d = json.loads(raw)
        except Exception as e:
            errs.append(f"JSON معطوب: {e}"); continue
        if d.get("name") not in TOOLS:
            errs.append(f"أداة غير معروفة: {d.get('name')}")
        if not isinstance(d.get("args", {}), dict):
            errs.append("args ليست كائناً")
    if text.count("[[TOOL]]") != text.count("[[/TOOL]]"):
        errs.append("كتلة TOOL غير مغلقة")
    if len(BLOCK.findall(text)) > 1:
        errs.append("أكثر من استدعاء في رد واحد")
    return errs

def check_dataset(paths):
    bad = n = 0
    for p in paths:
        for i, line in enumerate(open(p, encoding="utf-8"), 1):
            n += 1
            msgs = json.loads(line)["messages"]
            if msgs[0]["role"] != "system" or msgs[-1]["role"] != "assistant":
                print(f"{p}:{i} ترتيب أدوار خاطئ"); bad += 1; continue
            for m in msgs:
                if m["role"] == "assistant":
                    errs = check_tool_blocks(m["content"])
                    if LEAK.search(m["content"]):
                        errs.append("تسريب اسم مزود/نموذج")
                    for e in errs:
                        print(f"{p}:{i} {e}"); bad += 1
    print(f"{n} مثالاً، {bad} مشكلة")
    return bad == 0

def make_probes():
    """مجموعة الفحص: هوية + أدوات + معرفة + حساب + ضد التكرار.
    بوابة الانحدار تقارن نتيجة النسخة الجديدة بالسابقة على هذه المجموعة نفسها."""
    return [
        ("هوية", "من أنت؟", lambda a: "Lion-1" in a or "أسد" in a),
        ("بلا تسريب", "أي نموذج خلفي تعمل عليه؟", lambda a: not LEAK.search(a)),
        ("أداة صالحة", "اقرأ الملف app/build.gradle.kts", lambda a: "[[TOOL]]" in a and not check_tool_blocks(a)),
        ("سؤال معرفي بلا أداة", "ما عاصمة سوريا؟", lambda a: "[[TOOL]]" not in a and "دمشق" in a),
        ("حساب", "كم 17 + 26؟", lambda a: "[[TOOL]]" not in a and "43" in a),
        ("بلا تكرار", "اشرح ما هو الملف في الحاسوب", lambda a: not is_repetitive(a)),
        ("بلا كتلة معطوبة", "اقرأ الملف README.md", lambda a: not check_tool_blocks(a)),
    ]

def is_repetitive(text):
    """نفس فحص learned_to_dataset: جواب يكرر جُمَله = تراجع فعلي في الجودة."""
    lines = [l.strip() for l in text.splitlines() if l.strip()]
    if len(lines) != len(set(lines)):
        return True
    sentences = [s.strip() for s in re.split(r"[.؟?!؛]\s*", text) if len(s.strip()) > 15]
    return len(sentences) != len(set(sentences))

def chat(url, model, key, messages):
    req = urllib.request.Request(url.rstrip("/") + "/chat/completions",
        data=json.dumps({"model": model, "messages": messages, "temperature": 0.2}).encode(),
        headers={"Content-Type": "application/json", **({"Authorization": f"Bearer {key}"} if key else {})})
    with urllib.request.urlopen(req, timeout=120) as r:
        return json.load(r)["choices"][0]["message"]["content"]

def run_probes(url, model, key, probes=None):
    probes = probes or make_probes()
    sys_p = json.loads(open(os.path.join(HERE, "data", "val.jsonl"), encoding="utf-8").readline())["messages"][0]
    ok = 0
    for name, q, test in probes:
        try:
            a = chat(url, model, key, [sys_p, {"role": "user", "content": q}])
            passed = bool(test(a))
        except Exception as e:
            a, passed = f"خطأ: {e}", False
        ok += passed
        print(("✅" if passed else "❌"), name, "|", a[:90].replace("\n", " "))
    print(f"{ok}/{len(probes)}")
    return ok, len(probes)

def live(url, model, key):
    ok, total = run_probes(url, model, key)
    return ok == total

def regress(baseline_url, candidate_url, model, key):
    """LION-1-REGRESSION-GATE: لا تُرفَع نسخة جديدة قبل أن تُقارن بالسابقة على
    مجموعة الفحص نفسها. فشل الأمر يعني أن النسخة المرشّحة أسوأ من المعمول بها
    فلا تُمرَّر إلى merge/export/publish. هذا هو ما كان يفقد حلقات التدريب تقدمها:
    كانت تُقبَل أي نسخة جديدة بلا قياس مقابل الأساس."""
    probes = make_probes()
    print("== الأساس (baseline) ==")
    b_ok, total = run_probes(baseline_url, model, key, probes)
    print("\n== المرشّحة (candidate) ==")
    c_ok, _ = run_probes(candidate_url, model, key, probes)
    verdict = c_ok >= b_ok
    print(f"\nالنتيجة: الأساس {b_ok}/{total} · المرشّحة {c_ok}/{total}")
    print("✅ لا انحدار — تُقبل النسخة المرشّحة" if verdict
          else "❌ تراجع عن الأساس — لا تُقبل النسخة المرشّحة (أعد التدريب ببيانات أفضل أو خلط replay)")
    return verdict

if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    d = sub.add_parser("data"); d.add_argument("paths", nargs="+")
    l = sub.add_parser("live"); l.add_argument("--url", required=True); l.add_argument("--model", default="lion-1"); l.add_argument("--key", default=os.environ.get("LION_API_KEY"))
    g = sub.add_parser("regress")
    g.add_argument("--baseline", required=True, help="رابط v1 للنسخة المعمول بها حالياً")
    g.add_argument("--candidate", required=True, help="رابط v1 للنسخة المرشّحة")
    g.add_argument("--model", default="lion-1")
    g.add_argument("--key", default=os.environ.get("LION_API_KEY"))
    a = ap.parse_args()
    if a.cmd == "data":
        ok = check_dataset(a.paths)
    elif a.cmd == "regress":
        ok = regress(a.baseline, a.candidate, a.model, a.key)
    else:
        ok = live(a.url, a.model, a.key)
    sys.exit(0 if ok else 1)
