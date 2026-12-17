#!/usr/bin/env bash
# Gera todas as bibliotecas nativas (Windows x64 e Android arm64). Rode no MSYS2 com as fontes em .work/src
# (mupdf-1.28.5-source, djvulibre-3.5.29, ghostscript-10.08.1).
set -euo pipefail
cd "$(dirname "$0")"
bash build-mupdf-windows.sh
for t in windows android; do bash build-djvu.sh $t; bash build-ghostscript.sh $t; done
ls -l windows android/arm64-v8a
