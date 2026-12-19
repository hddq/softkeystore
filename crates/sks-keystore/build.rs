//! The TA's BoringSSL symbols come from the device's own libcrypto.so at
//! runtime. The build links against an empty stand-in (see scripts/build.sh),
//! which `--as-needed` would drop, so force the NEEDED entry.
fn main() {
    if let Ok(dir) = std::env::var("SKS_CRYPTO_STUB_DIR") {
        println!("cargo:rustc-cdylib-link-arg=-L{dir}");
        println!("cargo:rustc-cdylib-link-arg=-Wl,--push-state,--no-as-needed,-lcrypto,--pop-state");
    }
    println!("cargo:rerun-if-env-changed=SKS_CRYPTO_STUB_DIR");
}
