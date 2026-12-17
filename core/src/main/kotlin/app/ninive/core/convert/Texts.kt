package app.ninive.core.convert

import app.ninive.core.BookException
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Arquivo de texto com tudo o que é preciso para gravar de volta sem mudar a codificação. */
class TextFile(val text: String, val encoding: Encoding, val crlf: Boolean) {
    enum class Encoding(val label: String) { UTF8("UTF-8"), UTF8_BOM("UTF-8 com BOM"), UTF16LE("UTF-16"), UTF16BE("UTF-16 BE"), ANSI("Windows-1252"), DOS("DOS (CP437)") }

    companion object {
        /** Metade alta da página de código 437, a dos NFO: nem todo Android a traz. */
        private const val CP437 =
            "ÇüéâäàåçêëèïîìÄÅÉæÆôöòûùÿÖÜ¢£¥₧ƒáíóúñÑªº¿⌐¬½¼¡«»░▒▓│┤╡╢╖╕╣║╗╝╜╛┐└┴┬├─┼╞╟╚╔╩╦╠═╬╧╨╤╥╙╘╒╓╫╪┘┌█▄▌▐▀αßΓπΣσµτΦΘΩδ∞φε∩≡±≥≤⌠⌡÷≈°∙·√ⁿ²■ "

        private val ansi: Charset = runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)

        fun read(file: File): TextFile = decode(file.readBytes(), file.extension.equals("nfo", true))

        fun decode(b: ByteArray, dos: Boolean): TextFile {
            fun at(i: Int) = if (i < b.size) b[i].toInt() and 255 else -1
            val (raw, enc) = when {
                at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF -> String(b, 3, b.size - 3) to Encoding.UTF8_BOM
                at(0) == 0xFF && at(1) == 0xFE -> String(b, 2, b.size - 2, Charsets.UTF_16LE) to Encoding.UTF16LE
                at(0) == 0xFE && at(1) == 0xFF -> String(b, 2, b.size - 2, Charsets.UTF_16BE) to Encoding.UTF16BE
                else -> utf8(b)?.let { it to Encoding.UTF8 }
                    ?: if (dos) String(CharArray(b.size) { i -> at(i).let { c -> if (c < 128) c.toChar() else CP437[c - 128] } }) to Encoding.DOS
                    else String(b, ansi) to Encoding.ANSI
            }
            return TextFile(raw.replace("\r\n", "\n").replace('\r', '\n'), enc, "\r\n" in raw)
        }

        private fun utf8(b: ByteArray): String? = runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString()
        }.getOrNull()

        /** Grava por cima do arquivo de uma vez só. Texto que não cabe na codificação original passa a UTF-8. */
        fun write(file: File, text: String, encoding: Encoding, crlf: Boolean) {
            val t = if (crlf) text.replace("\n", "\r\n") else text
            val data = when (encoding) {
                Encoding.UTF8 -> t.toByteArray()
                Encoding.UTF8_BOM -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + t.toByteArray()
                Encoding.UTF16LE -> byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + t.toByteArray(Charsets.UTF_16LE)
                Encoding.UTF16BE -> byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + t.toByteArray(Charsets.UTF_16BE)
                Encoding.ANSI -> if (ansi.newEncoder().canEncode(t)) t.toByteArray(ansi) else t.toByteArray()
                Encoding.DOS -> if (t.all { it.code < 128 || it in CP437 }) ByteArray(t.length) { i -> t[i].let { c -> if (c.code < 128) c.code else 128 + CP437.indexOf(c) }.toByte() } else t.toByteArray()
            }
            val tmp = File(file.absoluteFile.parentFile, ".${file.name}.ninive-tmp")
            try {
                tmp.writeBytes(data)
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (e: java.io.IOException) {
                throw BookException("Não foi possível gravar ${file.name}: arquivo protegido ou aberto em outro programa", e)
            } finally {
                tmp.delete()
            }
        }
    }
}

internal object Texts {
    /** Acima disso a paginação demora demais: mostra o começo e avisa. */
    private const val LIMIT = 6_000_000

    private val chapter = Regex("(?iu)^\\s*((cap[íi]tulo|chapter|parte|part|livro|book)\\s+([\\divxlc]+|[a-zà-ú]+)\\b.{0,60}|pr[óo]logo|ep[íi]logo|pref[áa]cio|introdu[çc][ãa]o)\\s*$")

    fun convert(file: File): HtmlBook {
        val mono = !file.extension.equals("txt", true)
        val source = TextFile.read(file).text
        val text = if (source.length > LIMIT) source.substring(0, LIMIT) else source
        val book = HtmlBook(file.nameWithoutExtension)
        // "pre" mantém colunas e desenhos dos NFO; nos LOG a linha comprida quebra.
        book.css = if (file.extension.equals("nfo", true)) "p.l{margin:0;font-family:monospace;white-space:pre;line-height:1;font-size:.62em}"
        else if (mono) "p.l{margin:0;font-family:monospace;white-space:pre-wrap;font-size:.8em;text-align:left}" else "p.l{margin:0 0 .35em;white-space:pre-wrap}"
        val out = FlowWriter(book)
        if (text.length < source.length) out.block("<p><b>Arquivo muito grande: mostrando só o começo (${LIMIT / 1_000_000} milhões de caracteres de ${source.length / 1_000_000}).</b></p>")
        for (line in text.split('\n')) {
            val l = line.filter { it >= ' ' || it == '\t' }.replace("\t", "    ")
            when {
                l.isBlank() -> out.block("<p class=\"l\">&#160;</p>")
                !mono && l.length < 90 && chapter.matches(l) -> out.heading(1, Xml.esc(l.trim()), l.trim())
                else -> out.block("<p class=\"l\">${Xml.esc(l)}</p>")
            }
        }
        out.finish()
        return book
    }
}
