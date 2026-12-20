#!/usr/bin/env bash
# Prints "<versionName> <versionCode>" for this checkout, for the module zip
# and the companion app alike (they must match: the module reinstalls the app
# when its version differs).
#   SKS_RELEASE=1  release build: exactly the version in version.properties
#   otherwise      dev build: <version>-dev.<commit count>+<sha>[.dirty]
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
prop() { sed -n "s/^$1=//p" version.properties; }
VERSION=$(prop version)
CODE=$(prop versionCode)
if [ "${SKS_RELEASE:-}" != 1 ]; then
  COUNT=$(git rev-list --count HEAD)
  SHA=$(git rev-parse --short=7 HEAD)
  DIRTY=$(git diff --quiet HEAD -- . ':!out' 2>/dev/null || echo ".dirty")
  VERSION="$VERSION-dev.$COUNT+$SHA$DIRTY"
fi
echo "$VERSION $CODE"
