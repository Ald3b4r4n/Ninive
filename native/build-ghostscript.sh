#!/usr/bin/env bash
# Ghostscript (só a conversão de PS/EPS em PDF) + ponte JNI. Uso: build-ghostscript.sh windows|android
set -euo pipefail
. "$(dirname "$0")/env.sh"
TARGET="$1"
GS="$SRC/gs-$TARGET"
[ -d "$GS" ] || cp -r "$(ls -d "$SRC"/ghostscript-*)" "$GS"
cd "$GS"
rm -rf tesseract leptonica cups tiff
# As rotinas de arquivo são as do Unix nos dois sistemas; o mkromfs não precisa do substituto do Windows.
sed -i '/just define a dummy here for Windows/,/gp_stat_impl/ s/^#ifdef _WIN32/#if 0/' base/mkromfs.c
OPTS="--with-drivers=PS --without-tesseract --without-libtiff --disable-cups --disable-dbus --disable-gtk --disable-fontconfig
  --without-x --without-libidn --without-libpaper --with-libiconv=no --without-ijs --disable-contrib --without-urf --without-cal
  --with-memory-alignment=8"
export CONFIG_SHELL=/usr/bin/bash
if [ "$TARGET" = android ]; then
  # Medidas do arm64: as do Windows x64, com long de 8 bytes (LP64).
  sed -e 's/\(ARCH_ALIGN_LONG_MOD\).*/\1 8/' -e 's/\(ARCH_LOG2_SIZEOF_LONG\)[[:space:]].*/\1 3/' \
      -e 's/\(ARCH_MAX_ULONG\).*/\1 ((unsigned long)~0L + (unsigned long)0)/' \
      arch/windows-x64-msvc.h > arch/ninive-arm64.h
  TCC="$NDKBIN/aarch64-linux-android26-clang"
  FLAGS="-fPIC -O2 -w -ffunction-sections -fdata-sections -include $(cygpath -m "$ROOT/native/android_compat.h")"
  [ -f Makefile ] || bash ./configure --host=aarch64-linux-android --build=x86_64-w64-mingw32 \
    CC="$TCC" CCAUX="$MINGW/bin/$WCC.exe" AR="$NDKBIN/llvm-ar.exe" RANLIB="$NDKBIN/llvm-ranlib.exe" STRIP="$NDKBIN/llvm-strip.exe" \
    CFLAGS="$FLAGS" --with-arch_h="arch/ninive-arm64.h" $OPTS
  JNI=""; LINK="-shared -s -Wl,--gc-sections -Wl,-z,max-page-size=16384 -Wl,-z,defs"; LIBS="-lm -ldl"
  DEST="$ROOT/native/android/arm64-v8a/libninive_gs.so"
else
  TCC="$MINGW/bin/$WCC.exe"
  FLAGS="-O2 -w -ffunction-sections -fdata-sections"
  [ -f Makefile ] || bash ./configure --host=x86_64-w64-mingw32 --build=x86_64-w64-mingw32 CC="$TCC" CFLAGS="$FLAGS" $OPTS
  JNI="-I$JDK/include -I$JDK/include/win32"; LINK="-shared -static -s -Wl,--gc-sections"; LIBS="-lws2_32 -lwinspool -lgdi32"
  DEST="$ROOT/native/windows/ninive_gs.dll"
fi
make -j"$JOBS" SHELL="$(cygpath -ms "$(command -v bash)")" libgs
$TCC $FLAGS $JNI -I base -I obj -I psi -I devices -c "$(cygpath -m "$ROOT/native/gs_jni.c")" -o obj/ninive_jni.o
mkdir -p "$(dirname "$DEST")"
$TCC $LINK -o "$(cygpath -m "$DEST")" obj/ninive_jni.o bin/gs.a $LIBS
ls -la "$DEST"
