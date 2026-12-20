//! The local `IKeyMintDevice` keystore2's KeyMint calls are redirected to.
//!
//! A new key goes to the software KeyMint when its app is enabled and nothing
//! about it needs the hardware (see `policy::hardware_reason`); everything
//! else goes to the real device. Operations on an existing key follow its
//! blob: ours carry a marker, anything else is the hardware's.

use std::sync::{Mutex, OnceLock};

use binder::{Interface, Result, Status, StatusCode, Strong};
use keymint_aidl::android::hardware::security::keymint::{
    AttestationKey::AttestationKey, BeginResult::BeginResult,
    HardwareAuthToken::HardwareAuthToken, IKeyMintDevice::IKeyMintDevice,
    KeyCharacteristics::KeyCharacteristics, KeyCreationResult::KeyCreationResult,
    KeyFormat::KeyFormat, KeyMintHardwareInfo::KeyMintHardwareInfo, KeyParameter::KeyParameter,
    KeyParameterValue::KeyParameterValue, KeyPurpose::KeyPurpose, SecurityLevel::SecurityLevel,
    Tag::Tag,
};
use keymint_aidl::android::hardware::security::secureclock::TimeStampToken::TimeStampToken;

use crate::log::{error, info};
use crate::policy;

/// The one software KeyMint of this keystore2 process, once it has started.
static SOFT: OnceLock<Strong<dyn IKeyMintDevice>> = OnceLock::new();
static SOFT_INIT: Mutex<()> = Mutex::new(());

/// The software KeyMint, starting it if needed. A failed start is retried on
/// the next call and recorded for the app (`policy::record_error`), so a
/// fixed cause takes effect without restarting keystore2.
fn soft() -> Option<&'static Strong<dyn IKeyMintDevice>> {
    if let Some(d) = SOFT.get() {
        return Some(d);
    }
    let _guard = SOFT_INIT.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(d) = SOFT.get() {
        return Some(d);
    }
    match policy::load_or_create_identity().and_then(sks_ta::new_device) {
        Ok(d) => {
            info!("software KeyMint ready, identity {}", policy::identity_summary());
            policy::record_error(None);
            Some(SOFT.get_or_init(|| d))
        }
        Err(e) => {
            error!("software KeyMint unavailable: {e}");
            policy::record_error(Some(&e));
            None
        }
    }
}

/// For a blob of ours: the software device and the blob it knows.
fn ours(blob: &[u8]) -> Result<Option<(&'static Strong<dyn IKeyMintDevice>, &[u8])>> {
    match policy::unmark(blob) {
        None => Ok(None),
        Some(inner) => match soft() {
            Some(d) => Ok(Some((d, inner))),
            // Our key, but no software KeyMint: never hand it to the hardware.
            None => Err(Status::from(StatusCode::DEAD_OBJECT)),
        },
    }
}

pub struct Router {
    real: Strong<dyn IKeyMintDevice>,
    level: SecurityLevel,
}

impl Router {
    pub fn new(real: Strong<dyn IKeyMintDevice>) -> Self {
        let level = real.r#getHardwareInfo().map(|i| i.securityLevel).unwrap_or(SecurityLevel::STRONGBOX);
        info!("router for {level:?} KeyMint");
        Self { real, level }
    }

    /// The software device, if this new key should be created there.
    fn soft_for_new_key(
        &self,
        what: &str,
        params: &[KeyParameter],
        attest: Option<&AttestationKey>,
    ) -> Option<&'static Strong<dyn IKeyMintDevice>> {
        let uid = caller();
        if self.level != SecurityLevel::TRUSTED_ENVIRONMENT || !policy::uid_enabled(uid) {
            return None;
        }
        if let Some(reason) = policy::hardware_reason(params, attest) {
            info!("{what} uid={uid}: hardware ({reason})");
            return None;
        }
        soft()
    }
}

impl Interface for Router {}

fn caller() -> u32 {
    // Safety: plain FFI call with no arguments.
    unsafe { binder_ndk_sys::AIBinder_getCallingUid() }
}

/// keystore2 only stamps CREATION_DATETIME for real KeyMint HALs, not for the
/// Keymaster 4 compatibility wrapper; the software TA requires it.
fn with_creation_time(params: &[KeyParameter]) -> Vec<KeyParameter> {
    let mut v = params.to_vec();
    if !v.iter().any(|p| p.tag == Tag::CREATION_DATETIME) {
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_millis() as i64)
            .unwrap_or(0);
        v.push(KeyParameter { tag: Tag::CREATION_DATETIME, value: KeyParameterValue::DateTime(now) });
    }
    v
}

fn marked(mut r: KeyCreationResult) -> KeyCreationResult {
    r.keyBlob = policy::mark(std::mem::take(&mut r.keyBlob));
    r
}

