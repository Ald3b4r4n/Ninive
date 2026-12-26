# Código aberto: só remove o que não é usado, sem embaralhar nomes (relatos de erro legíveis).
-dontobfuscate

# Classes acessadas pelo código nativo.
-keep class com.artifex.mupdf.fitz.** { *; }
-keep class ai.onnxruntime.** { *; }
-keep class app.ninive.core.djvu.DjvuNative { *; }
-keep class app.ninive.core.ps.GhostscriptNative { *; }
-dontwarn ai.onnxruntime.**

# Apache POI (Word 97-2003), Commons Compress e junrar carregam partes por reflexão.
-keep class org.apache.poi.hwpf.** { *; }
-keep class org.apache.poi.poifs.** { *; }
-keep class org.apache.poi.hpsf.** { *; }
-keep class org.apache.commons.compress.** { *; }
-keep class com.github.junrar.** { *; }
-keep class org.tukaani.xz.** { *; }
-keep class org.apache.logging.log4j.** { *; }
-dontwarn org.apache.**
-dontwarn com.github.junrar.**
-dontwarn java.awt.**
-dontwarn javax.**
-dontwarn org.osgi.**
-dontwarn aQute.bnd.**
-dontwarn edu.umd.cs.findbugs.**
-dontwarn org.slf4j.**
-dontwarn org.brotli.**
-dontwarn com.github.luben.**
-dontwarn org.objectweb.asm.**
-dontwarn com.zaxxer.sparsebits.**
