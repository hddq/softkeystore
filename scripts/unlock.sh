#!/usr/bin/env bash
# Wake and unlock a development phone over adb. usage: unlock.sh <serial> [pin]
# Wake, swipe up to the PIN pad and type the PIN in one shell call: the
# lock screen drops back to doze if the steps are sent separately, and
# `wm dismiss-keyguard` only opens the fingerprint bouncer.
set -u
S=$1; PIN=${2:-${SKS_PIN:-1111}}
adb connect "$S" >/dev/null 2>&1
adb -s "$S" wait-for-device
until [ "$(adb -s "$S" shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done
adb -s "$S" shell svc power stayon true
for i in 1 2 3; do
  adb -s "$S" shell "input keyevent KEYCODE_WAKEUP; sleep 0.7; input swipe 540 1900 540 700 250; sleep 1.2; input text $PIN; sleep 0.3; input keyevent KEYCODE_ENTER"
  sleep 3
  adb -s "$S" shell dumpsys window | grep -q "isKeyguardShowing=false" && { echo "$S unlocked"; exit 0; }
done
echo "$S still locked"; exit 1
