#!/system/bin/sh
# Watcher: keeps the app id list current and re-injects whenever keystore2
# restarts (it can crash or be restarted by init at any time).
MODDIR=${0%/*}
. "$MODDIR/common.sh"

watch() {
  last_sig=""
  retry_ticks=0
  while true; do
    pid=$(pidof keystore2)
    if [ -n "$pid" ] && ! injected "$pid"; then
      # Wait until it serves binder again, then hook it straight away.
      while ! keystore2_ready; do sleep 0.05; done
      inject_into "$pid"
    fi
    sig=$(stat -c '%i %Y %s' "$PACKAGES" "$PACKAGES_LIST" 2>/dev/null)
    if [ -z "$sig" ]; then
      if [ "$retry_ticks" -le 0 ]; then
        sync_appids
        retry_ticks=10
      else
        retry_ticks=$((retry_ticks - 1))
      fi
    elif [ "$sig" != "$last_sig" ]; then
      if [ "$retry_ticks" -le 0 ]; then
        if sync_appids; then
          last_sig=$sig
        else
          retry_ticks=5
        fi
      else
        retry_ticks=$((retry_ticks - 1))
      fi
    fi
    sleep 0.2
  done
}

watch &

# Install or update the companion app shipped in this module. The app and the
# module come from the same build, so their version names match.
install_app() {
  apk=$MODDIR/softkeystore.apk
  [ -f "$apk" ] || return 0
  until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done
  want=$(sed -n 's/^version=//p' "$MODDIR/module.prop")
  have=$(dumpsys package "$SELF_PKG" 2>/dev/null | sed -n 's/^ *versionName=//p' | head -n 1)
  [ "$have" = "$want" ] && [ -n "$(pm path --user 0 "$SELF_PKG" 2>/dev/null)" ] && return 0
  if out=$(pm install -r --user 0 "$apk" 2>&1); then
    log "installed companion app $want (was ${have:-none})"
    return 0
  fi
  # A dev build over a release (or the other way round) is signed with another
  # key, or has a lower version code. The app keeps no data of its own, so
  # replace it; only its root grant has to be given again.
  case $out in
    *INSTALL_FAILED_UPDATE_INCOMPATIBLE*|*INSTALL_FAILED_VERSION_DOWNGRADE*)
      pm uninstall "$SELF_PKG" >/dev/null 2>&1
      if out=$(pm install --user 0 "$apk" 2>&1); then
        log "reinstalled companion app $want (was $have, signed or versioned differently)"
        return 0
      fi
      ;;
  esac
  log "installing companion app failed: $out"
}

install_app &
