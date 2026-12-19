#!/system/bin/sh
# Watcher: keeps the app id list current and re-injects whenever keystore2
# restarts (it can crash or be restarted by init at any time).
MODDIR=${0%/*}
. "$MODDIR/common.sh"

watch() {
  last_sync=0
  while true; do
    pid=$(pidof keystore2)
    if [ -n "$pid" ] && ! injected "$pid"; then
      # Wait until it serves binder again, then hook it straight away.
      while ! keystore2_ready; do sleep 0.05; done
      inject_into "$pid"
    fi
    now=$(date +%s)
    if [ $((now - last_sync)) -ge 2 ]; then
      sync_appids
      last_sync=$now
    fi
    sleep 0.2
  done
}

watch &

# Install or update the companion app shipped in this module. The app and the
# module come from the same commit, so their version codes match.
install_app() {
  apk=$MODDIR/softkeystore.apk
  [ -f "$apk" ] || return 0
  until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done
  want=$(sed -n 's/^versionCode=//p' "$MODDIR/module.prop")
  have=$(dumpsys package org.hddq.softkeystore 2>/dev/null | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -n 1)
  [ "$have" = "$want" ] && return 0
  if out=$(pm install -r "$apk" 2>&1); then
    log "installed companion app (version code $want, was ${have:-none})"
  else
    log "installing companion app failed: $out"
  fi
}

install_app &
