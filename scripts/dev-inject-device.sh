#!/system/bin/sh
# Runs on the phone as root. $1 = 1 to restart keystore2 first.
set -e
D=/data/adb/sks-dev
mkdir -p $D
cp /data/local/tmp/libsks_keystore.so /data/local/tmp/sks-inject $D/
chmod 755 $D/sks-inject
chmod 644 $D/libsks_keystore.so
magiskpolicy --live --apply /data/local/tmp/sks.sepolicy.rule >/dev/null 2>&1 || true
if [ "$1" = 1 ]; then
  old=$(pidof keystore2)
  kill "$old"
  while [ -z "$(pidof keystore2)" ] || [ "$(pidof keystore2)" = "$old" ]; do sleep 0.2; done
  sleep 1
fi
# keystore2 must be fully started (its binder services registered) first.
while ! service check android.system.keystore2.IKeystoreService/default | grep -q ": found"; do sleep 0.2; done
$D/sks-inject "$(pidof keystore2)" $D/libsks_keystore.so entry
