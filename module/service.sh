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
