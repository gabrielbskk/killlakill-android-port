#!/usr/bin/env bash
# Relaunch the port every few seconds and capture evidence to a log file.
# Usage: scripts/monitor.sh [log file]
set -u

PKG=org.nx2a.t0100a3f00c536000
ACTIVITY=org.nx2a.LauncherActivity
LOG="${1:-$HOME/killlakill_monitor.log}"
FILES="/sdcard/Android/data/$PKG/files"

if command -v adb >/dev/null 2>&1 && [ -n "$(adb devices 2>/dev/null | awk 'NR>1 && $2=="device"')" ]; then
  run() { adb shell "$*"; }
else
  run() { su -c "$*"; }
fi

while true; do
  echo "=== $(date) ===" >> "$LOG"
  run "logcat -c" 2>/dev/null
  run "am force-stop $PKG" 2>/dev/null
  run "am start -n $PKG/$ACTIVITY -a android.intent.action.MAIN -c android.intent.category.LAUNCHER" 2>/dev/null
  sleep 5
  { echo "pid: $(run "pidof $PKG" 2>/dev/null)"; } >> "$LOG"
  run "cat $FILES/log.txt" 2>/dev/null >> "$LOG"
  run "logcat -d -b crash -t 20" 2>/dev/null >> "$LOG"
  echo "---" >> "$LOG"
  sleep 10
done
