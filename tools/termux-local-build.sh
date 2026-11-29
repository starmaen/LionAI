#!/data/data/com.termux/files/usr/bin/bash
# بناء APK محلياً داخل Termux (aarch64) دون GitHub Actions.
# الاستخدام من جذر المستودع:   bash tools/termux-local-build.sh [debug|release]
#
# المتطلبات: مساحة حرة 5GB+ (SDK وكاش Gradle) وإنترنت أول مرة، وحزمة aapt2 من Termux
# (نسخة Google الرسمية مبنية لـ x86 ولا تعمل على ARM، لذلك يُوجَّه AGP إلى aapt2 الخاصة بـ Termux).
# release يوقّع بمفتاح الإصدار فقط إذا وُجد keystore/lionai-release.jks وتصدير
# LION_KEYSTORE_PASSWORD وLION_KEY_PASSWORD (أو keystore/keystore.properties)؛ وإلا يوقّع بمفتاح debug
# فلا يحدّث نسخة موقّعة بمفتاح الإصدار.
set -euo pipefail

MODE="${1:-debug}"
case "$MODE" in debug|release) ;; *) echo "الاستخدام: $0 [debug|release]"; exit 2 ;; esac

PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
PLATFORM="android-35"      # يطابق compileSdk في app/build.gradle.kts
BUILD_TOOLS="34.0.0"       # الافتراضي لـ AGP 8.7.x
CMDLINE_URL="https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip"

echo "== المعمارية: $(uname -m)"
[ "$(uname -m)" = "aarch64" ] || echo "⚠️ المتوقع aarch64"

FREE_KB="$(df -k "$HOME" | awk 'NR==2 {print $4}')"
if [ "${FREE_KB:-0}" -lt 5000000 ]; then
  echo "⚠️ المساحة الحرة أقل من 5GB، قد يفشل التنزيل أو البناء"
fi

echo "== الحزم"
for p in openjdk-17 aapt2 unzip curl git; do
  dpkg -s "$p" >/dev/null 2>&1 || pkg install -y "$p"
done
[ -x "$PREFIX/bin/aapt2" ] || { echo "❌ aapt2 غير موجود في $PREFIX/bin"; exit 1; }
java -version 2>&1 | head -1

SDKMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$SDKMANAGER" ]; then
  echo "== تنزيل cmdline-tools"
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  TMPZIP="${TMPDIR:-$PREFIX/tmp}/cmdline-tools.zip"
  curl -fL "$CMDLINE_URL" -o "$TMPZIP"
  rm -rf "$ANDROID_HOME/cmdline-tools/latest" "$ANDROID_HOME/cmdline-tools/cmdline-tools"
  unzip -q "$TMPZIP" -d "$ANDROID_HOME/cmdline-tools"
  mv "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
  rm -f "$TMPZIP"
fi

if [ ! -d "$ANDROID_HOME/platforms/$PLATFORM" ] || [ ! -d "$ANDROID_HOME/build-tools/$BUILD_TOOLS" ]; then
  echo "== تثبيت منصة SDK وbuild-tools"
  yes | "$SDKMANAGER" --sdk_root="$ANDROID_HOME" --licenses >/dev/null || true
  "$SDKMANAGER" --sdk_root="$ANDROID_HOME" "platforms;$PLATFORM" "build-tools;$BUILD_TOOLS"
fi

echo "sdk.dir=$ANDROID_HOME" > "$ROOT/local.properties"   # local.properties مُتجاهَل في git

cd "$ROOT"
if [ "$MODE" = "release" ] && [ ! -f keystore/lionai-release.jks ]; then
  echo "⚠️ keystore/lionai-release.jks غير موجود: سيُوقَّع release بمفتاح debug"
fi
chmod +x ./gradlew
TASK="assembleDebug"
[ "$MODE" = "release" ] && TASK="assembleRelease"

echo "== البناء ($TASK) — أول مرة قد يستغرق عشرات الدقائق"
./gradlew --no-daemon "$TASK" -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2"

APK="$(ls -t app/build/outputs/apk/"$MODE"/*.apk 2>/dev/null | head -1 || true)"
[ -n "$APK" ] || { echo "❌ لم أجد APK في app/build/outputs/apk/$MODE"; exit 1; }
DEST="$HOME/storage/downloads"
[ -d "$DEST" ] || DEST="$HOME"
cp "$APK" "$DEST/"
echo "✅ $APK"
echo "✅ نُسخ إلى $DEST/$(basename "$APK")"
