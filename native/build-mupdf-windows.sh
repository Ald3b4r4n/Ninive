#!/usr/bin/env bash
# Gera mupdf_java64.dll (ponte JNI do MuPDF) para Windows x64.
set -euo pipefail
. "$(dirname "$0")/env.sh"
cd "$SRC"/mupdf-*-source
OUT=build/win64
$MAKE -j"$JOBS" SHELL="$(cygpath -m "$(command -v bash)")" OS=MINGW64 CC=$WCC CXX=$WCXX LD=x86_64-w64-mingw32-ld \
  AR=x86_64-w64-mingw32-ar RANLIB=x86_64-w64-mingw32-ranlib \
  HAVE_X11=no HAVE_GLUT=no HAVE_CURL=no HAVE_LIBCRYPTO=no build=release OUT=$OUT \
  XCFLAGS="-DNDEBUG -msse4.1 -ffunction-sections -fdata-sections" libs
$WCC -c platform/java/mupdf_native.c -o $OUT/mupdf_native.o -O2 -DNDEBUG -ffunction-sections -fdata-sections \
  -Wno-everything -I include -I "$JDK/include" -I "$JDK/include/win32"
DEST="$ROOT/native/windows"
mkdir -p "$DEST"
$WCXX -shared -static -s -Wl,--gc-sections -o "$DEST/mupdf_java64.dll" $OUT/mupdf_native.o \
  $OUT/libmupdf.a $OUT/libmupdf-third.a -lgdi32 -luser32 -lcomdlg32 -ladvapi32 -lws2_32 -lcrypt32
ls -la "$DEST"
