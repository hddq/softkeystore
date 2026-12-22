# Shared by the module scripts. Sourced with MODDIR set.
CONF_DIR=${CONF_DIR:-/data/adb/softkeystore}
PACKAGES=${PACKAGES:-$CONF_DIR/packages}
PACKAGES_LIST=${PACKAGES_LIST:-/data/system/packages.list}
STATE_DIR=${STATE_DIR:-/data/misc/keystore/softkeystore}
APPIDS=${APPIDS:-$STATE_DIR/appids}
# Written by the library when its software KeyMint cannot start (see policy.rs).
ERROR_FILE=${ERROR_FILE:-$STATE_DIR/error}
LIB=$MODDIR/lib/libsks_keystore.so
INJECT=$MODDIR/bin/sks-inject
SELF_PKG=org.hddq.softkeystore

log() { /system/bin/log -t softkeystore-module "$*"; }

package_ready() {
  service check package | grep -q ': found'
}

# keystore2 cannot read packages.list, so resolve package names to app ids
# here. Rewrites the file only when the result changes.
#
# Config syntax in $PACKAGES (one entry per line, # starts a comment):
#   *             include all third-party (user-installed) apps except SELF_PKG
#   !package.name exclude a package when * is active
#   package.name  explicitly include a package
sync_appids() {
  [ -f "$PACKAGES" ] || return 0
  if awk '
    {
      sub(/#.*/, "")
      gsub(/^[ \t\r]+|[ \t\r]+$/, "")
      if ($0 == "*") { found = 1; exit }
    }
    END { exit(found ? 0 : 1) }
  ' "$PACKAGES"; then
    # PackageManagerService is not up yet during post-fs-data; leave the
    # existing appids file intact until service.sh runs once it is ready.
    package_ready || return 1
    # Every user (profile) by name: without --user, Android 12 lists only the main one.
    users=$(pm list users 2>/dev/null | sed -n 's/.*UserInfo{\([0-9]*\):.*/\1/p')
    [ -n "$users" ] || return 1
    user_pkgs=$(for u in $users; do cmd package list packages -3 --user "$u" || exit 1; done 2>/dev/null) || return 1
    new=$(printf '%s\n' "$user_pkgs" | awk -v self="$SELF_PKG" -v cfg="$PACKAGES" -v plist="$PACKAGES_LIST" '
      BEGIN {
        exc[self] = 1
        while ((getline line < cfg) > 0) {
          sub(/#.*/, "", line)
          gsub(/^[ \t\r]+|[ \t\r]+$/, "", line)
          if (line == "" || line == "*") continue
          if (substr(line, 1, 1) == "!") {
            pkg = substr(line, 2)
            gsub(/^[ \t\r]+|[ \t\r]+$/, "", pkg)
            if (pkg != "") exc[pkg] = 1
          } else {
            inc[line] = 1
          }
        }
        close(cfg)
      }
      FILENAME != plist {
        sub(/\r$/, "")
        if (sub(/^package:/, "") && $0 != "" && !($0 in exc)) inc[$0] = 1
        next
      }
      $1 in inc && !($1 in exc) { print $2 % 100000 }
    ' - "$PACKAGES_LIST" | sort -un)
  else
    new=$(awk -v plist="$PACKAGES_LIST" '
      FILENAME != plist {
        sub(/#.*/, "")
        gsub(/^[ \t\r]+|[ \t\r]+$/, "")
        if ($0 != "" && substr($0, 1, 1) != "!") inc[$0] = 1
        next
      }
      $1 in inc { print $2 % 100000 }
    ' "$PACKAGES" "$PACKAGES_LIST" | sort -un)
  fi
  old=$(cat "$APPIDS" 2>/dev/null)
  # Unchanged: still restore the label, in case an earlier attempt failed after the mv.
  [ -f "$APPIDS" ] && [ "$new" = "$old" ] && { restorecon "$APPIDS"; return; }
  # Fail if any step fails, so the watcher tries again instead of trusting a stale file.
  if ! { printf '%s\n' "$new" > "$APPIDS.tmp" &&
    chown keystore:keystore "$APPIDS.tmp" &&
    chmod 600 "$APPIDS.tmp" &&
    mv -f "$APPIDS.tmp" "$APPIDS" &&
    restorecon "$APPIDS"; }; then
    rm -f "$APPIDS.tmp"
    log "writing app ids failed"
    return 1
  fi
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
