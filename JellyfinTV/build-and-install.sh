#!/usr/bin/env bash
# Build Jellyfin TV on this computer and install it on the Kitchen TV.
# Usage: bash build-and-install.sh            (TV defaults to 192.168.68.92)
#        TV=192.168.68.60 bash build-and-install.sh
set -euo pipefail

cd "$(dirname "$0")"
TV="${TV:-192.168.68.92}:5555"
PKG=dev.wkoller.jellyfintv

say() { printf '\n>> %s\n' "$*"; }
die() { printf '\n!! %s\n' "$*" >&2; exit 1; }

# --- Android SDK ---
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ]; then
  for d in "$HOME/Android/Sdk" "$HOME/Android/sdk" "$HOME/android-sdk" "/opt/android-sdk" "/usr/lib/android-sdk"; do
    [ -d "$d/platforms" ] && SDK="$d" && break
  done
fi
[ -n "$SDK" ] && [ -d "$SDK/platforms" ] || die "Android SDK not found. Set ANDROID_HOME to your SDK folder and run again."
say "Android SDK: $SDK"
printf 'sdk.dir=%s\n' "$SDK" > local.properties

find_platform() { ls "$SDK/platforms" 2>/dev/null | sed -n 's/^android-\([0-9][0-9]*\)$/\1/p' | sort -n | tail -1; }
PLATFORM=$(find_platform)
if [ -z "$PLATFORM" ]; then
  SDKMANAGER=""
  for s in "$SDK"/cmdline-tools/latest/bin/sdkmanager "$SDK"/cmdline-tools/*/bin/sdkmanager "$SDK"/tools/bin/sdkmanager; do
    [ -x "$s" ] && SDKMANAGER="$s" && break
  done
  if [ -n "$SDKMANAGER" ]; then
    say "No Android platform installed yet. Installing Android 15 (API 35) and its build tools with sdkmanager."
    say "If it shows a licence, read it and type y to accept."
    "$SDKMANAGER" --sdk_root="$SDK" "platforms;android-35" "build-tools;35.0.0" "platform-tools"
    PLATFORM=$(find_platform)
  fi
  if [ -z "$PLATFORM" ]; then
    PLATFORM=35
    say "No Android platform installed and no sdkmanager found; Gradle will try to download Android 15 (API 35) during the build."
  fi
fi
say "Compiling against Android platform $PLATFORM"

# --- Java 17+ (needed by the Android Gradle plugin) ---
java_major() { "$1" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1; }
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/java}"
[ -x "${JAVA_BIN:-}" ] || JAVA_BIN=$(command -v java || true)
if [ -z "$JAVA_BIN" ] || [ "$(java_major "$JAVA_BIN")" -lt 17 ] 2>/dev/null; then
  for d in /opt/android-studio/jbr "$HOME/android-studio/jbr" "$HOME/.local/share/JetBrains/Toolbox/apps/android-studio/jbr" /snap/android-studio/current/jbr /usr/lib/jvm/java-21-openjdk-amd64 /usr/lib/jvm/java-17-openjdk-amd64; do
    if [ -x "$d/bin/java" ]; then export JAVA_HOME="$d"; JAVA_BIN="$d/bin/java"; break; fi
  done
fi
[ -n "$JAVA_BIN" ] && [ "$(java_major "$JAVA_BIN")" -ge 17 ] || die "Java 17 or newer is needed (sudo apt install openjdk-17-jdk)."
say "Java: $JAVA_BIN ($(java_major "$JAVA_BIN"))"

# --- adb ---
ADB="$SDK/platform-tools/adb"
[ -x "$ADB" ] || ADB=$(command -v adb || true)
[ -n "$ADB" ] || die "adb not found (sudo apt install adb, or install Platform-Tools in the SDK Manager)."

# --- build ---
say "Building (the first build downloads Gradle and the Android plugin, a few minutes)..."
chmod +x gradlew
./gradlew --no-daemon -q assembleRelease -PtvCompileSdk="$PLATFORM"
# The release build is much smaller and runs faster on the TV. It is signed with this computer's debug key, so it
# installs over earlier builds without losing settings.
APK=app/build/outputs/apk/release/app-release.apk
[ -f "$APK" ] || die "Build finished but $APK is missing."
say "Built $APK ($(du -h "$APK" | cut -f1))"

# --- install on the TV ---
say "Connecting to the TV at $TV"
"$ADB" connect "$TV" >/dev/null || true
for i in $(seq 1 30); do
  STATE=$("$ADB" devices | awk -v d="$TV" '$1==d{print $2}')
  [ "$STATE" = "device" ] && break
  [ "$i" = 1 ] && [ "$STATE" = "unauthorized" ] && say "Accept the 'Allow USB debugging?' prompt on the TV (tick 'Always allow')..."
  sleep 2
done
[ "$STATE" = "device" ] || die "The TV didn't accept the connection (state: ${STATE:-not found}). Check it's on and allow USB debugging, then run again."

say "Installing Jellyfin TV+"
"$ADB" -s "$TV" install -r "$APK"

if "$ADB" -s "$TV" shell pm list packages | grep -q '^package:org.jellyfin.mobile$'; then
  read -r -p $'\n?? Remove the phone-style Jellyfin app (org.jellyfin.mobile) from the TV? [y/N] ' ans
  case "$ans" in y|Y) "$ADB" -s "$TV" uninstall org.jellyfin.mobile || true ;; esac
fi

"$ADB" -s "$TV" shell monkey -p "$PKG" -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1 || true
say "Done. Jellyfin TV+ is open on the TV and has a tile in the TV's apps."
