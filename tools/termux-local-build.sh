#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
MODE="${1:-debug}"
case "$MODE" in debug|release) ;; *) echo "Usage: $0 [debug|release]"; exit 2 ;; esac
PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
PLATFORM="android-35"
BUILD_TOOLS="34.0.0"
CMDLINE_URL="https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip"
PROOT_LIBDIR="$ROOT/app/src/main/jniLibs/arm64-v8a"
PROOT_LIBS="libproot.so libproot-loader.so libtalloc.so libandroid-shmem.so"
echo "== Arch: $(uname -m)"
FREE_KB="$(df -k "$HOME" | awk 'NR==2 {print $4}')"
if [ "${FREE_KB:-0}" -lt 5000000 ]; then echo "WARN: free space < 5GB"; fi
MEM_KB="$(awk '/^MemTotal/ {print $2}' /proc/meminfo 2>/dev/null || echo 0)"
if [ "${MEM_KB:-0}" -gt 0 ] && [ "${MEM_KB:-0}" -lt 3000000 ]; then echo "WARN: RAM < 3GB"; fi
for p in openjdk-17 aapt2 unzip curl git python binutils zstd xz-utils; do
  dpkg -s "$p" >/dev/null 2>&1 || pkg install -y "$p"
done
[ -x "$PREFIX/bin/aapt2" ] || { echo "ERROR: aapt2 missing"; exit 1; }
SDKMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$SDKMANAGER" ]; then
  echo "== Downloading cmdline-tools"
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  TMPZIP="${TMPDIR:-$PREFIX/tmp}/cmdline-tools.zip"
  curl -fL "$CMDLINE_URL" -o "$TMPZIP"
  rm -rf "$ANDROID_HOME/cmdline-tools/latest" "$ANDROID_HOME/cmdline-tools/cmdline-tools"
  unzip -q "$TMPZIP" -d "$ANDROID_HOME/cmdline-tools"
  mv "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
  rm -f "$TMPZIP"
fi
if [ ! -d "$ANDROID_HOME/platforms/$PLATFORM" ] || [ ! -d "$ANDROID_HOME/build-tools/$BUILD_TOOLS" ]; then
  echo "== Installing SDK platform and build-tools"
  yes | "$SDKMANAGER" --sdk_root="$ANDROID_HOME" --licenses >/dev/null 2>&1 || true
  "$SDKMANAGER" --sdk_root="$ANDROID_HOME" "platforms;$PLATFORM" "build-tools;$BUILD_TOOLS"
fi
echo "sdk.dir=$ANDROID_HOME" > "$ROOT/local.properties"
cd "$ROOT"
if [ "$MODE" = "release" ] && [ ! -f keystore/lionai-release.jks ]; then
  echo "WARN: release keystore missing, will sign with debug key"
fi
MISSING_LIB=0
for f in $PROOT_LIBS; do [ -s "$PROOT_LIBDIR/$f" ] || MISSING_LIB=1; done
if [ "$MISSING_LIB" = "1" ]; then
  echo "== Fetching proot native libs (SHA256 verified)"
  bash "$ROOT/scripts/fetch-proot.sh"
else
  echo "== proot libs cached, skipping fetch"
fi
chmod +x ./gradlew
TASK="assembleDebug"; [ "$MODE" = "release" ] && TASK="assembleRelease"
echo "== Building ($TASK) — first run may take tens of minutes"
./gradlew --no-daemon "$TASK" -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2"
APK="$(ls -t app/build/outputs/apk/"$MODE"/*.apk 2>/dev/null | head -1 || true)"
[ -n "$APK" ] || { echo "ERROR: APK not found in app/build/outputs/apk/$MODE"; exit 1; }
for f in $PROOT_LIBS; do
  unzip -l "$APK" | grep -q "lib/arm64-v8a/$f" || { echo "ERROR: $f missing from APK"; exit 1; }
done
echo "OK: all 4 proot libs inside APK"
DEST="$HOME/storage/downloads"
if [ -d "$DEST" ]; then
  cp "$APK" "$DEST/"
  echo "Copied to $DEST/$(basename "$APK")"
else
  echo "WARN: $DEST not found — run: termux-setup-storage"
fi
echo "DONE: $APK ($(du -h "$APK" | cut -f1))"
