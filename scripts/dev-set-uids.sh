#!/system/bin/sh
# Runs on the phone as root (development only): enable the software KeyMint for these app uids.
D=/data/misc/keystore/softkeystore
mkdir -p $D
printf '%s\n' "$@" > $D/uids
chown -R keystore:keystore $D
chmod 700 $D; chmod 600 $D/uids
restorecon -R $D
ls -laZ $D
