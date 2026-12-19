//! Redirects one imported function of the main executable by patching its GOT
//! slot. keystore2 links its binder client statically, so the KeyMint calls we
//! care about all go through the executable's own import of `AIBinder_transact`.

use std::ffi::{c_int, c_void, CStr};

const PT_DYNAMIC: u32 = 2;
const DT_NULL: i64 = 0;
const DT_PLTRELSZ: i64 = 2;
const DT_STRTAB: i64 = 5;
const DT_SYMTAB: i64 = 6;
const DT_RELA: i64 = 7;
const DT_RELASZ: i64 = 8;
const DT_JMPREL: i64 = 23;

#[cfg(target_arch = "aarch64")]
const RELOC_TYPES: [u32; 2] = [1026 /* JUMP_SLOT */, 1025 /* GLOB_DAT */];
#[cfg(target_arch = "x86_64")]
const RELOC_TYPES: [u32; 2] = [7 /* JUMP_SLOT */, 6 /* GLOB_DAT */];

#[repr(C)]
struct Dyn {
    tag: i64,
    val: u64,
}

#[repr(C)]
struct Rela {
    offset: u64,
    info: u64,
    addend: i64,
}

#[repr(C)]
struct Sym {
    name: u32,
    info: u8,
    other: u8,
    shndx: u16,
    value: u64,
    size: u64,
}

struct Found {
    slots: Vec<usize>,
}

struct Request<'a> {
    symbol: &'a CStr,
    exe: &'a [u8],
    found: Option<Found>,
}

unsafe extern "C" fn visit(info: *mut libc::dl_phdr_info, _size: usize, data: *mut c_void) -> c_int {
    // Safety: dl_iterate_phdr passes a valid info struct and our own `data`.
    let (info, req) = unsafe { (&*info, &mut *(data as *mut Request)) };
    // bionic does not list the executable first, so match it by path.
    if info.dlpi_name.is_null() || unsafe { CStr::from_ptr(info.dlpi_name) }.to_bytes() != req.exe {
        return 0;
    }
    let bias = info.dlpi_addr as usize;
    // Safety: dlpi_phdr points at dlpi_phnum program headers.
    let phdrs = unsafe { std::slice::from_raw_parts(info.dlpi_phdr, info.dlpi_phnum as usize) };
    let Some(dynamic) = phdrs.iter().find(|p| p.p_type == PT_DYNAMIC) else {
        return 1;
    };
    let (mut strtab, mut symtab, mut jmprel, mut pltrelsz, mut rela, mut relasz) = (0, 0, 0, 0, 0, 0);
    let mut d = (bias + dynamic.p_vaddr as usize) as *const Dyn;
    // Safety: the dynamic section is mapped and DT_NULL-terminated.
    unsafe {
        while (*d).tag != DT_NULL {
            let v = (*d).val as usize;
            match (*d).tag {
                DT_STRTAB => strtab = bias + v,
                DT_SYMTAB => symtab = bias + v,
                DT_JMPREL => jmprel = bias + v,
                DT_PLTRELSZ => pltrelsz = v,
                DT_RELA => rela = bias + v,
                DT_RELASZ => relasz = v,
                _ => {}
            }
            d = d.add(1);
        }
    }
    let mut slots = Vec::new();
    for (table, size) in [(jmprel, pltrelsz), (rela, relasz)] {
        if table == 0 || strtab == 0 || symtab == 0 {
            continue;
        }
        let n = size / std::mem::size_of::<Rela>();
        // Safety: the table spans `size` bytes of mapped Rela entries.
        let relas = unsafe { std::slice::from_raw_parts(table as *const Rela, n) };
        for r in relas {
            if !RELOC_TYPES.contains(&(r.info as u32)) {
                continue;
            }
            let sym_index = (r.info >> 32) as usize;
            // Safety: indices come from the module's own relocation table.
            let name = unsafe {
                let sym = &*(symtab as *const Sym).add(sym_index);
                CStr::from_ptr((strtab + sym.name as usize) as *const _)
            };
            if name == req.symbol {
                slots.push(bias + r.offset as usize);
            }
        }
    }
    req.found = Some(Found { slots });
    1 // found the executable; stop
}

/// GOT slots of `symbol` in the main executable (empty if it is not imported).
pub fn main_exe_slots(symbol: &CStr) -> Vec<usize> {
    let exe = std::fs::read_link("/proc/self/exe").unwrap_or_default();
    let exe = exe.as_os_str().as_encoded_bytes();
    let mut req = Request { symbol, exe, found: None };
    // Safety: `visit` only touches `req` through the data pointer.
    unsafe { libc::dl_iterate_phdr(Some(visit), &mut req as *mut _ as *mut c_void) };
    req.found.map(|f| f.slots).unwrap_or_default()
}

/// Stores `value` into a GOT slot.
///
/// # Safety
/// `slot` must come from [`main_exe_slots`], and `value` must have the
/// signature of the symbol it replaces.
pub unsafe fn patch(slot: usize, value: usize) -> bool {
    let page = unsafe { libc::sysconf(libc::_SC_PAGESIZE) } as usize;
    let start = (slot & !(page - 1)) as *mut c_void;
    // Safety: the slot lies in the executable's mapped (RELRO) GOT; its page is
    // made writable just for the store, then read-only again.
    unsafe {
        if libc::mprotect(start, page, libc::PROT_READ | libc::PROT_WRITE) != 0 {
            return false;
        }
        std::ptr::write_volatile(slot as *mut usize, value);
        libc::mprotect(start, page, libc::PROT_READ);
    }
    true
}
