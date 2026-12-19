#!/usr/bin/env bash
# NDK clang that always targets "$SKS_NDK_TARGET" (triple + API level). Build
# tools such as the cc crate append an unversioned --target, which NDK r30
# rejects, so any --target argument is rewritten to the versioned one.
# Invoked as ndk-clang++.sh it runs clang++.
args=()
for a in "$@"; do
  case $a in --target=*) args+=("--target=$SKS_NDK_TARGET") ;; *) args+=("$a") ;; esac
done
tool=clang; case $0 in *clang++*) tool=clang++ ;; esac
exec "$SKS_NDK_BIN/$tool" --target="$SKS_NDK_TARGET" "${args[@]}"
