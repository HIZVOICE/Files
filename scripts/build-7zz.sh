#!/usr/bin/env bash
# Build real 7-Zip (7zz, Alone2 = all formats) + SFXCon module for
# arm64 Android from official ip7z/7zip source, pinned tag.
# Licence: GNU LGPL v2.1+ with unRAR restriction (see About).
set -euo pipefail
TAG="${SEVENZIP_TAG:-26.04}"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [ -z "$NDK" ]; then
  NDK="$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -1 || true)"
fi
[ -n "$NDK" ] || { echo "NDK not found" >&2; exit 1; }
TOOLBIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
export PATH="$TOOLBIN:$PATH"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
git clone --depth 1 --branch "$TAG" https://github.com/ip7z/7zip.git "$WORK/7zip"
cd "$WORK/7zip"
git rev-parse HEAD
# Alone2: full 7zz (7z/zip/iso/wim/cab/dmg/rar/...), clang, no asm
make -j"$(nproc)" -C CPP/7zip/Bundles/Alone2 -f ../../cmpl_clang.mak \
  CROSS_COMPILE=aarch64-linux-android26- IS_ARM64=1 MY_ARCH=-march=armv8-a LIB2=
# SFXCon: console self-extract module for -sfx
make -j"$(nproc)" -C CPP/7zip/Bundles/SFXCon -f makefile.gcc \
  CROSS_COMPILE=aarch64-linux-android26- IS_ARM64=1 MY_ARCH=-march=armv8-a LIB2= \
  CC=aarch64-linux-android26-clang CXX=aarch64-linux-android26-clang++ || \
make -j"$(nproc)" -C CPP/7zip/Bundles/SFXCon -f ../../cmpl_clang.mak \
  CROSS_COMPILE=aarch64-linux-android26- IS_ARM64=1 MY_ARCH=-march=armv8-a LIB2=
DEST="$GITHUB_WORKSPACE/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$DEST"
find CPP/7zip/Bundles/Alone2 -name 7zz -type f
cp "$(find CPP/7zip/Bundles/Alone2 -name 7zz -type f | head -1)" "$DEST/lib7zz.so"
SFX="$(find CPP/7zip/Bundles/SFXCon -name '7zCon*' -type f | grep -v '\.o$' | head -1)"
[ -n "$SFX" ] && cp "$SFX" "$DEST/lib7zcon.so" || echo "SFX module not produced" >&2
"$TOOLBIN/llvm-strip" "$DEST/lib7zz.so" "$DEST/lib7zcon.so" || true
file "$DEST/lib7zz.so" "$DEST/lib7zcon.so" || true
ls -la "$DEST"
