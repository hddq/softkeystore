//! keystore2 caches its KeyMint proxy at boot, before we are injected, so we
//! redirect at transaction time instead: `AIBinder_transact` on the real
//! KeyMint proxy is re-dispatched to our local `IKeyMintDevice`, which wraps
//! that proxy. Our own calls into the real HAL are not affected, because only
//! the executable's import is patched, not ours.

use std::collections::HashMap;
use std::ffi::CStr;
use std::sync::{Mutex, OnceLock};

use binder::binder_impl::IBinderInternal;
use binder::unstable_api::{new_spibinder, AsNative};
use binder::{BinderFeatures, SpIBinder};
use binder_ndk_sys::{AIBinder, AParcel};
use keymint_aidl::android::hardware::security::keymint::IKeyMintDevice::{
    transactions, BnKeyMintDevice, IKeyMintDevice,
};

use crate::log::{error, info, warning};
use crate::router::Router;

type TransactFn = unsafe extern "C" fn(
    *mut AIBinder,
    u32,
    *mut *mut AParcel,
    *mut *mut AParcel,
    u32,
) -> binder_ndk_sys::binder_status_t;

static REAL_TRANSACT: OnceLock<TransactFn> = OnceLock::new();
/// Real KeyMint proxy address -> our local device wrapping it. Never freed:
/// keystore2 holds its proxies for the life of the process.
static LOCALS: Mutex<Option<HashMap<usize, SpIBinder>>> = Mutex::new(None);

const KEYMINT_DESCRIPTOR: &CStr = c"android.hardware.security.keymint.IKeyMintDevice";

fn is_redirected(code: u32) -> bool {
    [
        transactions::r#generateKey,
        transactions::r#importKey,
        transactions::r#importWrappedKey,
        transactions::r#upgradeKey,
        transactions::r#deleteKey,
        transactions::r#begin,
        transactions::r#convertStorageKeyToEphemeral,
        transactions::r#getKeyCharacteristics,
    ]
    .contains(&code)
}

/// True for keystore2's handle on a KeyMint device: a proxy to the HAL
/// service, or on Keymaster 4.x devices the local km_compat wrapper keystore2
/// hosts itself. Our own local devices are excluded.
/// Safety: `binder` must be a valid AIBinder.
unsafe fn is_keymint_device(binder: *mut AIBinder) -> bool {
    if is_ours(binder) {
        return false;
    }
    unsafe {
        let class = binder_ndk_sys::AIBinder_getClass(binder);
        if class.is_null() {
            return false;
        }
        let desc = binder_ndk_sys::AIBinder_Class_getDescriptor(class);
        !desc.is_null() && CStr::from_ptr(desc) == KEYMINT_DESCRIPTOR
    }
}

/// Our local devices, by address.
static OURS: Mutex<Vec<usize>> = Mutex::new(Vec::new());

fn is_ours(binder: *mut AIBinder) -> bool {
    OURS.lock().unwrap_or_else(|e| e.into_inner()).contains(&(binder as usize))
}

/// Returns the local device for `proxy`, creating it on first use.
/// Safety: `proxy` must be a valid KeyMint proxy AIBinder.
unsafe fn local_for(proxy: *mut AIBinder) -> Option<*mut AIBinder> {
    let mut guard = LOCALS.lock().unwrap_or_else(|e| e.into_inner());
    let map = guard.get_or_insert_with(HashMap::new);
    if let Some(local) = map.get_mut(&(proxy as usize)) {
        return Some(local.as_native_mut());
    }
    // Safety: new_spibinder adopts one strong reference, which we add first.
    let real = unsafe {
        binder_ndk_sys::AIBinder_incStrong(proxy);
        new_spibinder(proxy)?
    };
    let real: binder::Strong<dyn IKeyMintDevice> = match real.into_interface() {
        Ok(r) => r,
        Err(e) => {
            error!("cannot wrap KeyMint proxy {proxy:p}: {e:?}");
            return None;
        }
    };
    let device = BnKeyMintDevice::new_binder(Router::new(real), BinderFeatures::default());
    let mut local = device.as_binder();
    let ptr = local.as_native_mut();
    info!("wrapping KeyMint proxy {proxy:p} with local device {ptr:p}");
    map.insert(proxy as usize, local);
    OURS.lock().unwrap_or_else(|e| e.into_inner()).push(ptr as usize);
    Some(ptr)
}

