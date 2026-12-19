# softkeystore

Work in progress. A root module that serves selected apps' Android Keystore keys
from a software KeyMint instead of the hardware TEE, so those keys can be backed
up and restored together with the app's data.

## Status

Development spike. `crates/sks-keystore` is injected into `keystore2` and hooks its
`AIBinder_transact` import. New keys of enabled apps are created in an in-process
software KeyMint (`crates/sks-ta`: AOSP's `kmr-ta` on the device's BoringSSL, via
AOSP's `kmr-hal`), unless they need the hardware (attestation, user-auth binding,
unlocked-device-required, rollback resistance, ...). Everything else, and every
existing hardware key, goes to the real KeyMint.

The software KeyMint's only secret is a 96-byte identity file; the root of trust,
OS version and patch levels it binds into blobs are constants. A key exported
from one phone (keystore2 database rows) plus the identity opens on another:
tested from LineageOS 22.2 (Android 15, Keymaster 4.1) to 24.0 (Android 17,
KeyMint).

## Building

```sh
nix develop
./scripts/build.sh arm64-v8a -p sks-keystore -p sks-cli
```

## Installing

Flash `out/softkeystore-*.zip` (`./scripts/package.sh`, or the CI artifact) with
Magisk and reboot. List package names, one per line, in
`/data/adb/softkeystore/packages`; their new keys are created in the software
KeyMint from then on (changes apply within about 2 seconds).

The identity that protects all software keys is
`/data/misc/keystore/softkeystore/identity`. Back it up. Removing or disabling
the module while apps hold software keys makes those keys unreadable.

## Development on a phone

`scripts/dev-inject.sh <adb-serial>` restarts keystore2 and loads the freshly
built library into it. Nothing is installed persistently; a reboot undoes it.


## The `softkeystore` command

The module installs `/system/bin/softkeystore` (run as root):

```
softkeystore status [--user N] [package...]          # "package software hardware"
softkeystore export [--user N] <file> (--all | package...)
softkeystore import [--user N] <file> [package...]
softkeystore identity export <file>
softkeystore identity import <file> [--force]
```

Restoring onto a new phone: install the module and reboot, then
`identity import` (refused once software keys exist), reinstall each app,
`import` its keys, restore its data. The keys file format is documented in
`crates/sks-cli/src/keys.rs`. It holds encrypted blobs only and is useless
without the identity.

## Companion app

`app/` (Kotlin, Compose, Material 3 Expressive) is shipped inside the module
zip and installed by the module after boot, so app and module always come from
the same commit. It switches apps between the software keystore and hardware,
shows key counts, and exports or imports the identity (optionally
password-protected: PBKDF2-HMAC-SHA256 + AES-256-GCM, format in
`app/src/main/java/org/hddq/softkeystore/data/IdentityFile.kt`).

Build: `nix develop -c ./gradlew :app:assembleRelease`. Builds are signed with
the committed development key `app/dev.keystore`; release signing comes later.
