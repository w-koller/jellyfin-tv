#!/usr/bin/env bash
# Replace Jellyfin on the Kitchen TV (TCL, 192.168.68.52) with the official
# jellyfin-android app (web-wrapper client, package org.jellyfin.mobile) v2.7.3.
set -u
TV=192.168.68.52:5555
APK="$(dirname "$0")/jellyfin-android-v2.7.3-libre-release.apk"
NEW=org.jellyfin.mobile
OLD=org.jellyfin.androidtv

adb connect "$TV"
echo ">> If the TV shows 'Allow USB debugging?', tick 'Always allow' and press Allow, then press Enter here."
read -r _
adb -s "$TV" wait-for-device

echo ">> Jellyfin packages currently on the TV:"
adb -s "$TV" shell pm list packages | grep -i jellyfin || echo "   (none)"

if adb -s "$TV" shell pm list packages | grep -q "package:$OLD\$"; then
  echo ">> Removing the native Android TV app ($OLD)..."
  adb -s "$TV" uninstall "$OLD" || adb -s "$TV" shell pm uninstall --user 0 "$OLD"
fi

echo ">> Installing the web-wrapper app ($NEW)..."
if ! adb -s "$TV" install -r "$APK"; then
  echo ">> Upgrade refused (different signature); reinstalling fresh."
  adb -s "$TV" uninstall "$NEW"
  adb -s "$TV" install "$APK"
fi

echo ">> Installed now:"
adb -s "$TV" shell dumpsys package "$NEW" | grep -m1 versionName
adb -s "$TV" shell monkey -p "$NEW" 1 >/dev/null 2>&1
echo ">> Done. Jellyfin (web wrapper) should now be open on the Kitchen TV."
