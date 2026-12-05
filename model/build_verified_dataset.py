#!/usr/bin/env python3
"""يبني بيانات تدريب Lion-1 نظيفة وموثَّقة من عدة مصادر، ويرفض كل ما لم يُفحص.

المصادر (كلها اختيارية عدا --base):
  --teacher  lion-training/teacher.jsonl   إجابات المزودات القوية التي حفظها التطبيق (مع علم verified)
  --learned  lion_learn.json               معارف Lion-1 المتعلَّمة (q/a)
  --extra    ملفات jsonl أخرى (ناتج distill*.py): messages أو {q,a} أو {prompt,response}
  --base     data/train.jsonl              العيّنة البذرية الحالية (تُحفظ كما هي)

المرشحات: أسرار/بريد/هاتف/أسماء مزودين/اعتذار/أخطاء، طول معقول، إزالة التكرار (السؤال + بصمة الجواب)،
وفحص كل كتلة كود: python→ast، json→json.loads، js→node --check (إن وُجد)، sh→bash -n،
واللغات غير القابلة للفحص تمر بفحص توازن الأقواس فقط ولا تُحسب «موثَّقة».
يُرفض أي مثال فيه كتلة كود فاشلة. ويوازن المهام حتى لا تطغى واحدة.

الاستخدام:
  python model/build_verified_dataset.py --teacher lion-training/teacher.jsonl \
      --learned lion_learn.json --extra data/distilled.jsonl --out data/train.jsonl --val data/val.jsonl
"""
import argparse
import ast
import hashlib
import json
import random
import re
import shutil
import subprocess
import sys
import tempfile
from collections import Counter, defaultdict

SECRET = re.compile(r"(ghp_|gho_|github_pat_|sk-[A-Za-z0-9]|AIza[0-9A-Za-z_-]{10}|xox[bp]-|AKIA[0-9A-Z]{8}|-----BEGIN [A-Z ]*PRIVATE KEY)")
CONTACT = re.compile(r"[\w.+-]+@[\w-]+\.[\w.]+|\+?\d[\d\s-]{8,}\d")
PROVIDERS = re.compile(r"(chatgpt|openai|gpt-?\d|gemini|claude|anthropic|deepseek|qwen|mistral|copilot|llama|grok|perplexity|kimi|groq|openrouter)", re.I)
REFUSAL = re.compile(r"^\s*(عذراً|عذرا|آسف|اسف|لا أستطيع|لا استطيع|لا يمكنني|sorry|i can't|i cannot)", re.I)
FENCE = re.compile(r"```([A-Za-z0-9+#_-]*)[ \t]*\r?\n(.*?)```", re.S)
SYSTEM = "أنت «أسد» (Lion-1)، مساعد ذكاء اصطناعي عربي متعدد المهام من Star Syria."
HAS_NODE = shutil.which("node") is not None
HAS_BASH = shutil.which("bash") is not None


def balanced(code: str) -> bool:
    pairs = {")": "(", "]": "[", "}": "{"}
    stack = []
    in_str = None
    prev = ""
    for ch in code:
        if in_str:
            if ch == in_str and prev != "\\":
                in_str = None
        elif ch in "\"'`":
            in_str = ch
        elif ch in "([{":
            stack.append(ch)
        elif ch in pairs:
            if not stack or stack.pop() != pairs[ch]:
                return False
        prev = ch
    return not stack


def run_check(cmd, code, suffix):
    with tempfile.NamedTemporaryFile("w", suffix=suffix, delete=False, encoding="utf-8") as f:
        f.write(code)
        path = f.name
    try:
        return subprocess.run(cmd + [path], capture_output=True, timeout=20).returncode == 0
    except Exception:
        return False


def check_block(lang: str, code: str):
    """(ok, verified): verified=True فقط إذا فُحصت بأداة حقيقية."""
    lang = lang.lower()
    if lang in ("python", "py", "python3"):
        try:
            ast.parse(code)
            return True, True
        except SyntaxError:
            return False, False
    if lang == "json":
        try:
            json.loads(code)
            return True, True
        except ValueError:
            return False, False
    if lang in ("js", "javascript", "node", "mjs") and HAS_NODE:
        ok = run_check(["node", "--check"], code, ".js")
        return ok, ok
    if lang in ("sh", "bash", "shell") and HAS_BASH:
        ok = run_check(["bash", "-n"], code, ".sh")
        return ok, ok
    return balanced(code), False


def norm(s: str) -> str:
    return re.sub(r"\s+", " ", re.sub(r"[\u064B-\u065F\u0670\u0640]", "", s.lower())).strip()


def to_record(obj):
    """يوحّد الصيغ المختلفة إلى (q, a, task, verified_flag)."""
    if "messages" in obj:
        msgs = obj["messages"]
        q = next((m["content"] for m in reversed(msgs) if m.get("role") == "user"), "")
        a = next((m["content"] for m in reversed(msgs) if m.get("role") == "assistant"), "")
        return q, a, obj.get("task", ""), obj.get("verified")
    q = obj.get("q") or obj.get("prompt") or obj.get("question") or ""
    a = obj.get("a") or obj.get("response") or obj.get("answer") or ""
    return q, a, obj.get("task", ""), obj.get("verified")


def load_jsonl(path):
    out = []
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                try:
                    out.append(json.loads(line))
                except ValueError:
                    pass
    return out


