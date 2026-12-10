#!/usr/bin/env bash
# دفع إصلاحات بوابة الترجمة إلى الفرع الموجود fix/ledger-search-stream
# (الـPR #257 يتحدث تلقائياً بمجرد نجاح الدفع).
#
# الاستخدام:
#   GH_TOKEN=<PAT يبدأ بـ ghp_ أو github_pat_> bash push_after_compile_fix.sh
#
# ملاحظة أمنية: التوكن يُمرَّر كمتغير بيئة لحظة الدفع فقط، ولا يُكتب في remote
# ولا في أي ملف داخل المستودع.

set -euo pipefail
cd "$(dirname "$0")"

if [ -z "${GH_TOKEN:-}" ]; then
  echo "✗ مرّر التوكن: GH_TOKEN=<PAT> bash $0" >&2
  exit 1
fi

BRANCH=fix/ledger-search-stream
echo "→ الفرع المحلي: $(git rev-parse --abbrev-ref HEAD) @ $(git log --oneline -1)"
echo "→ كوميتات على رأس 06edada (آخر main مدموج):"
git log --oneline 06edada..HEAD

echo "→ دفع إلى origin/$BRANCH …"
git push "https://x-access-token:${GH_TOKEN}@github.com/starmaen/LionAI.git" \
  HEAD:refs/heads/$BRANCH

echo "✓ تم الدفع. راقب:"
echo "  https://github.com/starmaen/LionAI/pull/257/checks"
