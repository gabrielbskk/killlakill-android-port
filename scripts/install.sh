#!/usr/bin/env bash
# Install KillLaKillTheGameIf-launcher.apk + data pack on this device (root) or over adb.
# Usage: scripts/install.sh [KillLaKillTheGameIf-launcher.apk] [KillLaKillTheGameIf-data dir]
set -euo pipefail

PKG=org.nx2a.t0100a3f00c536000
ACTIVITY=org.nx2a.LauncherActivity
APK="${1:-./out/KillLaKillTheGameIf-launcher.apk}"
DATA="${2:-./out/KillLaKillTheGameIf-data}"
DEST="/sdcard/Android/data/$PKG/files"

adb_ready() { command -v adb >/dev/null 2>&1 && [ -n "$(adb devices 2>/dev/null | awk 'NR>1 && $2=="device"')" ]; }

if adb_ready; then
  adb install -r "$APK"
  adb shell "am force-stop $PKG; mkdir -p '$DEST'"
  adb push "$DATA/." "$DEST/"
  adb shell "am start -n $PKG/$ACTIVITY -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
elif command -v su >/dev/null 2>&1; then
  su -c "pm install -r '$APK'"
  su -c "am force-stop $PKG; mkdir -p '$DEST'; cp -a '$DATA/.' '$DEST/'"
  su -c "am start -n $PKG/$ACTIVITY -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
else
  echo "error: no adb device and no su available" >&2
  exit 1
fi
