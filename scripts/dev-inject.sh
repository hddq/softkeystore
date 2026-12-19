#!/usr/bin/env bash
# Development only: load the freshly built library into keystore2 on a phone.
# usage: dev-inject.sh <serial> [abi]      (SKS_RESTART=0 to keep keystore2 running)
# Nothing is installed persistently; rebooting the phone undoes everything.
set -eu
S=$1; ABI=${2:-arm64-v8a}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
case $ABI in arm64-v8a) T=aarch64-linux-android ;; x86_64) T=x86_64-linux-android ;; esac
adb -s "$S" push "$ROOT/target/$T/release/libsks_keystore.so" /data/local/tmp/libsks_keystore.so >/dev/null
adb -s "$S" push "$ROOT/.dev/inject-teesim-v4.0" /data/local/tmp/sks-inject >/dev/null
adb -s "$S" push "$ROOT/.dev/teesim.sepolicy.rule" /data/local/tmp/sks.sepolicy.rule >/dev/null
adb -s "$S" push "$ROOT/scripts/dev-inject-device.sh" /data/local/tmp/sks-dev-inject.sh >/dev/null
adb -s "$S" shell su -c "sh /data/local/tmp/sks-dev-inject.sh ${SKS_RESTART:-1}"
