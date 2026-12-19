//! Generated bindings for the frozen AIDL interfaces under `third_party/aidl`:
//! `android.hardware.security.keymint` (V5), `.rkp` (V3, same Java package),
//! `.secureclock` (V1) and `.sharedsecret` (V1).
#![allow(
    non_camel_case_types,
    non_snake_case,
    non_upper_case_globals,
    missing_docs,
    unused_imports,
    unused_qualifications,
    deprecated,
    clippy::all
)]

extern crate alloc;

include!(concat!(env!("OUT_DIR"), "/aidl.rs"));

/// The layout Soong-built AIDL crates expose (`<crate>::aidl::android::...`).
pub mod aidl {
    pub use super::android;
}