def guess_task(q: str, a: str) -> str:
    t = q.lower()
    if "```" in a or any(k in t for k in ("كود", "برمج", "function", "python", "kotlin", "error", "خطأ")):
        return "code"
    if any(k in t for k in ("ترجم", "translate")):
        return "translate"
    if any(k in t for k in ("لخص", "summar")):
        return "summary"
    if any(k in t for k in ("حلل", "قارن", "analy", "لماذا")):
        return "reason"
    return "general"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="model/data/train.jsonl")
    ap.add_argument("--teacher")
    ap.add_argument("--learned")
    ap.add_argument("--extra", nargs="*", default=[])
    ap.add_argument("--out", default="model/data/train.jsonl")
    ap.add_argument("--val", default="model/data/val.jsonl")
    ap.add_argument("--min-len", type=int, default=80)
    ap.add_argument("--max-len", type=int, default=6000)
    ap.add_argument("--max-task-share", type=float, default=0.45)
    ap.add_argument("--allow-unverified-code", action="store_true",
                    help="يسمح بكود لغات لا تُفحص هنا (يمر فحص الأقواس فقط). الافتراضي: يُقبل مع تسجيله غير موثَّق.")
    args = ap.parse_args()

    seeds = load_jsonl(args.base) if args.base else []
    items = []  # (q, a, task, source, trusted_verified)
    for o in seeds:
        q, a, t, _ = to_record(o)
        items.append((q, a, t or guess_task(q, a), "seed", True, o))
    if args.teacher:
        for o in load_jsonl(args.teacher):
            q, a, t, v = to_record(o)
            items.append((q, a, t or guess_task(q, a), "teacher", bool(v), None))
    if args.learned:
        for o in json.load(open(args.learned, encoding="utf-8")):
            items.append((o.get("q", ""), o.get("a", ""), guess_task(o.get("q", ""), o.get("a", "")), "learned", False, None))
    for path in args.extra:
        for o in load_jsonl(path):
            q, a, t, v = to_record(o)
            items.append((q, a, t or guess_task(q, a), "extra", bool(v), None))

    rejected = Counter()
    seen_q, seen_a = set(), set()
    kept = []
    for q, a, task, src, trusted, raw in items:
        q, a = (q or "").strip(), (a or "").strip()
        if src == "seed" and raw is not None:
            kept.append((task, src, True, raw))  # العيّنة البذرية محفوظة كما هي
            seen_q.add(norm(q))
            seen_a.add(hashlib.sha1(norm(a)[:200].encode()).hexdigest())
            continue
        if len(q) < 8:
            rejected["سؤال قصير"] += 1; continue
        if not (args.min_len <= len(a) <= args.max_len):
            rejected["طول الجواب"] += 1; continue
        blob = q + " " + a
        if SECRET.search(blob) or CONTACT.search(blob):
            rejected["سر/بيانات شخصية"] += 1; continue
        if PROVIDERS.search(a):
            rejected["اسم مزود"] += 1; continue
        if REFUSAL.search(a) or "⚠️" in a or a.startswith("❌"):
            rejected["اعتذار/خطأ"] += 1; continue
        blocks = FENCE.findall(a)
        verified = bool(blocks)
        bad = False
        for lang, code in blocks:
            ok, real = check_block(lang, code)
            if not ok:
                bad = True
                break
            verified = verified and real
        if bad:
            rejected["كود فاشل"] += 1; continue
        if blocks and not verified and not trusted and not args.allow_unverified_code:
            # كود لم يُفحص بأداة حقيقية ولم يُوثَّقه التطبيق: لا نعلّمه للنموذج.
            rejected["كود غير موثَّق"] += 1; continue
        nq = norm(q)
        ha = hashlib.sha1(norm(a)[:200].encode()).hexdigest()
        if nq in seen_q or ha in seen_a:
            rejected["مكرر"] += 1; continue
        seen_q.add(nq); seen_a.add(ha)
        rec = {"messages": [
            {"role": "system", "content": SYSTEM},
            {"role": "user", "content": q},
            {"role": "assistant", "content": a},
        ]}
        kept.append((task, src, bool(blocks) and verified, rec))

    # موازنة المهام: لا تتجاوز مهمة واحدة حصة محددة (البذرية لا تُقصّ).
    by_task = defaultdict(list)
    for k in kept:
        by_task[k[0]].append(k)
    total = len(kept)
    cap = max(50, int(total * args.max_task_share))
    random.seed(7)
    final = []
    for task, group in by_task.items():
        seeds_g = [g for g in group if g[1] == "seed"]
        rest = [g for g in group if g[1] != "seed"]
        random.shuffle(rest)
        final += seeds_g + rest[: max(0, cap - len(seeds_g))]

    train, val = [], []
    for task, src, ver, rec in final:
        key = hashlib.sha1(json.dumps(rec, ensure_ascii=False).encode()).hexdigest()
        (val if int(key[:4], 16) % 20 == 0 else train).append(rec)

    with open(args.out, "w", encoding="utf-8") as f:
        for r in train:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")
    with open(args.val, "w", encoding="utf-8") as f:
        for r in val:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")

    print(f"train={len(train)} val={len(val)} (من {len(items)} مدخلاً)", file=sys.stderr)
    print("مرفوض:", dict(rejected), file=sys.stderr)
    print("حسب المهمة:", {t: len(g) for t, g in by_task.items()}, file=sys.stderr)
    print("حسب المصدر:", dict(Counter(k[1] for k in final)), file=sys.stderr)
    print("كود موثَّق بأداة حقيقية:", sum(1 for k in final if k[2]), file=sys.stderr)
    if len(train) < 1500:
        print("⚠️ العدد أقل من ~1500 مثال: يكفي لتثبيت الأسلوب وصيغة الأدوات فقط. وسّع عبر distill*.py "
              "وإجابات المعلّم المتراكمة من الاستعمال اليومي.", file=sys.stderr)


if __name__ == "__main__":
    main()
