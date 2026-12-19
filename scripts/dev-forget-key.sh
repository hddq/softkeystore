#!/system/bin/sh
# Runs on the phone as root (development only): delete all keystore2 keys of
# app uid $1, with keystore2 stopped so the database is not in use.
U=$1
DB=/data/misc/keystore/persistent.sqlite
stop keystore2
sqlite3 $DB "delete from keyparameter where keyentryid in (select id from keyentry where domain=0 and namespace=$U);
 delete from keymetadata where keyentryid in (select id from keyentry where domain=0 and namespace=$U);
 delete from blobmetadata where blobentryid in (select b.id from blobentry b join keyentry k on k.id=b.keyentryid where k.domain=0 and k.namespace=$U);
 delete from blobentry where keyentryid in (select id from keyentry where domain=0 and namespace=$U);
 delete from keyentry where domain=0 and namespace=$U;"
start keystore2
while [ -z "$(pidof keystore2)" ]; do sleep 0.2; done
