#!/data/data/com.termux/files/usr/bin/bash
# بناء Lion AI محلياً داخل Termux (احتياط عند تعطل GitHub Actions) + فحص كل المتطلبات.
#   bash scripts/termux-build.sh check            # يفحص فقط ويطبع تقريراً
#   bash scripts/termux-build.sh setup            # يثبّت/يضبط ما يمكن تلقائياً
#   bash scripts/termux-build.sh build [مهمة]     # الافتراضي :app:assembleDebug
# لا يلمس مفتاح التوقيع: بلا كلمات LION_* يُوقَّع الناتج بمفتاح debug (للتجارب فقط).
set -u
PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
GP="$HOME/.gradle/gradle.properties"
ok=0; bad=0
pass(){ echo "✅ $*"; ok=$((ok+1)); }
fail(){ echo "❌ $*"; bad=$((bad+1)); }
warn(){ echo "⚠️  $*"; }

check() {
  echo "== فحص بيئة البناء المحلي (Termux) =="
  [ "$(uname -m)" = "aarch64" ] && pass "المعمارية aarch64" || warn "المعمارية $(uname -m) (المتوقع aarch64)"
  # الذاكرة والمساحة
  mem=$(awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo 2>/dev/null || echo 0)
  [ "${mem:-0}" -ge 1800 ] && pass "ذاكرة متاحة ${mem}MB" || fail "ذاكرة متاحة ${mem}MB فقط (يلزم ≥1800MB: أغلق التطبيقات الأخرى)"
  free=$(df -Pm "$HOME" | awk 'NR==2{print $4}')
  [ "${free:-0}" -ge 6000 ] && pass "مساحة حرة ${free}MB" || fail "مساحة حرة ${free}MB (يلزم ≥6000MB لـ Gradle والـ SDK)"
  # JDK
  if command -v java >/dev/null 2>&1; then
    v=$(java -version 2>&1 | head -1)
    case "$v" in *'"17.'*|*'"21.'*) pass "JDK: $v";; *) fail "JDK غير مناسب: $v (المطلوب 17: pkg install openjdk-17)";; esac
  else fail "java غير مثبت: pkg install openjdk-17"; fi
  # أدوات أساسية
  for t in git curl unzip aapt2; do
    command -v "$t" >/dev/null 2>&1 && pass "$t موجود" || fail "$t مفقود: pkg install $([ "$t" = aapt2 ] && echo aapt2 || echo "$t")"
  done
  # aapt2 يجب أن يكون aarch64 (aapt2 من Maven للـ x86 لا يعمل على الهاتف)
  if command -v aapt2 >/dev/null 2>&1; then
    a=$(command -v aapt2); mach=$(head -c 20 "$a" | od -An -tx1 | tr -d ' \n' | cut -c37-40)
    [ "$mach" = "b700" ] && pass "aapt2 بنسخة aarch64 ($($a version 2>&1 | head -1))" || fail "aapt2 ليس aarch64"
  fi
  # Android SDK
  [ -f "$SDK/platforms/android-35/android.jar" ] && pass "platforms/android-35 موجود" \
    || fail "platforms/android-35/android.jar مفقود في $SDK (compileSdk=35). ثبّته بـ: bash scripts/termux-build.sh setup"
  bt=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
  [ -n "$bt" ] && pass "build-tools: $(basename "$bt")" || warn "لا build-tools في $SDK (قد يلزم AGP مجلداً بهذا الاسم؛ setup ينشئ واحداً يشير إلى aapt2 المحلي)"
  # gradle.properties (للمستخدم، خارج المستودع)
  for k in android.aapt2FromMavenOverride org.gradle.jvmargs org.gradle.daemon org.gradle.internal.http.socketTimeout; do
    grep -q "^$k=" "$GP" 2>/dev/null && pass "$GP يحوي $k" || fail "$GP ينقصه $k (setup يضيفه)"
  done
  # الشبكة: كل مستودع يلزم Gradle
  for u in https://services.gradle.org https://dl.google.com https://maven-central.storage-download.googleapis.com https://repo.maven.apache.org https://plugins.gradle.org; do
    code=$(curl -s -o /dev/null -m 15 -w '%{http_code}' -I "$u" 2>/dev/null)
    case "$code" in 2*|3*|403|404|405) pass "الوصول إلى $u ($code)";; *) fail "لا وصول إلى $u (رمز: ${code:-لا استجابة}) ← هنا يعلق Gradle";; esac
  done
  # ملفات المشروع
  [ -x "$ROOT/gradlew" ] || fail "gradlew غير قابل للتنفيذ: chmod +x gradlew"
  ls "$ROOT"/app/src/main/jniLibs/*/libproot.so >/dev/null 2>&1 && pass "مكتبات proot موجودة" \
    || fail "مكتبات proot ناقصة: bash scripts/fetch-proot.sh (يحتاج curl وتحقق checksum)"
  [ -f "$ROOT/keystore/lionai-release.jks" ] && pass "مفتاح التوقيع موجود" || warn "لا مفتاح توقيع: الناتج يُوقَّع debug (لا يحدّث تطبيقك المثبّت)"
  echo "== النتيجة: $ok نجاح، $bad فشل =="
  return $bad
}

setup() {
  pkg install -y openjdk-17 git curl unzip aapt2 >/dev/null 2>&1 || pkg install -y openjdk-17 git curl unzip aapt2
  mkdir -p "$HOME/.gradle" "$SDK"
  touch "$GP"
  setp(){ grep -q "^$1=" "$GP" && sed -i "s|^$1=.*|$1=$2|" "$GP" || echo "$1=$2" >> "$GP"; }
  setp android.aapt2FromMavenOverride "$PREFIX/bin/aapt2"
  setp org.gradle.jvmargs "-Xmx1536m -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8"
  setp org.gradle.daemon false
  setp org.gradle.parallel false
  setp org.gradle.workers.max 2
  setp org.gradle.internal.http.connectionTimeout 60000
  setp org.gradle.internal.http.socketTimeout 60000
  setp org.gradle.internal.repository.max.retries 3
  setp org.gradle.internal.repository.initial.backoff 1000
  # android.jar (جافا صرفة، لا يعتمد على المعمارية) عبر مستودع Google مباشرة
  if [ ! -f "$SDK/platforms/android-35/android.jar" ]; then
    echo "تنزيل منصة android-35 …"
    tmp=$(mktemp -d); curl -fL -m 600 -o "$tmp/p.zip" "https://dl.google.com/android/repository/platform-35_r01.zip" \
      && unzip -q "$tmp/p.zip" -d "$tmp" && mkdir -p "$SDK/platforms" && rm -rf "$SDK/platforms/android-35" \
      && mv "$tmp"/android-* "$SDK/platforms/android-35" && echo "تم" || echo "فشل تنزيل المنصة (راجع الشبكة)"
    rm -rf "$tmp"
  fi
  [ -f "$ROOT/app/src/main/jniLibs/arm64-v8a/libproot.so" ] || bash "$ROOT/scripts/fetch-proot.sh"
  printf 'sdk.dir=%s\n' "$SDK" > "$ROOT/local.properties"
  echo "تم الإعداد. شغّل: bash scripts/termux-build.sh check"
}

build() {
  task="${1:-:app:assembleDebug}"
  command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock
  check || { echo "أصلح الإخفاقات أعلاه ثم أعد المحاولة."; return 1; }
  cd "$ROOT" || return 1
  log="$HOME/lion-build.log"; : > "$log"
  start=$(date +%s)
  # نبض كل 30ث: يُظهر أن البناء حيّ وأين وصل، فلا يبدو معلّقاً
  ( while sleep 30; do
      echo "⏱ $(( $(date +%s)-start ))s | $(tail -n1 "$log" | cut -c1-110)"
    done ) &
  hb=$!
  ./gradlew "$task" --no-daemon --console=plain -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2" 2>&1 | tee "$log"
  rc=${PIPESTATUS[0]}
  kill "$hb" 2>/dev/null
  command -v termux-wake-unlock >/dev/null 2>&1 && termux-wake-unlock
  if [ "$rc" -eq 0 ]; then
    echo "✅ نجح البناء خلال $(( $(date +%s)-start ))s:"; ls -1 app/build/outputs/apk/*/*.apk 2>/dev/null
  else
    echo "❌ فشل البناء (رمز $rc). آخر الأخطاء:"; grep -E "^e: |error:|What went wrong|Could not|Timeout|timed out" -A3 "$log" | tail -25
  fi
  return "$rc"
}

case "${1:-check}" in
  check) check;; setup) setup;; build) shift; build "$@";;
  *) echo "الاستعمال: $0 check|setup|build [مهمة]"; exit 2;;
esac
