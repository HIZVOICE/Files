#!/usr/bin/env bash
# V1.5.43 Kitchen native tools: build arm64 Android binaries
# from upstream sources into jniLibs as lib*.so (exec from
# nativeLibraryDir, same trick as lib7zz.so / libadb.so).
#
# Tools (best-effort each; a failed tool is reported MISSING
# and the app fails that repack honestly by name — the APK
# build itself never silently pretends a tool exists):
#   mkfs.erofs / extract.erofs  erofs-utils (GPL-2.0)
#   mke2fs / e2fsck             e2fsprogs   (GPL-2.0)
#   dtc                         dtc         (GPL-2.0)
#   magiskboot                  Magisk release APK lib (GPL-3.0)
# lpmake/lpunpack: AOSP partition_tools has no standalone
# upstream build; not bundled (super repack says so in-app).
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

# ------------------------------------------- erofs deps: lz4/zstd
(
  set -e
  git clone --depth 1 --branch v1.10.0 \
    https://github.com/lz4/lz4.git "$WORK/lz4"
  make -C "$WORK/lz4/lib" -j"$(nproc)" CC="$CC" AR="$AR" \
    BUILD_SHARED=no liblz4.a
  cp "$WORK/lz4/lib/liblz4.a" "$PREFIX/lib/"
  cp "$WORK/lz4/lib/lz4.h" "$WORK/lz4/lib/lz4hc.h" \
     "$WORK/lz4/lib/lz4frame.h" "$PREFIX/include/" || true
  cat > "$PREFIX/lib/pkgconfig/liblz4.pc" <<EOF
prefix=$PREFIX
libdir=\${prefix}/lib
includedir=\${prefix}/include
Name: liblz4
Description: lz4
Version: 1.10.0
Libs: -L\${libdir} -llz4
Cflags: -I\${includedir}
EOF
) || echo "lz4 build failed (continuing)"

(
  set -e
  git clone --depth 1 --branch v1.5.6 \
    https://github.com/facebook/zstd.git "$WORK/zstd"
  make -C "$WORK/zstd/lib" -j"$(nproc)" CC="$CC" AR="$AR" \
    libzstd.a-mt 2>/dev/null || \
  make -C "$WORK/zstd/lib" -j"$(nproc)" CC="$CC" AR="$AR" libzstd.a
  cp "$WORK/zstd/lib/libzstd.a" "$PREFIX/lib/"
  cp "$WORK/zstd/lib/zstd.h" "$WORK/zstd/lib/zstd_errors.h" "$PREFIX/include/"
  cat > "$PREFIX/lib/pkgconfig/libzstd.pc" <<EOF
prefix=$PREFIX
libdir=\${prefix}/lib
includedir=\${prefix}/include
Name: libzstd
Description: zstd
Version: 1.5.6
Libs: -L\${libdir} -lzstd
Cflags: -I\${includedir}
EOF
) || echo "zstd build failed (continuing)"

# uuid stub header/lib from e2fsprogs libuuid if built above
if [ -f "$WORK/e2fsprogs/lib/uuid/libuuid.a" ]; then
  cp "$WORK/e2fsprogs/lib/uuid/libuuid.a" "$PREFIX/lib/" || true
  mkdir -p "$PREFIX/include/uuid"
  cp "$WORK/e2fsprogs/lib/uuid/uuid.h" "$PREFIX/include/uuid/" || true
  cp "$WORK/e2fsprogs/lib/uuid/uuid_types.h" "$PREFIX/include/uuid/" || true
  cat > "$PREFIX/lib/pkgconfig/uuid.pc" <<EOF
prefix=$PREFIX
libdir=\${prefix}/lib
includedir=\${prefix}/include
Name: uuid
Description: uuid
Version: 1.47.2
Libs: -L\${libdir} -luuid
Cflags: -I\${includedir}
EOF
fi

# ----------------------------------------------------- erofs-utils
(
  set -e
  git clone --depth 1 --branch v1.8.6 \
    https://git.kernel.org/pub/scm/linux/kernel/git/xiang/erofs-utils.git \
    "$WORK/erofs-utils" || \
  git clone --depth 1 \
    https://git.kernel.org/pub/scm/linux/kernel/git/xiang/erofs-utils.git \
    "$WORK/erofs-utils"
  cd "$WORK/erofs-utils"
  ./autogen.sh
  export PKG_CONFIG_PATH="$PREFIX/lib/pkgconfig"
  export PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig"
  export CFLAGS="-O2 -fPIC -D_GNU_SOURCE -I$PREFIX/include"
  EROFS_CC=aarch64-linux-android28-clang
  export LDFLAGS="-L$PREFIX/lib"
  ./configure --host=aarch64-linux-android \
    --disable-selinux --without-selinux \
    --enable-lz4 --enable-lzma=no \
    CC="$EROFS_CC" AR="$AR" RANLIB="$RANLIB" || \
  ./configure --host=aarch64-linux-android --without-uuid \
    CC="$EROFS_CC" AR="$AR" RANLIB="$RANLIB" || \
  ./configure --host=aarch64-linux-android --disable-uuid \
    CC="$EROFS_CC" AR="$AR" RANLIB="$RANLIB"
  make -j"$(nproc)" || true
  install_tool mkfs/mkfs.erofs libmkfserofs.so || \
    install_tool "$(find . -name mkfs.erofs -type f | head -1)" libmkfserofs.so || true
  install_tool fsck/extract.erofs libextracterofs.so || \
    install_tool "$(find . -name extract.erofs -type f | head -1)" libextracterofs.so || true
) || echo "erofs-utils build failed (continuing)"
report mkfs.erofs libmkfserofs.so
report extract.erofs libextracterofs.so
report lpmake liblpmake.so

ls -la "$DEST"
echo "Kitchen native tools done (missing tools are honest in-app)"
