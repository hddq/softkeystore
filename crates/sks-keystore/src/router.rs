//! The local `IKeyMintDevice` keystore2's KeyMint calls are redirected to.
//! For now it forwards every call unchanged to the real HAL.

use binder::{Interface, Result, Strong};
use keymint_aidl::android::hardware::security::keymint::{
    AttestationKey::AttestationKey, BeginResult::BeginResult,
    HardwareAuthToken::HardwareAuthToken, IKeyMintDevice::IKeyMintDevice,
    KeyCharacteristics::KeyCharacteristics, KeyCreationResult::KeyCreationResult,
    KeyFormat::KeyFormat, KeyMintHardwareInfo::KeyMintHardwareInfo, KeyParameter::KeyParameter,
    KeyPurpose::KeyPurpose,
};
use keymint_aidl::android::hardware::security::secureclock::TimeStampToken::TimeStampToken;

use crate::log::info;

pub struct Router {
    real: Strong<dyn IKeyMintDevice>,
}

impl Router {
    pub fn new(real: Strong<dyn IKeyMintDevice>) -> Self {
        Self { real }
    }
}

impl Interface for Router {}

fn caller() -> u32 {
    // Safety: plain FFI call with no arguments.
    unsafe { binder_ndk_sys::AIBinder_getCallingUid() }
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
        let r = self.real.r#generateKey(params, attest);
        info!("generateKey uid={} params={} -> {}", caller(), params.len(), ok(&r));
        r
    }
    fn r#importKey(
        &self,
        params: &[KeyParameter],
        format: KeyFormat,
        data: &[u8],
        attest: Option<&AttestationKey>,
    ) -> Result<KeyCreationResult> {
        let r = self.real.r#importKey(params, format, data, attest);
        info!("importKey uid={} -> {}", caller(), ok(&r));
        r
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
        self.real.r#importWrappedKey(wrapped, wrapping_blob, masking, params, password_sid, biometric_sid)
    }
    fn r#upgradeKey(&self, blob: &[u8], params: &[KeyParameter]) -> Result<Vec<u8>> {
        self.real.r#upgradeKey(blob, params)
    }
    fn r#deleteKey(&self, blob: &[u8]) -> Result<()> {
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
        let r = self.real.r#begin(purpose, blob, params, auth);
        info!("begin uid={} purpose={:?} blob_len={} -> {}", caller(), purpose, blob.len(), ok(&r));
        r
    }
    #[allow(deprecated)]
    fn r#deviceLocked(&self, password_only: bool, token: Option<&TimeStampToken>) -> Result<()> {
        self.real.r#deviceLocked(password_only, token)
    }
    fn r#earlyBootEnded(&self) -> Result<()> {
        self.real.r#earlyBootEnded()
    }
    fn r#convertStorageKeyToEphemeral(&self, blob: &[u8]) -> Result<Vec<u8>> {
        self.real.r#convertStorageKeyToEphemeral(blob)
    }
    fn r#getKeyCharacteristics(
        &self,
        blob: &[u8],
        app_id: &[u8],
        app_data: &[u8],
    ) -> Result<Vec<KeyCharacteristics>> {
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
