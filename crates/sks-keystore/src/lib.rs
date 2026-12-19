//! Injected into keystore2. Routes KeyMint calls: for now every call is
//! forwarded unchanged to the real hardware KeyMint.

mod got;
mod hook;
mod log;
mod router;

use std::ffi::c_void;

/// Called once by the injector after the library is loaded into keystore2.
#[no_mangle]
pub extern "C" fn entry(_handle: *mut c_void) -> bool {
    log::info!("softkeystore {} loaded into pid {}", env!("CARGO_PKG_VERSION"), std::process::id());
    hook::install()
}
