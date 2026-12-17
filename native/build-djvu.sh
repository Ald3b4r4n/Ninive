#!/usr/bin/env bash
# Compila DjVuLibre + libjpeg (do MuPDF) + ponte JNI. Uso: build-djvu.sh windows|android
set -euo pipefail
. "$(dirname "$0")/env.sh"
TARGET="$1"
DJ="$(ls -d "$SRC"/djvulibre-*)"; MU="$(ls -d "$SRC"/mupdf-*-source)"
OBJ="$WORK/obj/djvu-$TARGET"; mkdir -p "$OBJ"
COMMON="-O2 -DNDEBUG -ffunction-sections -fdata-sections -w -fvisibility=hidden -I$(cygpath -m "$MU/scripts/libjpeg") -I$(cygpath -m "$MU/thirdparty/libjpeg") -I$(cygpath -m "$DJ/libdjvu")"
DEFS="-DNEED_JPEG_DECODER=1 -DHAVE_STDINT_H=1 -DHAVE_NAMESPACES=1 -DHAS_WCHAR=1 -DHAS_WCTYPE=1 -DHAS_MBSTATE=1 -DHAVE_STDINCLUDES=1 -DHAVE_WCHAR_H=1 -DHAVE_WCHAR_T=1 -DHAVE_WCTYPE_H=1 -DHAVE_ISWSPACE=1 -DHAVE_TOWUPPER=1 -DHAVE_TOWLOWER=1 -DHAVE_MBSTATE_T=1 -DHAVE_WCRTOMB=1 -DHAVE_VSNPRINTF=1 -DHAVE_SYS_TYPES_H=1 -DDIR_DATADIR=\"\""
if [ "$TARGET" = windows ]; then
  CC=$WCC; CXX=$WCXX
  DEFS="$DEFS -DWINTHREADS=1 -DDJVUAPI= -DDDJVUAPI= -DMINILISPAPI="
  JNI="-I$JDK/include -I$JDK/include/win32"
  DEST="$ROOT/native/windows/ninive_djvu.dll"; LINK="-shared -static -s -Wl,--gc-sections"; LIBS="-lws2_32"
else
  CC="$NDKBIN/clang.exe --target=aarch64-linux-android26"; CXX="$NDKBIN/clang++.exe --target=aarch64-linux-android26"
  COMMON="$COMMON -fPIC"
  DEFS="$DEFS -DUNIX=1 -DPOSIXTHREADS=1 -DHAVE_UNISTD_H=1 -DHAVE_DIRENT_H=1 -DHAVE_SYS_TIME_H=1 -DTIME_WITH_SYS_TIME=1 -DHAVE_GETTIMEOFDAY=1 -DHAVE_SYS_STAT_H=1 -DHAVE_STRERROR=1 -DHAVE_PTHREAD=1 -DHAVE_PWD_H=1 -DHAVE_FCNTL_H=1"
  JNI=""
  DEST="$ROOT/native/android/arm64-v8a/libninive_djvu.so"; LINK="-shared -static-libstdc++ -s -Wl,--gc-sections -Wl,-z,max-page-size=16384"; LIBS="-lm -Wl,-z,defs"
fi
mkdir -p "$(dirname "$DEST")"
export CC CXX COMMON DEFS OBJ
cpp() { f="$1"; $CXX -std=gnu++11 $COMMON $DEFS -c "$(cygpath -m "$f")" -o "$(cygpath -m "$OBJ/$(basename "$f" .cpp).o")"; }
c() { f="$1"; $CC $COMMON -c "$(cygpath -m "$f")" -o "$(cygpath -m "$OBJ/jpg_$(basename "$f" .c).o")"; }
export -f cpp c
printf '%s\n' "$DJ"/libdjvu/*.cpp | xargs -P "$JOBS" -I{} bash -c 'cpp "$1"' _ {}
# Os mesmos modulos de libjpeg que o MuPDF usa.
sed -n 's/^LIBJPEG_SRC += \(.*\.c\)$/\1/p' "$MU/Makelists" | sed "s|^|$MU/|" | xargs -P "$JOBS" -I{} bash -c 'c "$1"' _ {}
c "$MU/thirdparty/libjpeg/jmemnobs.c"
$CXX -std=c++17 $COMMON $DEFS $JNI -c "$(cygpath -m "$ROOT/native/djvu_jni.cpp")" -o "$(cygpath -m "$OBJ/jni.o")"
( cd "$OBJ" && $CXX $LINK -o "$(cygpath -m "$DEST")" *.o $LIBS )
ls -la "$DEST"
