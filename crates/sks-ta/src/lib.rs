//! The software KeyMint: AOSP's reference TA (`kmr-ta`) on the device's own
//! BoringSSL, exposed as an in-process `IKeyMintDevice` through AOSP's
//! `kmr-hal` glue.
//!
//! Every secret that protects key blobs comes from the [`Identity`], and every
//! other input to key-blob encryption is a constant. A blob created on one
//! device therefore opens on any device that holds the same identity, which is
//! the whole point: back up the identity once, and keys restore with app data.

use std::sync::{mpsc, Arc, Mutex};

use kmr_common::crypto::{self, aes, hmac, OpaqueOr};
use kmr_common::{km_err, Error};
use kmr_crypto_boring::{
    aes::BoringAes, aes_cmac::BoringAesCmac, des::BoringDes, ec::BoringEc, eq::BoringEq,
    hmac::BoringHmac, rng::BoringRng, rsa::BoringRsa, sha256::BoringSha256,
};
use kmr_ta::device::{
    BootloaderDone, DiceInfo, Implementation, RetrieveKeyMaterial, RetrieveRpcArtifacts, RpcV2Req,
    TrustedPresenceUnsupported,
};
use kmr_ta::{HalInfo, HardwareInfo, KeyMintTa, RpcInfo, RpcInfoV3};
use kmr_wire::keymint::{BootInfo, SecurityLevel, VerifiedBootState};
use kmr_wire::rpc::MINIMUM_SUPPORTED_KEYS_IN_CSR;

pub use kmr_hal::hal::keymint::IKeyMintDevice::IKeyMintDevice;

/// Size of a serialized [`Identity`].
pub const IDENTITY_LEN: usize = 96;

/// The secrets of one software KeyMint. Whoever holds these can open every key
/// blob it created.
#[derive(Clone)]
pub struct Identity {
    /// Root key for the per-blob key-encryption-key derivation.
    root_kek: [u8; 32],
    /// Key-agreement key (shared-secret negotiation; unused in-process, kept
    /// so the TA has a stable value).
    kak: [u8; 32],
    /// Secret behind `Tag::UNIQUE_ID`.
    unique_id: [u8; 32],
}

impl Identity {
    /// A fresh identity from the kernel's CSPRNG.
    pub fn generate() -> std::io::Result<Self> {
        let mut bytes = [0u8; IDENTITY_LEN];
        getrandom(&mut bytes)?;
        Ok(Self::from_bytes(&bytes))
    }

    pub fn from_bytes(bytes: &[u8; IDENTITY_LEN]) -> Self {
        let mut id = Identity { root_kek: [0; 32], kak: [0; 32], unique_id: [0; 32] };
        id.root_kek.copy_from_slice(&bytes[0..32]);
        id.kak.copy_from_slice(&bytes[32..64]);
        id.unique_id.copy_from_slice(&bytes[64..96]);
        id
    }

    pub fn to_bytes(&self) -> [u8; IDENTITY_LEN] {
        let mut out = [0u8; IDENTITY_LEN];
        out[0..32].copy_from_slice(&self.root_kek);
        out[32..64].copy_from_slice(&self.kak);
        out[64..96].copy_from_slice(&self.unique_id);
        out
    }
}

fn getrandom(buf: &mut [u8]) -> std::io::Result<()> {
    let mut filled = 0;
    while filled < buf.len() {
        // Safety: writes at most the remaining length into `buf`.
        let n = unsafe {
            libc::getrandom(buf[filled..].as_mut_ptr().cast(), buf.len() - filled, 0)
        };
        if n < 0 {
            let e = std::io::Error::last_os_error();
            if e.kind() == std::io::ErrorKind::Interrupted {
                continue;
            }
            return Err(e);
        }
        filled += n as usize;
    }
    Ok(())
}

impl RetrieveKeyMaterial for Identity {
    fn root_kek(&self, _context: &[u8]) -> Result<OpaqueOr<hmac::Key>, Error> {
        Ok(hmac::Key::new(self.root_kek.to_vec()).into())
    }
    fn kak(&self) -> Result<OpaqueOr<aes::Key>, Error> {
        Ok(aes::Key::Aes256(self.kak).into())
    }
    fn unique_id_hbk(&self, _ckdf: &dyn crypto::Ckdf) -> Result<hmac::Key, Error> {
        Ok(hmac::Key::new(self.unique_id.to_vec()))
    }
}

/// Remote key provisioning is never routed here; only the trait is needed.
struct NoRpc;

impl RetrieveRpcArtifacts for NoRpc {
    fn derive_bytes_from_hbk(
        &self,
        hkdf: &dyn crypto::Hkdf,
        context: &[u8],
        output_len: usize,
    ) -> Result<Vec<u8>, Error> {
        hkdf.hkdf(&[], b"softkeystore-rpc", context, output_len)
    }
    fn get_dice_info(&self, _test_mode: kmr_wire::rpc::TestMode) -> Result<DiceInfo, Error> {
        Err(km_err!(Unimplemented, "remote provisioning is not supported"))
    }
    fn sign_data(
        &self,
        _ec: &dyn crypto::Ec,
        _data: &[u8],
        _rpc_v2: Option<RpcV2Req>,
    ) -> Result<Vec<u8>, Error> {
        Err(km_err!(Unimplemented, "remote provisioning is not supported"))
    }
}

