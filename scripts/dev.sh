#!/usr/bin/env bash
# Development (run inside `nix develop`): build everything (library, injector,
# CLI, debug companion app, dev zip) and put it on every adb-connected phone,
# or only on the serials given.
#
# usage: dev.sh flash [serial...]   install the zip through the root manager;
#                                   takes effect after you reboot
#        dev.sh push  [serial...]   replace the installed module's files and the
#                                   app live, then restart the watcher and keystore2
#
# push needs the module installed (any version) and can't run what only runs at
# boot or install: post-fs-data.sh and customize.sh. Use flash + reboot for those.
# SKS_SKIP_BUILD=1 reuses the last build. The identity, package list and keys are
# never touched.
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
MODE=${1:-}
case $MODE in flash|push) shift ;; *) sed -n '2,14p' "$0" >&2; exit 2 ;; esac

cd "$ROOT"
if [ "${SKS_SKIP_BUILD:-}" != 1 ]; then
  ./scripts/build.sh arm64-v8a -p sks-keystore -p sks-cli
  ./scripts/build.sh x86_64 -p sks-keystore -p sks-cli
  ./gradlew --no-daemon -q :app:assembleDebug
  rm -f out/softkeystore-*.zip
  ./scripts/package.sh out
fi
ZIP=$(ls out/softkeystore-*.zip)

if [ $# -gt 0 ]; then
  SERIALS="$*"
else
  SERIALS=$(adb devices | awk 'NR > 1 && $2 == "device" { print $1 }')
fi
[ -n "$SERIALS" ] || { echo "no adb-connected phone" >&2; exit 1; }

# Runs on the phone as root, from a file: `su -c` mangles inline scripts.
DEVICE_SCRIPT=$(mktemp)
trap 'rm -f "$DEVICE_SCRIPT"' EXIT
if [ "$MODE" = flash ]; then
  cat > "$DEVICE_SCRIPT" <<'EOF'
Z=/data/local/tmp/sks-dev.zip
if command -v magisk >/dev/null; then magisk --install-module $Z
elif command -v ksud >/dev/null; then ksud module install $Z
elif command -v apd >/dev/null; then apd module install $Z
else echo "no supported root manager (Magisk, KernelSU, APatch)"; rm -f $Z; exit 1
fi
r=$?; rm -f $Z; exit $r
EOF
else
  cat > "$DEVICE_SCRIPT" <<'EOF'
set -e
M=/data/adb/modules/softkeystore
Z=/data/local/tmp/sks-dev.zip
S=/data/local/tmp/sks-dev
trap 'rm -rf $S $Z' EXIT
[ -f $M/module.prop ] || { echo "softkeystore is not installed: run dev.sh flash and reboot first"; exit 1; }
rm -rf $S; mkdir -p $S; unzip -o -q $Z -d $S

# The module's files, in place. sepolicy rules only add up: one removed here
# stays live until a reboot.
cp $S/module.prop $S/common.sh $S/service.sh $S/post-fs-data.sh $S/sepolicy.rule $S/softkeystore.apk $M/
case "$(getprop ro.product.cpu.abi)" in
  arm64-v8a) ARCH=arm64 ;;
  x86_64) ARCH=x64 ;;
  *) echo "unsupported ABI: $(getprop ro.product.cpu.abi)"; exit 1 ;;
esac
cp $S/arch/$ARCH/libsks_keystore.so $M/lib/
cp $S/arch/$ARCH/sks-inject $M/bin/
cp $S/arch/$ARCH/softkeystore $M/system/bin/softkeystore
chmod 0755 $M/bin/sks-inject $M/system/bin/softkeystore
if command -v magiskpolicy >/dev/null; then magiskpolicy --live --apply $M/sepolicy.rule
elif command -v ksud >/dev/null; then ksud sepolicy apply $M/sepolicy.rule
fi

# The companion app. A build signed with another key (a release) can't be
# updated, only replaced; it keeps no data of its own.
APP=org.hddq.softkeystore
cp $M/softkeystore.apk /data/local/tmp/sks-dev.apk
if ! pm install -r /data/local/tmp/sks-dev.apk >/dev/null 2>&1; then
  pm uninstall $APP >/dev/null 2>&1 || true
  pm install /data/local/tmp/sks-dev.apk >/dev/null
fi
rm -f /data/local/tmp/sks-dev.apk
# Development convenience: keep the reinstalled app's root grant (Magisk only).
if command -v magisk >/dev/null; then
  U=$(pm list packages -U $APP | sed 's/.*uid://; s/,.*//')
  magisk --sqlite "REPLACE INTO policies (uid,policy,until,logging,notification) VALUES($U,2,0,1,1)"
fi

# Restart the watcher (service.sh and the subshells it started), then keystore2:
# the new watcher injects the new library into the new keystore2.
for p in /proc/[0-9]*; do
  [ "$p" = /proc/$$ ] && continue
  { tr '\0' ' ' < $p/cmdline; } 2>/dev/null | grep -q "$M/service.sh" && kill ${p#/proc/} 2>/dev/null || true
done
setsid sh $M/service.sh </dev/null >/dev/null 2>&1 &
old=$(pidof keystore2 || true)
[ -n "$old" ] && kill $old
i=0
until p=$(pidof keystore2) && [ "$p" != "$old" ] && grep -q libsks_keystore /proc/$p/maps 2>/dev/null; do
  i=$((i + 1)); [ $i -lt 100 ] || { echo "keystore2 did not come back with the library"; exit 1; }
  sleep 0.2
done
echo "$(sed -n 's/^version=//p' $M/module.prop) live in keystore2 pid $p"
EOF
fi

for s in $SERIALS; do
  echo "== $s"
  adb -s "$s" push "$ZIP" /data/local/tmp/sks-dev.zip >/dev/null
  adb -s "$s" push "$DEVICE_SCRIPT" /data/local/tmp/sks-dev.sh >/dev/null
  adb -s "$s" shell su -c "'sh /data/local/tmp/sks-dev.sh'" || echo "$s: failed" >&2
  adb -s "$s" shell rm -f /data/local/tmp/sks-dev.sh
done
[ "$MODE" = flash ] && echo "Reboot the phones to start the new module."
exit 0
