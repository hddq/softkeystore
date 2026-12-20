#!/usr/bin/env bash
# Prints the CHANGELOG.md section of version $1 (without its heading); fails if
# there is none or it is empty.
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
section=$(awk -v v="$1" '
  /^## \[/ { if (found) exit; found = index($0, "## [" v "]") == 1; next }
  found { print }
' "$ROOT/CHANGELOG.md" | sed -e '/./,$!d' | sed -e ':a' -e '/^\n*$/{$d;N;ba' -e '}')
[ -n "$section" ] || { echo "CHANGELOG.md has no section for $1" >&2; exit 1; }
printf '%s\n' "$section"
