#!/system/bin/sh
# Blocking boot stage, before zygote: no app can reach keystore2 yet, so
# hooking here means no app ever sees its software keys handed to hardware.
MODDIR=${0%/*}
. "$MODDIR/common.sh"

prepare_state_dir
sync_appids

i=0
while ! keystore2_ready && [ $i -lt 100 ]; do sleep 0.1; i=$((i + 1)); done
pid=$(pidof keystore2)
if [ -n "$pid" ] && keystore2_ready; then
  inject_into "$pid"
else
  log "keystore2 not running at post-fs-data; the watcher will inject later"
fi
