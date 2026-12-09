#!/usr/bin/env bash
# يجلب proot وكل اعتمادياته الأصلية (aarch64) مع التحقق من SHA256.
set -euo pipefail

BASE="https://packages.termux.dev/apt/termux-main"
DEST="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/jniLibs/arm64-v8a"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$DEST"

INDEX_URL="$BASE/dists/stable/main/binary-aarch64/Packages"
INDEX="$TMP/Packages"

# Termux يحذف الإصدارات القديمة من pool عند صدور إصدار جديد (HTTP 404 → curl exit 22).
# نجرّب الرابط المثبّت أولاً، وإن فشل نقرأ الإصدار الحالي وبصمته من فهرس المستودع.
lookup_current() {
    local pkg="$1"
    if [[ ! -s "$INDEX" ]]; then
        curl -fsSL --retry 3 -o "$INDEX" "$INDEX_URL"
    fi
    awk -v pkg="$pkg" 'BEGIN{RS="";FS="\n"}
        { name=""; file=""; sha="";
          for (i=1;i<=NF;i++) {
            if ($i ~ /^Package: /) name=substr($i,10);
            if ($i ~ /^Filename: /) file=substr($i,11);
            if ($i ~ /^SHA256: /) sha=substr($i,9);
          }
          if (name==pkg) { print file " " sha; exit }
        }' "$INDEX"
}

fetch_deb() {
    local name="$1" url="$2" sha="$3"
    echo "⬇️  $name"
    if ! curl -fsSL --retry 3 -o "$TMP/$name.deb" "$BASE/$url"; then
        echo "⚠️  الإصدار المثبّت من $name غير متاح — أقرأ الإصدار الحالي من فهرس Termux"
        local found
        found="$(lookup_current "$name")"
        [[ -n "$found" ]] || { echo "❌ $name غير موجود في الفهرس" >&2; exit 1; }
        url="${found% *}"; sha="${found#* }"
        echo "↪️  $url"
        curl -fsSL --retry 3 -o "$TMP/$name.deb" "$BASE/$url"
    fi
    echo "$sha  $TMP/$name.deb" | sha256sum -c -
    mkdir -p "$TMP/$name"
    cd "$TMP/$name"
    ar x "$TMP/$name.deb"
    if [[ -f data.tar.xz ]]; then
        tar -xJf data.tar.xz
    elif [[ -f data.tar.zst ]]; then
        tar --zstd -xf data.tar.zst
    elif [[ -f data.tar.gz ]]; then
        tar -xzf data.tar.gz
    else
        echo "❌ أرشيف غير معروف في $name" >&2
        exit 1
    fi
}

# الإصدار والـ SHA256 يُقرآن من فهرس Termux الرسمي (Packages) بدل تثبيتهما يدوياً:
# Termux يحذف الإصدارات القديمة عند كل تحديث فكان الرابط المثبّت يعطي 404 ويكسر البناء.
# التحقق باقٍ: كل ملف يُفحص بـ SHA256 المذكور في الفهرس قبل فك الضغط.
INDEX="$TMP/Packages"
echo "📋 تنزيل فهرس الحزم"
curl -fsSL --retry 3 -o "$INDEX" "$BASE/dists/stable/main/binary-aarch64/Packages"

resolve_pkg() {
    awk -v pkg="$1" 'BEGIN { RS = ""; FS = "\n" }
    {
        name = ""; fn = ""; sha = ""
        for (i = 1; i <= NF; i++) {
            if ($i ~ /^Package: /)  name = substr($i, 10)
            else if ($i ~ /^Filename: /) fn = substr($i, 11)
            else if ($i ~ /^SHA256: /)   sha = substr($i, 9)
        }
        if (name == pkg) { print fn " " sha; exit }
    }' "$INDEX"
}

fetch_pkg() {
    local pkg="$1" info fn sha
    info="$(resolve_pkg "$pkg")"
    read -r fn sha <<<"$info"
    if [[ -z "${fn:-}" || -z "${sha:-}" ]]; then
        echo "❌ الحزمة $pkg غير موجودة في فهرس Termux" >&2
        exit 1
    fi
    echo "📦 $pkg -> $fn"
    fetch_deb "$pkg" "$fn" "$sha"
}

fetch_pkg proot
fetch_pkg libtalloc
fetch_pkg libandroid-shmem

PREFIX="data/data/com.termux/files/usr"
PROOT_BIN="$TMP/proot/$PREFIX/bin/proot"
LOADER_BIN="$TMP/proot/$PREFIX/libexec/proot/loader"
TALLOC_BIN="$TMP/libtalloc/$PREFIX/lib/libtalloc.so.2"
SHMEM_BIN="$TMP/libandroid-shmem/$PREFIX/lib/libandroid-shmem.so"
for file in "$PROOT_BIN" "$LOADER_BIN" "$TALLOC_BIN" "$SHMEM_BIN"; do
    [[ -f "$file" ]] || { echo "❌ ملف أصلي مفقود: $file" >&2; exit 1; }
done

cp "$PROOT_BIN" "$DEST/libproot.so"
cp "$LOADER_BIN" "$DEST/libproot-loader.so"
cp "$TALLOC_BIN" "$DEST/libtalloc.so"
cp "$SHMEM_BIN" "$DEST/libandroid-shmem.so"

# Android يضمّن lib*.so فقط، لا lib*.so.2. غيّر NEEDED دون تغيير حجم ELF.
python3 - "$DEST/libproot.so" <<'PY'
from pathlib import Path
import sys
p = Path(sys.argv[1])
data = p.read_bytes()
old = b"libtalloc.so.2\0"
new = b"libtalloc.so\0\0\0"
assert len(old) == len(new)
assert data.count(old) == 1, "libtalloc NEEDED entry not found exactly once"
p.write_bytes(data.replace(old, new, 1))
PY
chmod 755 "$DEST"/*.so

echo "🔎 فحص الاعتماديات المضمّنة:"
readelf -d "$DEST/libproot.so" | grep NEEDED
readelf -d "$DEST/libproot.so" | grep -q 'Shared library: \[libtalloc.so\]'
readelf -d "$DEST/libproot.so" | grep -q 'Shared library: \[libandroid-shmem.so\]'
! readelf -d "$DEST/libproot.so" | grep -q 'libtalloc.so.2'
for file in libproot.so libproot-loader.so libtalloc.so libandroid-shmem.so; do
    test -s "$DEST/$file"
done

echo "✅ proot واعتمادياته جاهزة في $DEST"
ls -lh "$DEST"