/// Re-issues the transaction on `local`: a fresh parcel with `local`'s
/// interface header, followed by the original arguments.
/// Safety: arguments as for AIBinder_transact.
unsafe fn redirect(
    real: TransactFn,
    local: *mut AIBinder,
    proxy: *mut AIBinder,
    code: u32,
    input: *mut *mut AParcel,
    output: *mut *mut AParcel,
    flags: u32,
) -> binder_ndk_sys::binder_status_t {
    unsafe {
        let mut mine: *mut AParcel = std::ptr::null_mut();
        if binder_ndk_sys::AIBinder_prepareTransaction(local, &mut mine) != 0 {
            return real(proxy, code, input, output, flags);
        }
        let header = binder_ndk_sys::AParcel_getDataSize(mine);
        let total = binder_ndk_sys::AParcel_getDataSize(*input);
        if total < header || binder_ndk_sys::AParcel_appendFrom(*input, mine, header, total - header) != 0 {
            binder_ndk_sys::AParcel_delete(mine);
            return real(proxy, code, input, output, flags);
        }
        let status = real(local, code, &mut mine, output, flags); // consumes `mine`
        // AIBinder_transact owns (and deletes) its input parcel.
        binder_ndk_sys::AParcel_delete(*input);
        *input = std::ptr::null_mut();
        status
    }
}

unsafe extern "C" fn hooked_transact(
    binder: *mut AIBinder,
    code: u32,
    input: *mut *mut AParcel,
    output: *mut *mut AParcel,
    flags: u32,
) -> binder_ndk_sys::binder_status_t {
    let real = *REAL_TRANSACT.get().expect("hook installed without original");
    unsafe {
        if !input.is_null() && !(*input).is_null() && is_redirected(code) && is_keymint_device(binder) {
            if let Some(local) = local_for(binder) {
                return redirect(real, local, binder, code, input, output, flags);
            }
        }
        real(binder, code, input, output, flags)
    }
}

pub fn install() -> bool {
    let slots = crate::got::main_exe_slots(c"AIBinder_transact");
    let Some(&first) = slots.first() else {
        error!("keystore2 does not import AIBinder_transact; nothing hooked");
        return false;
    };
    // The real function comes from the linker, not from the slot: a slot read
    // before keystore2 finished relocating (or one someone else already hooked)
    // holds something else, and calling that would crash keystore2.
    // Safety: plain dlsym lookup of a NUL-terminated name.
    let real = unsafe { libc::dlsym(libc::RTLD_DEFAULT, c"AIBinder_transact".as_ptr()) } as usize;
    for slot in &slots {
        // Safety: the slot is in the executable's mapped GOT.
        let current = unsafe { *(*slot as *const usize) };
        if current != real {
            error!("GOT slot {slot:#x} holds {current:#x}, not AIBinder_transact ({real:#x}); not hooking");
            return false;
        }
    }
    let _ = first;
    // Safety: `real` is AIBinder_transact.
    let original: TransactFn = unsafe { std::mem::transmute(real) };
    if REAL_TRANSACT.set(original).is_err() {
        warning!("hook already installed");
        return true;
    }
    for slot in &slots {
        // Safety: hooked_transact has AIBinder_transact's signature.
        if !unsafe { crate::got::patch(*slot, hooked_transact as usize) } {
            error!("cannot patch GOT slot {slot:#x}");
            return false;
        }
    }
    info!("hooked AIBinder_transact in {} GOT slot(s)", slots.len());
    true
}
