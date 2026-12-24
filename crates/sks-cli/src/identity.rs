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

/// Returns the SHA-256 hex digest of the installed identity, without creating one.
pub fn fingerprint() -> Result<String, String> {
    let bytes = read()?.ok_or("no identity yet")?;
    if bytes.len() != IDENTITY_LEN {
        return Err(format!("{IDENTITY_FILE} is {} bytes, want {IDENTITY_LEN}", bytes.len()));
    }
    Ok(hex(&sha256(&bytes)))
}

fn hex(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        use std::fmt::Write as _;
        let _ = write!(out, "{b:02x}");
    }
    out
}

/// FIPS 180-4 SHA-256.
fn sha256(data: &[u8]) -> [u8; 32] {
    const K: [u32; 64] = [
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
        0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
        0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
    ];
    let mut h: [u32; 8] = [
        0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
        0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
    ];

    let bit_len = (data.len() as u64) * 8;
    let mut padded = Vec::with_capacity((data.len() + 9 + 63) & !63);
    padded.extend_from_slice(data);
    padded.push(0x80);
    while padded.len() % 64 != 56 {
        padded.push(0);
    }
    padded.extend_from_slice(&bit_len.to_be_bytes());

    for block in padded.chunks_exact(64) {
        let mut w = [0u32; 64];
        for i in 0..16 {
            w[i] = u32::from_be_bytes(block[4 * i..4 * i + 4].try_into().unwrap());
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16].wrapping_add(s0).wrapping_add(w[i - 7]).wrapping_add(s1);
        }

        let [mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut hh] = h;
        for i in 0..64 {
            let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
            let ch = (e & f) ^ ((!e) & g);
            let t1 = hh.wrapping_add(s1).wrapping_add(ch).wrapping_add(K[i]).wrapping_add(w[i]);
            let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
            let maj = (a & b) ^ (a & c) ^ (b & c);
            let t2 = s0.wrapping_add(maj);

            hh = g;
            g = f;
            f = e;
            e = d.wrapping_add(t1);
            d = c;
            c = b;
            b = a;
            a = t1.wrapping_add(t2);
        }
        for (dst, v) in h.iter_mut().zip([a, b, c, d, e, f, g, hh]) {
            *dst = dst.wrapping_add(v);
        }
    }

    let mut out = [0u8; 32];
    for (chunk, word) in out.chunks_exact_mut(4).zip(h) {
        chunk.copy_from_slice(&word.to_be_bytes());
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sha256_vectors() {
        assert_eq!(
            hex(&sha256(b"")),
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        );
        assert_eq!(
            hex(&sha256(b"abc")),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
        assert_eq!(
            hex(&sha256(b"abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq")),
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1"
        );
        assert_eq!(
            hex(&sha256(&[0u8; IDENTITY_LEN])),
            "2ea9ab9198d1638007400cd2c3bef1cc745b864b76011a0e1bc52180ac6452d4"
        );
    }
}
