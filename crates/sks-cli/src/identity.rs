//! The identity file: 96 bytes that protect every software key.

use std::io::Write;
use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};

pub const IDENTITY_FILE: &str = "/data/misc/keystore/softkeystore/identity";
pub const IDENTITY_LEN: usize = 96;
const KEYSTORE_UID: u32 = 1017;

/// Writes `data` to `path` via a temporary file and rename.
pub fn write_atomic(path: &str, data: &[u8], mode: u32) -> Result<(), String> {
    let tmp = format!("{path}.tmp{}", std::process::id());
    let result = (|| {
        let mut f = std::fs::OpenOptions::new()
            .write(true)
            .create_new(true)
            .mode(mode)
            .open(&tmp)?;
        f.write_all(data)?;
        f.sync_all()?;
        std::fs::rename(&tmp, path)
    })();
    if result.is_err() {
        let _ = std::fs::remove_file(&tmp);
    }
    result.map_err(|e| format!("{path}: {e}"))
}

fn random_identity() -> Result<[u8; IDENTITY_LEN], String> {
    let mut b = [0u8; IDENTITY_LEN];
    let mut filled = 0;
    while filled < b.len() {
        // Safety: writes at most the remaining length into `b`.
        let n = unsafe { libc::getrandom(b[filled..].as_mut_ptr().cast(), b.len() - filled, 0) };
        if n < 0 {
            return Err(format!("getrandom: {}", std::io::Error::last_os_error()));
        }
        filled += n as usize;
    }
    Ok(b)
}

/// Installs `bytes` as the identity, owned by keystore2 with its SELinux label.
/// With `replace` false it never overwrites one that exists (the software
/// KeyMint may create it concurrently); the existing one then wins.
fn install(bytes: &[u8; IDENTITY_LEN], replace: bool) -> Result<(), String> {
    let dir = std::path::Path::new(IDENTITY_FILE).parent().unwrap();
    std::fs::create_dir_all(dir).map_err(|e| format!("{}: {e}", dir.display()))?;
    let tmp = format!("{IDENTITY_FILE}.tmp{}", std::process::id());
    let _ = std::fs::remove_file(&tmp);
    let written = (|| {
        let mut f = std::fs::OpenOptions::new().write(true).create_new(true).mode(0o600).open(&tmp)?;
        f.write_all(bytes)?;
        f.sync_all()?;
        std::os::unix::fs::chown(&tmp, Some(KEYSTORE_UID), Some(KEYSTORE_UID))?;
        if replace {
            std::fs::rename(&tmp, IDENTITY_FILE)
        } else {
            // link() fails if the identity already exists, unlike rename().
            let r = std::fs::hard_link(&tmp, IDENTITY_FILE);
            let _ = std::fs::remove_file(&tmp);
            match r {
                Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => Ok(()),
                other => other,
            }
        }
    })();
    let _ = std::fs::remove_file(&tmp);
    written.map_err(|e| format!("{IDENTITY_FILE}: {e}"))?;
    let _ = std::process::Command::new("restorecon").arg(IDENTITY_FILE).status();
    Ok(())
}

fn read() -> Result<Option<Vec<u8>>, String> {
    match std::fs::read(IDENTITY_FILE) {
        Ok(b) => Ok(Some(b)),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(e) => Err(format!("{IDENTITY_FILE}: {e}")),
    }
}

pub fn export(file: &str) -> Result<(), String> {
    if read()?.is_none() {
        install(&random_identity()?, false)?;
        eprintln!("created a new identity");
    }
    let bytes = read()?.ok_or("identity vanished")?;
    if bytes.len() != IDENTITY_LEN {
        return Err(format!("{IDENTITY_FILE} is {} bytes, want {IDENTITY_LEN}", bytes.len()));
    }
    write_atomic(file, &bytes, 0o600)?;
    let _ = std::fs::set_permissions(file, std::fs::Permissions::from_mode(0o600));
    Ok(())
}

pub fn import(file: &str, force: bool) -> Result<(), String> {
    let bytes = std::fs::read(file).map_err(|e| format!("{file}: {e}"))?;
    let bytes: [u8; IDENTITY_LEN] = bytes
        .try_into()
        .map_err(|b: Vec<u8>| format!("{file} is {} bytes, not an identity ({IDENTITY_LEN})", b.len()))?;
    if read()?.as_deref() == Some(&bytes[..]) {
        eprintln!("identity already installed");
        return Ok(());
    }
    if !force && crate::keys::any_software_key(&crate::keys::open()?)? {
        return Err("software keys exist and would become unreadable; refusing (--force to override)".into());
    }
    install(&bytes, true)?;
    // The software KeyMint holds the identity in memory; restart keystore2 so it
    // reloads it (the module re-injects the new process within a second).
    let status = std::process::Command::new("sh")
        .args(["-c", "kill $(pidof keystore2)"])
        .status()
        .map_err(|e| format!("restart keystore2: {e}"))?;
    if !status.success() {
        return Err("identity installed, but restarting keystore2 failed; reboot to apply".into());
    }
    eprintln!("identity installed; keystore2 restarted");
    Ok(())
}