impl IKeyMintDevice for Router {
    fn r#getHardwareInfo(&self) -> Result<KeyMintHardwareInfo> {
        self.real.r#getHardwareInfo()
    }
    fn r#addRngEntropy(&self, data: &[u8]) -> Result<()> {
        self.real.r#addRngEntropy(data)
    }
    fn r#generateKey(
        &self,
        params: &[KeyParameter],
        attest: Option<&AttestationKey>,
    ) -> Result<KeyCreationResult> {
        if let Some(soft) = self.soft_for_new_key("generateKey", params, attest) {
            let r = soft.r#generateKey(&with_creation_time(params), None).map(marked);
            info!("generateKey uid={}: software -> {}", caller(), ok(&r));
            return r;
        }
        self.real.r#generateKey(params, attest)
    }
    fn r#importKey(
        &self,
        params: &[KeyParameter],
        format: KeyFormat,
        data: &[u8],
        attest: Option<&AttestationKey>,
    ) -> Result<KeyCreationResult> {
        if let Some(soft) = self.soft_for_new_key("importKey", params, attest) {
            let r = soft.r#importKey(&with_creation_time(params), format, data, None).map(marked);
            info!("importKey uid={}: software -> {}", caller(), ok(&r));
            return r;
        }
        self.real.r#importKey(params, format, data, attest)
    }
    fn r#importWrappedKey(
        &self,
        wrapped: &[u8],
        wrapping_blob: &[u8],
        masking: &[u8],
        params: &[KeyParameter],
        password_sid: i64,
        biometric_sid: i64,
    ) -> Result<KeyCreationResult> {
        if let Some((soft, inner)) = ours(wrapping_blob)? {
            return soft
                .r#importWrappedKey(wrapped, inner, masking, params, password_sid, biometric_sid)
                .map(marked);
        }
        self.real.r#importWrappedKey(wrapped, wrapping_blob, masking, params, password_sid, biometric_sid)
    }
    fn r#upgradeKey(&self, blob: &[u8], params: &[KeyParameter]) -> Result<Vec<u8>> {
        if let Some((soft, inner)) = ours(blob)? {
            // An empty result means "no upgrade needed"; keep it empty.
            return soft
                .r#upgradeKey(inner, params)
                .map(|b| if b.is_empty() { b } else { policy::mark(b) });
        }
        self.real.r#upgradeKey(blob, params)
    }
    fn r#deleteKey(&self, blob: &[u8]) -> Result<()> {
        if let Some((soft, inner)) = ours(blob)? {
            return soft.r#deleteKey(inner);
        }
        self.real.r#deleteKey(blob)
    }
    fn r#deleteAllKeys(&self) -> Result<()> {
        self.real.r#deleteAllKeys()
    }
    fn r#destroyAttestationIds(&self) -> Result<()> {
        self.real.r#destroyAttestationIds()
    }
    fn r#begin(
        &self,
        purpose: KeyPurpose,
        blob: &[u8],
        params: &[KeyParameter],
        auth: Option<&HardwareAuthToken>,
    ) -> Result<BeginResult> {
        if let Some((soft, inner)) = ours(blob)? {
            let r = soft.r#begin(purpose, inner, params, auth);
            info!("begin uid={} purpose={:?}: software -> {}", caller(), purpose, ok(&r));
            return r;
        }
        self.real.r#begin(purpose, blob, params, auth)
    }
    #[allow(deprecated)]
    fn r#deviceLocked(&self, password_only: bool, token: Option<&TimeStampToken>) -> Result<()> {
        self.real.r#deviceLocked(password_only, token)
    }
    fn r#earlyBootEnded(&self) -> Result<()> {
        self.real.r#earlyBootEnded()
    }
    fn r#convertStorageKeyToEphemeral(&self, blob: &[u8]) -> Result<Vec<u8>> {
        if let Some((soft, inner)) = ours(blob)? {
            return soft.r#convertStorageKeyToEphemeral(inner);
        }
        self.real.r#convertStorageKeyToEphemeral(blob)
    }
    fn r#getKeyCharacteristics(
        &self,
        blob: &[u8],
        app_id: &[u8],
        app_data: &[u8],
    ) -> Result<Vec<KeyCharacteristics>> {
        if let Some((soft, inner)) = ours(blob)? {
            return soft.r#getKeyCharacteristics(inner, app_id, app_data);
        }
        self.real.r#getKeyCharacteristics(blob, app_id, app_data)
    }
    fn r#getRootOfTrustChallenge(&self) -> Result<[u8; 16]> {
        self.real.r#getRootOfTrustChallenge()
    }
    fn r#getRootOfTrust(&self, challenge: &[u8; 16]) -> Result<Vec<u8>> {
        self.real.r#getRootOfTrust(challenge)
    }
    fn r#sendRootOfTrust(&self, root_of_trust: &[u8]) -> Result<()> {
        self.real.r#sendRootOfTrust(root_of_trust)
    }
    fn r#setAdditionalAttestationInfo(&self, info: &[KeyParameter]) -> Result<()> {
        self.real.r#setAdditionalAttestationInfo(info)
    }
    fn r#getInterfaceVersion(&self) -> Result<i32> {
        self.real.r#getInterfaceVersion()
    }
    fn r#getInterfaceHash(&self) -> Result<String> {
        self.real.r#getInterfaceHash()
    }
}

fn ok<T>(r: &Result<T>) -> String {
    match r {
        Ok(_) => "ok".into(),
        Err(e) => format!("{e:?}"),
    }
}
