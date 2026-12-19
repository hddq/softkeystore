# Vendored third-party sources

All taken from the `android17-release` branch.

| Path | Upstream | Commit | License |
|---|---|---|---|
| `binder/` | platform/frameworks/native `libs/binder/rust` | ae266dcb706d083868578cfedce381ef44488a07 | Apache-2.0 |
| `aidl/keymint-V5` | platform/hardware/interfaces `security/keymint/aidl/aidl_api/android.hardware.security.keymint/5` (frozen) | 0162af698935100a590b7359581ac8b1b80693e5 | Apache-2.0 |
| `aidl/secureclock-V1` | platform/hardware/interfaces `security/secureclock/aidl/aidl_api/android.hardware.security.secureclock/1` (frozen) | 0162af698935100a590b7359581ac8b1b80693e5 | Apache-2.0 |

Copied unmodified unless listed below.

Local changes:
- `binder/sys/build.rs`: pass a versioned `--target=<triple><api>` to bindgen (NDK r30 rejects unversioned triples). API level from `ANDROID_API_LEVEL`, default 31.
- `binder/Cargo.toml`, `binder/sys/Cargo.toml`: upstream's Cargo manifests are stale compared with `Android.bp`; rewritten to declare the `std` / `kernel_ipc` features Soong enables and the `libc` dependency of the sys crate.
- `binder/sys/build.rs`: the bindgen flags from `Android.bp` (`--use-core`, `--ctypes-prefix ::core::ffi`, `sockaddr` from libc, blocklisted function-name-map APIs).
- `binder/src/native.rs`: the no-std/Trusty `on_shell_command` was also compiled under `android_ndk`, where the trait has no such method.
- `binder/src/proxy.rs`: `set_inherit_rt` is a no-op under `android_ndk` (`AIBinder_setInheritRt` is a platform API).
- `binder/Cargo.toml`: add `static_assertions` and `log`, which the sources use.
