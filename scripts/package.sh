#!/usr/bin/env bash
# Assemble the flashable module zip from a finished build. Run inside `nix develop`.
# usage: package.sh [out-dir]       Byte-identical for the same commit and toolchain.
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=${1:-$ROOT/out}
mkdir -p "$OUT"
OUT=$(cd "$OUT" && pwd)
REL=$ROOT/target/aarch64-linux-android/release
cd "$ROOT"
COUNT=$(git rev-list --count HEAD)
SHA=$(git rev-parse --short=7 HEAD)
DIRTY=$(git diff --quiet HEAD -- . ':!out' 2>/dev/null || echo "-dirty")
VERSION="0.1.0-$COUNT-$SHA$DIRTY"
# All file times come from the commit, so the zip does not depend on when it was built.
EPOCH=$(git log -1 --format=%ct)

STAGE=$(mktemp -d)
trap 'rm -rf "$STAGE"' EXIT
cp -r module/. "$STAGE/"
rm "$STAGE/module.prop.in"
sed -e "s/@VERSION@/$VERSION/" -e "s/@VERSION_CODE@/$COUNT/" module/module.prop.in > "$STAGE/module.prop"
mkdir -p "$STAGE/lib" "$STAGE/bin"
cp "$REL/libsks_keystore.so" "$STAGE/lib/"
cp "$REL/sks-inject" "$STAGE/bin/"
mkdir -p "$STAGE/system/bin"
cp "$REL/softkeystore" "$STAGE/system/bin/"
cp app/build/outputs/apk/release/app-release.apk "$STAGE/softkeystore.apk"
cp LICENSE "$STAGE/" 2>/dev/null || true
find "$STAGE" -exec touch -h -d "@$EPOCH" {} +
find "$STAGE" -type f -exec chmod 0644 {} +
find "$STAGE" -type d -exec chmod 0755 {} +
chmod 0755 "$STAGE/bin/sks-inject" "$STAGE/system/bin/softkeystore" "$STAGE/META-INF/com/google/android/update-binary"

mkdir -p "$OUT"
ZIP=$OUT/softkeystore-$VERSION.zip
rm -f "$ZIP"
(cd "$STAGE" && find . -type f -printf '%P\n' | LC_ALL=C sort | TZ=UTC zip -q -X -D -@ "$ZIP")
echo "$ZIP"
sha256sum "$ZIP"
