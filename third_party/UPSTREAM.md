# Vendored third-party sources

All taken from the `android17-release` branch.

| Path | Upstream | Commit | License |
|---|---|---|---|
| `binder/` | platform/frameworks/native `libs/binder/rust` | ae266dcb706d083868578cfedce381ef44488a07 | Apache-2.0 |
| `aidl/keymint-V5` | platform/hardware/interfaces `security/keymint/aidl/aidl_api/android.hardware.security.keymint/5` (frozen) | 0162af698935100a590b7359581ac8b1b80693e5 | Apache-2.0 |
| `aidl/secureclock-V1` | platform/hardware/interfaces `security/secureclock/aidl/aidl_api/android.hardware.security.secureclock/1` (frozen) | 0162af698935100a590b7359581ac8b1b80693e5 | Apache-2.0 |
| `aidl/rkp-V3` | platform/hardware/interfaces `security/rkp/aidl/aidl_api/android.hardware.security.rkp/3` (frozen) | 0162af698935100a590b7359581ac8b1b80693e5 | Apache-2.0 |
| `aidl/sharedsecret-V1` | platform/hardware/interfaces `security/sharedsecret/aidl/aidl_api/android.hardware.security.sharedsecret/1` (frozen) | 0162af698935100a590b7359581ac8b1b80693e5 | Apache-2.0 |
| `keymint/` | platform/system/keymint (android17-release): common, derive, wire, ta, boringssl | cfeefc94bf8c4f19d19dca193d376a1fc05e8e3e | Apache-2.0 |
| `boringssl/include` | boringssl (headers only; the library is the device's own `libcrypto.so`) | 922245af6eda11b3f101ab5f542093eb5e7d1a74 | see `boringssl/LICENSE` |
| `teesim-injector/` | JingMatrix/TEESimulator `injector/` (main.cpp, utils.cpp, include/) | 83f75fceda18c771052a8066723881c8dab955b6 | GPL-3.0 |
| `lsplt/` | JingMatrix/LSPlt `lsplt/src/main/jni` | 9df80d48ac9084d614c2c81a52614ed78a434a9d | LGPL-3.0 |

Copied unmodified unless listed below.

Local changes:
- `binder/sys/build.rs`: pass a versioned `--target=<triple><api>` to bindgen (NDK r30 rejects unversioned triples). API level from `ANDROID_API_LEVEL`, default 31.
- `binder/Cargo.toml`, `binder/sys/Cargo.toml`: upstream's Cargo manifests are stale compared with `Android.bp`; rewritten to declare the `std` / `kernel_ipc` features Soong enables and the `libc` dependency of the sys crate.
- `binder/sys/build.rs`: the bindgen flags from `Android.bp` (`--use-core`, `--ctypes-prefix ::core::ffi`, `sockaddr` from libc, blocklisted function-name-map APIs).
- `binder/src/native.rs`: the no-std/Trusty `on_shell_command` was also compiled under `android_ndk`, where the trait has no such method.
- `binder/src/proxy.rs`: `set_inherit_rt` is a no-op under `android_ndk` (`AIBinder_setInheritRt` is a platform API).
- `binder/Cargo.toml`: add `static_assertions` and `log`, which the sources use.



Local changes in `keymint/` (adapted from TEESimulator's `rust/patches`, GPL-3.0):
- `boringssl/src/{hmac,aes_cmac,lib}.rs`: build against BoringSSL through `openssl-sys` instead of Soong's `bssl-sys` (no narrowing cast for `HMAC_Init_ex`, AES-CMAC enabled).
- `boringssl/src/ec.rs`: parse EC private keys with `EC_KEY_parse_private_key` and the expected group, as Android's rust-openssl fork does.
- `hal/` (kmr-hal, from the same commit): added a `Cargo.toml` (upstream has Soong only) with the `hal_v2`..`hal_v5` features of `libkmr_hal`; `register_binder_services` (servicemanager is not an NDK API) is behind a `service` feature that is off. All four AIDL modules come from the single `keymint-aidl` crate, so `src/hal.rs` takes `rkp`, `secureclock` and `sharedsecret` from it. `src/env.rs` reads system properties with `__system_property_get` instead of AOSP's `rustutils`.
- `teesim-injector/log.cpp`: new; replaces TEESimulator's `common/log_context.cpp` (logging only).
