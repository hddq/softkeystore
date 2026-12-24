#!/usr/bin/env bash
# Build the native parts for one ABI. Run inside `nix develop`.
# usage: build.sh [abi] [cargo build args...]
#
# Plain cargo with the NDK toolchain spelled out (no cargo-ndk): every clang,
# bindgen included, gets the same versioned target triple, which NDK r30 requires.
set -eu
ABI=${1:-arm64-v8a}; shift || true
ROOT=$(cd "$(dirname "$0")/.." && pwd)
API=31
case $ABI in
  arm64-v8a) T=aarch64-linux-android ;;
  x86_64) T=x86_64-linux-android ;;
  *) echo "unsupported ABI $ABI (arm64-v8a, x86_64 only)" >&2; exit 1 ;;
esac
U=$(echo "$T" | tr '[:lower:]-' '[:upper:]_')   # AARCH64_LINUX_ANDROID
L=$(echo "$T" | tr '-' '_')                      # aarch64_linux_android
BIN=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin
SYSROOT=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/sysroot

export ANDROID_API_LEVEL=$API
export SKS_NDK_BIN="$BIN" SKS_NDK_TARGET="$T$API"
export "CC_$L=$ROOT/scripts/ndk-clang.sh"
export "CXX_$L=$ROOT/scripts/ndk-clang++.sh"
export "AR_$L=$BIN/llvm-ar"
export "CARGO_TARGET_${U}_LINKER=$ROOT/scripts/ndk-clang.sh"
export "BINDGEN_EXTRA_CLANG_ARGS_$L=--target=$T$API --sysroot=$SYSROOT"

# openssl-sys binds the BoringSSL headers; the library is the device's own
# libcrypto.so, so link against an empty stub with the same soname.
STUB=$ROOT/target/stub/$T
mkdir -p "$STUB"
if [ ! -f "$STUB/libcrypto.so" ]; then
  : > "$STUB/empty.c"
  "$BIN/clang" --target="$T$API" -shared -nostdlib -Wl,-soname,libcrypto.so -o "$STUB/libcrypto.so" "$STUB/empty.c"
fi
export OPENSSL_NO_VENDOR=1
export "${U}_OPENSSL_INCLUDE_DIR=$ROOT/third_party/boringssl/include"
export "${U}_OPENSSL_LIB_DIR=$STUB"
export "${U}_OPENSSL_LIBS=crypto"
export SKS_CRYPTO_STUB_DIR=$STUB

# Reproducibility: no build paths in the binaries.
export RUSTFLAGS="${RUSTFLAGS:-} --remap-path-prefix=$ROOT=/sks --remap-path-prefix=$HOME/.cargo=/cargo"

cd "$ROOT"
cargo build --target "$T" --release "$@"

# The injector (C++, vendored from TEESimulator, with LSPlt).
OUT=$ROOT/target/$T/release
INJ=$ROOT/third_party/teesim-injector
LSP=$ROOT/third_party/lsplt
"$ROOT/scripts/ndk-clang++.sh" -std=c++20 -O2 -fPIE -pie -Wall \
  -ffile-prefix-map="$ROOT"=/sks -ffile-prefix-map="$ANDROID_NDK_HOME"=/ndk \
  -Wl,--build-id=none -static-libstdc++ \
  -I"$INJ/include" -I"$LSP/include" -I"$LSP" \
  "$INJ/main.cpp" "$INJ/utils.cpp" "$INJ/log.cpp" "$LSP/lsplt.cc" "$LSP/elf_util.cc" \
  -llog -o "$OUT/sks-inject"
"$BIN/llvm-strip" "$OUT/sks-inject"
echo "built $OUT/libsks_keystore.so $OUT/sks-inject"
