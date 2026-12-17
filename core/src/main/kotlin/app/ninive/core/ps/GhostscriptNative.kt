package app.ninive.core.ps

import app.ninive.core.BookException
import java.io.File

/** Função de native/gs_jni.c. */
internal object GhostscriptNative {
    init { System.loadLibrary("ninive_gs") }

    @JvmStatic external fun toPdf(input: ByteArray, output: ByteArray, tmp: ByteArray, eps: Boolean): String?
}

object PostScript {
    /** O Ghostscript usa estado global: uma conversão por vez. */
    @Synchronized
    fun toPdf(input: File, output: File, tmp: File) {
        tmp.mkdirs()
        val head = input.inputStream().use { i -> ByteArray(256).let { b -> String(b, 0, maxOf(0, i.read(b)), Charsets.ISO_8859_1) } }
        val eps = input.extension.equals("eps", true) || "EPSF-" in head
        val error = GhostscriptNative.toPdf(utf8(input), utf8(output), utf8(tmp), eps)
        if (error != null || !output.isFile || output.length() == 0L) {
            output.delete()
            throw BookException("Não foi possível ler este PostScript", error?.let { IllegalStateException(it) })
        }
    }

    private fun utf8(f: File) = f.absolutePath.toByteArray(Charsets.UTF_8)
}
