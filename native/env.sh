# Ambiente de compilação nativa: tudo no disco D (fontes, objetos e temporários).
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$ROOT/.work"
SRC="$WORK/src"
export TMP="$(cygpath -m "$WORK/tmp")" TEMP="$(cygpath -m "$WORK/tmp")" TMPDIR="$(cygpath -m "$WORK/tmp")"
mkdir -p "$WORK/tmp"
MINGW="${NINIVE_MINGW:-/d/Tools/llvm-mingw-20261202-ucrt-x86_64}"
NDK="${NINIVE_NDK:-/d/Android_SDK/ndk/28.2.13676358}"
JDK="${JAVA_HOME:-D:/Android_SDK/jdk17/jdk-17.0.19+10}"
JDK="$(cygpath -m "$JDK")"
mkdir -p "$WORK/bin"; [ -f "$WORK/bin/make.exe" ] || cp "$MINGW/bin/mingw32-make.exe" "$WORK/bin/make.exe"
export PATH="$WORK/bin:$MINGW/bin:$PATH"
MAKE=mingw32-make
WCC=x86_64-w64-mingw32-clang
WCXX=x86_64-w64-mingw32-clang++
NDKBIN="$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin"
JOBS="$(nproc)"
