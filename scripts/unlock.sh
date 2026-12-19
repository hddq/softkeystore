#!/usr/bin/env bash
# Wake and unlock a development phone over adb. usage: unlock.sh <serial> [pin]
set -u
S=$1; PIN=${2:-${SKS_PIN:-1111}}
adb connect "$S" >/dev/null 2>&1
adb -s "$S" wait-for-device
until [ "$(adb -s "$S" shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done
for i in 1 2 3; do
  adb -s "$S" shell input keyevent KEYCODE_WAKEUP; sleep 1
  adb -s "$S" shell wm dismiss-keyguard; sleep 1
  adb -s "$S" shell input text "$PIN"; adb -s "$S" shell input keyevent KEYCODE_ENTER; sleep 2
  adb -s "$S" shell dumpsys window | grep -q "isKeyguardShowing=false" && { adb -s "$S" shell svc power stayon true; echo "$S unlocked"; exit 0; }
done
echo "$S still locked"; exit 1
