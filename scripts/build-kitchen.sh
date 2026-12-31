#!/usr/bin/env bash
# V1.5.44 Kitchen native tools: build arm64 Android binaries
# from upstream sources into jniLibs as lib*.so (exec from
# nativeLibraryDir, same trick as lib7zz.so / libadb.so).
#
# Tools (ALL required since V1.5.44: CI fails if any is
# missing or not arm64 — V1.5.43 shipped extract.erofs,
# lpmake and lpunpack missing behind a best-effort script):
#   mkfs.erofs / extract.erofs  sekaiacg/erofs-tools (GPL-2.0)
#   mke2fs / e2fsck             e2fsprogs   (GPL-2.0)
#   dtc                         dtc         (GPL-2.0)
#   magiskboot                  Magisk release APK lib (GPL-3.0)
#   lpmake / lpunpack           AOSP partition_tools (Apache-2.0)
#                               via itsNileshHere/android-lptools
# sparse <-> raw is own Kotlin, no binary needed.
set -uo pipefail

NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [ -z "$NDK" ]; then
  NDK="$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -1 || true)"
fi
[ -n "$NDK" ] || { echo "NDK not found" >&2; exit 1; }
TOOLBIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
export PATH="$TOOLBIN:$PATH"
export CC=aarch64-linux-android26-clang
export CXX=aarch64-linux-android26-clang++
export AR=llvm-ar
export RANLIB=llvm-ranlib
export STRIP=llvm-strip
DEST="$GITHUB_WORKSPACE/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$DEST"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
PREFIX="$WORK/prefix"
mkdir -p "$PREFIX/lib/pkgconfig" "$PREFIX/include" "$PREFIX/lib"

report() { # name libfile
  if [ -f "$DEST/$2" ]; then
    echo "KITCHEN_TOOL $1 OK $(stat -c%s "$DEST/$2") bytes"
  else
    echo "KITCHEN_TOOL $1 MISSING"
  fi
}

install_tool() { # src libfile
  [ -f "$1" ] || return 1
  cp "$1" "$DEST/$2" && chmod 755 "$DEST/$2"
  "$TOOLBIN/llvm-strip" "$DEST/$2" 2>/dev/null || true
}

# ---------------------------------------------------------- dtc
(
  set -e
  sudo apt-get update -qq && sudo apt-get install -y -qq flex bison >/dev/null
  git clone --depth 1 --branch v1.7.2 \
    https://git.kernel.org/pub/scm/utils/dtc/dtc.git "$WORK/dtc"
  cd "$WORK/dtc"
  make -j"$(nproc)" NO_PYTHON=1 CC="$CC" AR="$AR" WARNINGS="-Wall" NO_YAML=1 dtc
  install_tool dtc libdtc.so
) || echo "dtc build failed (continuing)"
report dtc libdtc.so

# ----------------------------------------------------- magiskboot
(
  set -e
  MAGISK_TAG="${MAGISK_TAG:-v28.1}"
  curl -fsSL -o "$WORK/Magisk.apk" \
    "https://github.com/topjohnwu/Magisk/releases/download/$MAGISK_TAG/Magisk-$MAGISK_TAG.apk"
  cd "$WORK" && unzip -o -q Magisk.apk "lib/arm64-v8a/libmagiskboot.so"
  install_tool "$WORK/lib/arm64-v8a/libmagiskboot.so" libmagiskboot.so
) || echo "magiskboot fetch failed (continuing)"
report magiskboot libmagiskboot.so

# ------------------------------------------------------ e2fsprogs
(
  set -e
  git clone --depth 1 --branch v1.47.2 \
    https://git.kernel.org/pub/scm/fs/ext2/e2fsprogs.git "$WORK/e2fsprogs"
  cd "$WORK/e2fsprogs"
  ./configure --host=aarch64-linux-android \
    --disable-nls --disable-rpath \
    --disable-debugfs --disable-imager --disable-resizer \
    --disable-defrag --disable-fuse2fs \
    CC="$CC" AR="$AR" RANLIB="$RANLIB" \
    CFLAGS="-O2 -fPIC" LDFLAGS="-static-libgcc" || \
  ./configure --host=aarch64-linux-android \
    --disable-nls CC="$CC" AR="$AR" RANLIB="$RANLIB" CFLAGS="-O2 -fPIC"
  make -j"$(nproc)" libs progs 2>/dev/null || make -j"$(nproc)" || true
  make -j"$(nproc)" -C misc mke2fs || true
  make -j"$(nproc)" -C e2fsck e2fsck || true
  install_tool misc/mke2fs libmke2fs.so || true
  install_tool e2fsck/e2fsck libe2fsck.so || true
) || echo "e2fsprogs build failed (continuing)"
report mke2fs libmke2fs.so
report e2fsck libe2fsck.so

