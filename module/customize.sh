# Magisk install script.
set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/bin/sks-inject" 0 0 0755
set_perm "$MODPATH/system/bin/softkeystore" 0 0 0755
CONF=/data/adb/softkeystore
mkdir -p $CONF
[ -f $CONF/packages ] || printf '# One package name per line. New keys of these apps are created\n# in the software KeyMint; applied within a few seconds.\n# Use * to include all user apps (including newly installed ones),\n# and !package.name to exclude an app.\n' > $CONF/packages
ui_print "- Apps to serve: $CONF/packages"
ui_print "- Never disable or remove this module while apps use"
ui_print "  software keys: those keys become unreadable."
