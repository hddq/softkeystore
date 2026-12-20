//! Which new keys go to the software KeyMint, and how its blobs are recognised.

use std::os::unix::fs::{MetadataExt, OpenOptionsExt};
use std::sync::Mutex;
use std::time::SystemTime;

use keymint_aidl::android::hardware::security::keymint::{
    AttestationKey::AttestationKey, KeyParameter::KeyParameter, Tag::Tag,
};
use sks_ta::{Identity, IDENTITY_LEN};

/// State lives with keystore2's own data, so it has keystore2's SELinux label.
pub const STATE_DIR: &str = "/data/misc/keystore/softkeystore";
const IDENTITY_FILE: &str = "/data/misc/keystore/softkeystore/identity";
/// App ids (uid % 100000, so every Android user), one per line. The module's
/// watcher writes it from the package names in `packages` (keystore2 itself
/// cannot read packages.list).
const UIDS_FILE: &str = "/data/misc/keystore/softkeystore/appids";

/// Prefix on every blob the software KeyMint hands to keystore2. keystore2
/// stores blobs opaquely, so later operations on a key can be routed by it.
const MARKER: &[u8] = b"SKSkey\x00\x01";

pub fn mark(blob: Vec<u8>) -> Vec<u8> {
    let mut out = Vec::with_capacity(MARKER.len() + blob.len());
    out.extend_from_slice(MARKER);
    out.extend_from_slice(&blob);
    out
}

/// The software KeyMint's own blob, if `blob` is one of ours.
pub fn unmark(blob: &[u8]) -> Option<&[u8]> {
    blob.strip_prefix(MARKER)
}

/// Why a key must stay on the hardware, or None if it may be created in software.
pub fn hardware_reason(params: &[KeyParameter], attest: Option<&AttestationKey>) -> Option<&'static str> {
    if attest.is_some() {
        return Some("signed by an attestation key");
    }
    for p in params {
        let reason = match p.tag {
            Tag::ATTESTATION_CHALLENGE => "attestation requested",
            Tag::USER_SECURE_ID => "bound to user authentication",
            Tag::UNLOCKED_DEVICE_REQUIRED => "unlocked-device-required",
            Tag::ROLLBACK_RESISTANCE => "rollback resistance",
            Tag::EARLY_BOOT_ONLY => "early-boot-only",
            Tag::TRUSTED_USER_PRESENCE_REQUIRED => "trusted user presence",
            Tag::TRUSTED_CONFIRMATION_REQUIRED => "trusted confirmation",
            Tag::DEVICE_UNIQUE_ATTESTATION => "device-unique attestation",
            Tag::STORAGE_KEY => "storage key",
            _ => continue,
        };
        return Some(reason);
    }
    None
}

/// Android app uids (any user) are uid % 100000 in [10000, 20000).
fn is_app_uid(uid: u32) -> bool {
    (10_000..20_000).contains(&(uid % 100_000))
}

struct UidCache {
    mtime: Option<SystemTime>,
    uids: Vec<u32>,
}

static UIDS: Mutex<UidCache> = Mutex::new(UidCache { mtime: None, uids: Vec::new() });

/// Whether `uid` is configured to use the software KeyMint. Re-reads the
/// config when it changes, so edits apply without restarting keystore2.
pub fn uid_enabled(uid: u32) -> bool {
    if !is_app_uid(uid) {
        return false;
    }
    let mut cache = UIDS.lock().unwrap_or_else(|e| e.into_inner());
    let mtime = std::fs::metadata(UIDS_FILE).and_then(|m| m.modified()).ok();
    if mtime != cache.mtime {
        cache.uids = std::fs::read_to_string(UIDS_FILE)
            .unwrap_or_default()
            .lines()
            .filter_map(|l| l.trim().parse().ok())
            .collect();
        cache.mtime = mtime;
    }
    cache.uids.contains(&(uid % 100_000))
}

/// Loads the identity, creating a fresh one on first use.
pub fn load_or_create_identity() -> Result<Identity, String> {
    match std::fs::read(IDENTITY_FILE) {
        Ok(bytes) => {
            let bytes: [u8; IDENTITY_LEN] = bytes
                .try_into()
                .map_err(|b: Vec<u8>| format!("{IDENTITY_FILE}: {} bytes, want {IDENTITY_LEN}", b.len()))?;
            Ok(Identity::from_bytes(&bytes))
        }
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
            std::fs::create_dir_all(STATE_DIR).map_err(|e| format!("{STATE_DIR}: {e}"))?;
            let id = Identity::generate().map_err(|e| format!("generate identity: {e}"))?;
            // Write a temporary file, then link() it into place: never a
            // truncated identity, and never one that replaces an identity the
            // `softkeystore` command created at the same moment.
            let tmp = format!("{IDENTITY_FILE}.tmp{}", std::process::id());
            let _ = std::fs::remove_file(&tmp);
            {
                use std::io::Write;
                let mut f = std::fs::OpenOptions::new()
                    .write(true)
                    .create(true)
                    .truncate(true)
                    .mode(0o600)
                    .open(&tmp)
                    .map_err(|e| format!("{tmp}: {e}"))?;
                f.write_all(&id.to_bytes()).and_then(|_| f.sync_all()).map_err(|e| format!("{tmp}: {e}"))?;
            }
            let linked = std::fs::hard_link(&tmp, IDENTITY_FILE);
            let _ = std::fs::remove_file(&tmp);
            match linked {
                Ok(()) => Ok(id),
                Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => load_or_create_identity(),
                Err(e) => Err(format!("{IDENTITY_FILE}: {e}")),
            }
        }
        Err(e) => Err(format!("{IDENTITY_FILE}: {e}")),
    }
}

/// Why the software KeyMint could not start, for the app; absent when it is
/// fine. The module removes it whenever it injects a new keystore2.
const ERROR_FILE: &str = "/data/misc/keystore/softkeystore/error";

pub fn record_error(error: Option<&str>) {
    match error {
        Some(e) => {
            let _ = std::fs::write(ERROR_FILE, format!("{}\n", e.replace('\n', " ")));
        }
        None => {
            let _ = std::fs::remove_file(ERROR_FILE);
        }
    }
}

/// Size and owner of the identity file, for the startup log line.
pub fn identity_summary() -> String {
    match std::fs::metadata(IDENTITY_FILE) {
        Ok(m) => format!("{IDENTITY_FILE} ({} bytes, uid {})", m.len(), m.uid()),
        Err(_) => format!("{IDENTITY_FILE} (absent; created on first software key)"),
    }
}