# --------------------------------- erofs-tools (sekaiacg)
# Upstream erofs-utils has no extract.erofs; sekaiacg's
# erofs-tools (GPL-2.0) adds it and builds Android arm64
# with CMake + NDK. Pinned commit; submodules recursive.
(
  set -e
  git clone https://github.com/sekaiacg/erofs-tools.git "$WORK/erofs-tools"
  cd "$WORK/erofs-tools"
  git checkout -q 71c01ec71bbcfa79e052ca23fb0a603b9cf96c04
  git submodule update --init --recursive --depth 1
  cmake -S . -B out \
    -DCMAKE_BUILD_TYPE=Release \
    -DANDROID_PLATFORM=android-30 \
    -DANDROID_ABI=arm64-v8a \
    -DANDROID_STL=none \
    -DUSE_LIBCXX=ON \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_USE_LEGACY_TOOLCHAIN_FILE=OFF \
    -DENABLE_FULL_LTO=OFF
  cmake --build out -j"$(nproc)"
  install_tool out/src/erofs-utils/mkfs.erofs libmkfserofs.so
  install_tool out/src/extract/extract.erofs libextracterofs.so
) || echo "erofs-tools build failed"
report mkfs.erofs libmkfserofs.so
report extract.erofs libextracterofs.so

# --------------------------------- lpmake / lpunpack (AOSP)
# itsNileshHere/android-lptools: AOSP partition_tools +
# liblp/libbase/libsparse/fmt/boringssl extracted with a
# standalone make.sh (Apache-2.0). Cross-compile it with
# the NDK: point CC/CPP/AR/STRIP at aarch64 clang, drop
# host -static, force the aarch64 boringssl asm branch,
# and delete the repo's prebuilt host bin/* first so a
# failed build can never install a wrong-arch binary.
(
  set -e
  git clone https://github.com/itsNileshHere/android-lptools.git "$WORK/lptools"
  cd "$WORK/lptools"
  git checkout -q b7b5c09916ab88074692006db7dab34256da6e24
  rm -f bin/lpmake bin/lpunpack bin/lpadd bin/lpflash bin/lpdump
  sed -i \
    -e 's|^CC=clang|CC=aarch64-linux-android30-clang|' \
    -e 's|^CPP=clang++|CPP=aarch64-linux-android30-clang++|' \
    -e 's|^AR=ar|AR=llvm-ar|' \
    -e 's|^STRIP=strip|STRIP=llvm-strip|' \
    -e 's|^CFLAGS=-static|CFLAGS="-O2 -static-libstdc++"|' \
    -e 's|case "$HOSTTYPE" in|case aarch64 in|g' \
    -e 's| -lpthread||g' \
    make.sh
  grep -E '^(CC|CPP|AR|STRIP|CFLAGS)=' make.sh
  # Bionic build: liblog needs its logd/pmsg writers (host
  # make.sh omits them; __ANDROID__ references them), plus
  # an android_get_control_file stub (libcutils socket
  # lookup; -1 = no logd socket, logging falls back).
  sed -i 's|logprint.cpp properties.cpp|logprint.cpp properties.cpp logd_writer.cpp pmsg_writer.cpp|' make.sh
  cat >> lib/liblog/logd_writer.cpp <<'STUB'

extern "C" int android_get_control_file(const char*) { return -1; }
STUB
  bash make.sh
  install_tool bin/lpmake liblpmake.so
  install_tool bin/lpunpack liblpunpack.so
) || echo "lptools build failed"
report lpmake liblpmake.so
report lpunpack liblpunpack.so

ls -la "$DEST"

# ------------------------- V1.5.44 hard gate: all or fail
fail=0
for pair in \
  "mkfs.erofs libmkfserofs.so" \
  "extract.erofs libextracterofs.so" \
  "mke2fs libmke2fs.so" \
  "e2fsck libe2fsck.so" \
  "lpmake liblpmake.so" \
  "lpunpack liblpunpack.so" \
  "magiskboot libmagiskboot.so" \
  "dtc libdtc.so"; do
  set -- $pair
  if [ ! -f "$DEST/$2" ]; then
    echo "::error::Kitchen tool $1 ($2) MISSING — refusing to ship" >&2
    fail=1
    continue
  fi
  hdr="$("$TOOLBIN/llvm-readelf" -h "$DEST/$2" 2>/dev/null || true)"
  case "$hdr" in *AArch64*) ;; *)
    echo "::error::Kitchen tool $1 ($2) is not arm64 ELF" >&2
    fail=1
    continue ;;
  esac
  echo "KITCHEN_GATE $1 OK arm64 $(stat -c%s "$DEST/$2") bytes"
done
[ "$fail" -eq 0 ] || exit 1
echo "Kitchen native tools done (all 8 bundled, arm64 verified)"
