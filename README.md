# softkeystore

Work in progress. A root module that serves selected apps' Android Keystore keys
from a software KeyMint instead of the hardware TEE, so those keys can be backed
up and restored together with the app's data.

## Status

Development spike: `crates/sks-keystore` is injected into `keystore2`, hooks its
`AIBinder_transact` import and routes every KeyMint call through a local
`IKeyMintDevice` that, for now, forwards everything to the real hardware.
Tested on LineageOS 22.2 (Android 15, Keymaster 4.1) and 24.0 (Android 17, KeyMint).

## Building

```sh
nix develop
ANDROID_API_LEVEL=31 cargo ndk -t arm64-v8a --platform 31 build --release -p sks-keystore
```

## Development on a phone

`scripts/dev-inject.sh <adb-serial>` restarts keystore2 and loads the freshly
built library into it. Nothing is installed persistently; a reboot undoes it.
It currently borrows TEESimulator's `inject` binary from `.dev/` (not committed).
