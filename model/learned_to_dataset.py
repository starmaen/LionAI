#!/usr/bin/env python3
"""يحوّل معارف Lion-1 المتعلَّمة (lion_learn.json من التطبيق) إلى بيانات تدريب JSONL لـ train_lora.py.

الاستخدام:
    python model/learned_to_dataset.py lion_learn.json model/data/learned.jsonl [--min-len 120]
    python model/learned_to_dataset.py lion_learn.json model/data/train.jsonl --mix model/data/train_base.jsonl

الملف في الجهاز: <files>/lion_learn.json (انسخه إلى Termux أو مساحة العمل).
يُسقط أي زوج فيه سر أو بريد/هاتف أو اسم مزود احتياطاً (تُرشَّح في التطبيق أيضاً).

LION-1-REGRESSION-FIX: كان هذا الملف يمرّر «المتعلَّم من الشات» إلى التدريب كما هو،
وكان جزء من هذه الأزواج رديئة (جواب مكرر داخل نفسه، إجابة مزود ضعيف/هلوسة، أزواج
متشابهة حرفياً)، فتُدرَّب حلقة جديدة تتراجع عن السابقة. الآن:
  1) فرز جودة: يُسقط الجواب المكرر (نفس الجملة تتكرر)، والسؤال/الجواب الشبه فارغ،
     والأزواج المتشابهة جداً بعد التطبيع (dedup قريب لا حرفي فقط).
  2) --mix: خلط مع بيانات الأساس (replay) بسقف لحصة المتعلَّم (افتراضي 30%) —
     يمنع النسيان الكارثي الذي كان يجعل Lion-1 «يحفظ المعارف الجديدة وينسى لغته».
"""
import argparse
import json
import re
import sys

SECRET = re.compile(r"(ghp_|gho_|github_pat_|sk-[A-Za-z0-9]|AIza[0-9A-Za-z_-]{10}|xox[bp]-|AKIA[0-9A-Z]{8})")
CONTACT = re.compile(r"[\w.+-]+@[\w-]+\.[\w.]+")
PROVIDERS = re.compile(r"(chatgpt|openai|gemini|claude|anthropic|deepseek|qwen|mistral|copilot|llama|grok|perplexity)", re.I)
SYSTEM = "أنت «أسد» (Lion-1)، مساعد ذكاء اصطناعي عربي متعدد المهام من Star Syria."


def norm(text):
    """تطبيع خشن للمقارنة الشبه المتطابقة (بلا تشكيل ولا علامات ولا فراغات زائدة)."""
    t = re.sub(r"[\u064B-\u0652]", "", text)
    t = re.sub(r"[^\w\u0600-\u06FF]+", " ", t, flags=re.UNICODE)
    return " ".join(t.lower().split())


def is_repetitive(answer):
    """جواب يكرر نفس السطر/الجملة مرتين أو أكثر = إنتاج مزود معلق، لا معرفة."""
    lines = [l.strip() for l in answer.splitlines() if l.strip()]
    if len(lines) != len(set(lines)):
        return True
    sentences = [s.strip() for s in re.split(r"[.؟?!।؛]\s*", answer) if len(s.strip()) > 15]
    return len(sentences) != len(set(sentences))


def is_quality(q, a, min_len):
    if len(q) < 4 or len(a) < min_len:
        return False
    if is_repetitive(a):
        return False
    # جواب قصير جداً بالنسبة لسؤال طويل غالباً اقتطاع فاشل.
    if len(a) < 0.25 * len(q) and len(q) > 60:
        return False
    return True


def load_jsonl(path):
    with open(path, encoding="utf-8") as f:
        return [json.loads(line) for line in f if line.strip()]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("src")
    ap.add_argument("dst")
    ap.add_argument("--min-len", type=int, default=120)
    ap.add_argument(
        "--mix", default=None,
        help="ملف JSONL أساس (replay) يُخلط مع المتعلَّم حتى لا ينسى النموذج مهاراته العامة")
    ap.add_argument(
        "--learned-frac", type=float, default=0.3,
        help="الحد الأعلى لحصة المتعلَّم من الملف النهائي عند الخلط (0-1)")
    args = ap.parse_args()
    facts = json.load(open(args.src, encoding="utf-8"))
    seen, learned = set(), []
    for it in facts:
        q, a = it.get("q", "").strip(), it.get("a", "").strip()
        if not is_quality(q, a, args.min_len):
            continue
        if any(p.search(q + " " + a) for p in (SECRET, CONTACT, PROVIDERS)):
            continue
        key = norm(q)
        if key in seen:
            continue
        seen.add(key)
        learned.append({"messages": [
            {"role": "system", "content": SYSTEM},
            {"role": "user", "content": q},
            {"role": "assistant", "content": a},
        ]})

    records = learned
    if args.mix:
        base = load_jsonl(args.mix)
        frac = min(max(args.learned_frac, 0.0), 0.9)
        cap = int(len(base) / max(1.0 - frac, 0.01) * frac) if base else len(learned)
        cap = max(cap, 1)
        if len(learned) > cap:
            print(
                f"⚠️ المتعلَّم ({len(learned)}) يتجاوز الحصة ({cap}) — أخذت الأحدث حتى يبقى"
                f" الأساس {(1 - frac) * 100:.0f}% من التدريب (منع النسيان الكارثي).",
                file=sys.stderr)
            learned = learned[-cap:]  # الأحدث آخر القائمة = الأحدث معرفة
        records = base + learned
        print(f"خلط: أساس {len(base)} + متعلَّم {len(learned)} = {len(records)}", file=sys.stderr)
    with open(args.dst, "w", encoding="utf-8") as f:
        for rec in records:
            f.write(json.dumps(rec, ensure_ascii=False) + "\n")
    dropped = len(facts) - len(learned)
    print(f"wrote {len(records)} examples to {args.dst} (أسقطت {dropped} زوجاً رديئاً/مكرراً)", file=sys.stderr)


if __name__ == "__main__":
    main()
