#!/usr/bin/env bash
# Development only: load the freshly built library into keystore2 on a phone.
# usage: dev-inject.sh <serial>      (SKS_RESTART=0 to keep keystore2 running)
# Nothing is installed persistently; rebooting the phone undoes everything.
set -eu
S=$1
ROOT=$(cd "$(dirname "$0")/.." && pwd)
T=aarch64-linux-android
adb -s "$S" push "$ROOT/target/$T/release/libsks_keystore.so" /data/local/tmp/libsks_keystore.so >/dev/null
adb -s "$S" push "$ROOT/target/$T/release/sks-inject" /data/local/tmp/sks-inject >/dev/null
adb -s "$S" push "$ROOT/.dev/teesim.sepolicy.rule" /data/local/tmp/sks.sepolicy.rule >/dev/null
adb -s "$S" push "$ROOT/scripts/dev-inject-device.sh" /data/local/tmp/sks-dev-inject.sh >/dev/null
adb -s "$S" shell su -c "sh /data/local/tmp/sks-dev-inject.sh ${SKS_RESTART:-1}"