/// Monotonic clock for operation timeouts.
struct Clock;

impl crypto::MonotonicClock for Clock {
    fn now(&self) -> crypto::MillisecondsSinceEpoch {
        let mut t = libc::timespec { tv_sec: 0, tv_nsec: 0 };
        // Safety: `t` is a valid timespec for the call to fill in.
        unsafe { libc::clock_gettime(libc::CLOCK_BOOTTIME, &mut t) };
        crypto::MillisecondsSinceEpoch(t.tv_sec * 1000 + t.tv_nsec / 1_000_000)
    }
}

type Request = (Vec<u8>, mpsc::SyncSender<Vec<u8>>);

/// kmr-hal's channel to the TA. The TA is single-threaded by design (it is
/// not `Send`), so it lives on its own thread and requests queue up to it.
#[derive(Debug)]
struct InProcess(mpsc::Sender<Request>);

impl kmr_hal::SerializedChannel for InProcess {
    // Nothing is copied through a size-limited buffer, so no fragmentation.
    const MAX_SIZE: usize = usize::MAX;

    fn execute(&mut self, req: &[u8]) -> binder::Result<Vec<u8>> {
        let (reply_tx, reply_rx) = mpsc::sync_channel(1);
        let dead = || binder::Status::from(binder::StatusCode::DEAD_OBJECT);
        self.0.send((req.to_vec(), reply_tx)).map_err(|_| dead())?;
        reply_rx.recv().map_err(|_| dead())
    }
}

/// Builds a software `IKeyMintDevice` (TRUSTED_ENVIRONMENT level) from `identity`.
pub fn new_device(identity: Identity) -> Result<binder::Strong<dyn IKeyMintDevice>, String> {
    let (tx, rx) = mpsc::channel::<Request>();
    let (ready_tx, ready_rx) = mpsc::sync_channel::<Result<(), String>>(1);
    std::thread::Builder::new()
        .name("sks-ta".into())
        .spawn(move || {
            let mut ta = match build_ta(identity) {
                Ok(ta) => {
                    let _ = ready_tx.send(Ok(()));
                    ta
                }
                Err(e) => {
                    let _ = ready_tx.send(Err(e));
                    return;
                }
            };
            for (req, reply) in rx {
                let _ = reply.send(ta.process(&req));
            }
        })
        .map_err(|e| format!("spawn TA thread: {e}"))?;
    ready_rx.recv().map_err(|_| "TA thread died".to_string())??;
    Ok(kmr_hal::keymint::Device::new_as_binder(Arc::new(Mutex::new(InProcess(tx)))))
}

fn build_ta(identity: Identity) -> Result<KeyMintTa, String> {
    let hw_info = HardwareInfo {
        version_number: 1,
        security_level: SecurityLevel::TrustedEnvironment,
        impl_name: "softkeystore",
        author_name: "softkeystore",
        unique_id: "softkeystore KeyMint TA",
    };
    let rpc_info = RpcInfo::V3(RpcInfoV3 {
        author_name: "softkeystore",
        unique_id: "softkeystore KeyMint TA",
        fused: false,
        supported_num_of_keys_in_csr: MINIMUM_SUPPORTED_KEYS_IN_CSR,
    });
    let imp = crypto::Implementation {
        rng: Box::new(BoringRng),
        clock: Some(Box::new(Clock)),
        compare: Box::new(BoringEq),
        aes: Box::new(BoringAes),
        des: Box::new(BoringDes),
        hmac: Box::new(BoringHmac),
        rsa: Box::new(BoringRsa::default()),
        ec: Box::new(BoringEc::default()),
        ckdf: Box::new(BoringAesCmac),
        hkdf: Box::new(BoringHmac),
        sha256: Box::new(BoringSha256),
        // ML-DSA needs BoringSSL symbols that older platform libcrypto.so
        // builds lack, and a missing symbol would fail the whole dlopen.
        mldsa: Box::new(crypto::NoOpMlDsa),
    };
    let dev = Implementation {
        keys: Box::new(identity),
        sign_info: None,
        attest_ids: None,
        sdd_mgr: None,
        bootloader: Box::new(BootloaderDone),
        sk_wrapper: None,
        tup: Box::new(TrustedPresenceUnsupported),
        legacy_key: None,
        rpc: Box::new(NoRpc),
    };
    let mut ta = KeyMintTa::new(hw_info, rpc_info, imp, dev);
    // The root of trust is bound into every blob's KEK, and the OS version and
    // patch levels into its characteristics. All are constants so that a blob
    // opens on any device, any ROM and any Android version with the identity.
    ta.set_boot_info(BootInfo {
        verified_boot_key: vec![0; 32],
        device_boot_locked: true,
        verified_boot_state: VerifiedBootState::Verified,
        verified_boot_hash: vec![0; 32],
        boot_patchlevel: 0,
    })
    .map_err(|e| format!("set_boot_info: {e:?}"))?;
    ta.set_hal_info(HalInfo { os_version: 0, os_patchlevel: 0, vendor_patchlevel: 0 });
    Ok(ta)
}
