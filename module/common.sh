# Shared by the module scripts. Sourced with MODDIR set.
CONF_DIR=/data/adb/softkeystore
PACKAGES=$CONF_DIR/packages
STATE_DIR=/data/misc/keystore/softkeystore
APPIDS=$STATE_DIR/appids
# Written by the library when its software KeyMint cannot start (see policy.rs).
ERROR_FILE=$STATE_DIR/error
LIB=$MODDIR/lib/libsks_keystore.so
INJECT=$MODDIR/bin/sks-inject

log() { /system/bin/log -t softkeystore-module "$*"; }

# keystore2 cannot read packages.list, so resolve package names to app ids
# here. Rewrites the file only when the result changes.
sync_appids() {
  [ -f "$PACKAGES" ] || return 0
  new=$(grep -v '^[[:space:]]*#' "$PACKAGES" | while read -r pkg _; do
    [ -n "$pkg" ] && awk -v p="$pkg" '$1 == p { print $2 % 100000 }' /data/system/packages.list
  done | sort -un)
  old=$(cat "$APPIDS" 2>/dev/null)
  [ "$new" = "$old" ] && return 0
  printf '%s\n' "$new" > "$APPIDS.tmp"
  chown keystore:keystore "$APPIDS.tmp"
  chmod 600 "$APPIDS.tmp"
  mv -f "$APPIDS.tmp" "$APPIDS"
  restorecon "$APPIDS"
  log "app ids: $(echo $new)"
}

prepare_state_dir() {
  mkdir -p "$CONF_DIR" "$STATE_DIR"
  [ -f "$PACKAGES" ] || : > "$PACKAGES"
  chown keystore:keystore "$STATE_DIR"
  chmod 700 "$STATE_DIR"
  restorecon -R "$STATE_DIR"
}

keystore2_ready() {
  service check android.system.keystore2.IKeystoreService/default | grep -q ': found'
}

injected() {
  grep -q libsks_keystore "/proc/$1/maps" 2>/dev/null
}

# Injects into keystore2 pid $1 unless already done. The library itself
# refuses to hook twice, so a race here is harmless.
inject_into() {
  injected "$1" && return 0
  # A new keystore2 process: an error from the previous one no longer applies.
  rm -f "$ERROR_FILE"
  if out=$("$INJECT" "$1" "$LIB" entry 2>&1); then
    log "injected into keystore2 pid $1"
  else
    log "injection into keystore2 pid $1 failed: $out"
    return 1
  fi
}
