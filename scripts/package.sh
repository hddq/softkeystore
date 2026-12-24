#!/usr/bin/env bash
# Assemble the flashable module zip from a finished build. Run inside `nix develop`.
# usage: package.sh [out-dir]       Byte-identical for the same commit and toolchain.
# SKS_RELEASE=1 for a release: release version (see version.sh) and the release APK
# (:app:assembleRelease); otherwise the debug APK (:app:assembleDebug).
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=${1:-$ROOT/out}
mkdir -p "$OUT"
OUT=$(cd "$OUT" && pwd)
cd "$ROOT"
read -r VERSION CODE < <("$ROOT/scripts/version.sh")
# All file times come from the commit, so the zip does not depend on when it was built.
EPOCH=$(git log -1 --format=%ct)

STAGE=$(mktemp -d)
trap 'rm -rf "$STAGE"' EXIT
cp -r module/. "$STAGE/"
rm "$STAGE/module.prop.in"
sed -e "s/@VERSION@/$VERSION/" -e "s/@VERSION_CODE@/$CODE/" module/module.prop.in > "$STAGE/module.prop"
for entry in arm64:aarch64-linux-android x64:x86_64-linux-android; do
  arch=${entry%%:*}
  triple=${entry#*:}
  rel=$ROOT/target/$triple/release
  mkdir -p "$STAGE/arch/$arch"
  cp "$rel/libsks_keystore.so" "$rel/sks-inject" "$rel/softkeystore" "$STAGE/arch/$arch/"
done
if [ "${SKS_RELEASE:-}" = 1 ]; then APK=app/build/outputs/apk/release/app-release.apk; else APK=app/build/outputs/apk/debug/app-debug.apk; fi
cp "$APK" "$STAGE/softkeystore.apk"
cp LICENSE "$STAGE/" 2>/dev/null || true
find "$STAGE" -exec touch -h -d "@$EPOCH" {} +
find "$STAGE" -type f -exec chmod 0644 {} +
find "$STAGE" -type d -exec chmod 0755 {} +
chmod 0755 "$STAGE"/arch/*/sks-inject "$STAGE"/arch/*/softkeystore "$STAGE/META-INF/com/google/android/update-binary"

mkdir -p "$OUT"
ZIP=$OUT/softkeystore-$VERSION.zip
rm -f "$ZIP"
(cd "$STAGE" && find . -type f -printf '%P\n' | LC_ALL=C sort | TZ=UTC zip -q -X -D -@ "$ZIP")
echo "$ZIP"
sha256sum "$ZIP"
