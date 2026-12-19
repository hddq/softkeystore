//! Minimal logcat output (tag `softkeystore`).

use std::ffi::{c_char, c_int, CString};

#[link(name = "log")]
extern "C" {
    fn __android_log_write(prio: c_int, tag: *const c_char, text: *const c_char) -> c_int;
}

pub const INFO: c_int = 4;
pub const WARN: c_int = 5;
pub const ERROR: c_int = 6;

pub fn write(prio: c_int, msg: &str) {
    let text = CString::new(msg.replace('\0', "\\0")).unwrap_or_default();
    // Safety: both pointers are valid NUL-terminated strings for the call.
    unsafe { __android_log_write(prio, c"softkeystore".as_ptr(), text.as_ptr()) };
}

macro_rules! info { ($($t:tt)*) => { $crate::log::write($crate::log::INFO, &format!($($t)*)) } }
macro_rules! warning { ($($t:tt)*) => { $crate::log::write($crate::log::WARN, &format!($($t)*)) } }
macro_rules! error { ($($t:tt)*) => { $crate::log::write($crate::log::ERROR, &format!($($t)*)) } }
pub(crate) use {error, info, warning};
