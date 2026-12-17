package app.ninive.core

import java.io.File
import java.io.RandomAccessFile

/** Seções da biblioteca. */
enum class Category(val label: String) {
    COMICS("Quadrinhos"),
    BOOKS("Livros"),
    DOCUMENTS("Documentos"),
    TEXTS("Textos"),
}

enum class Format(val label: String, val category: Category, vararg val extensions: String) {
    PDF("PDF", Category.DOCUMENTS, "pdf"),
    XPS("XPS", Category.DOCUMENTS, "xps", "oxps"),
    DJVU("DjVu", Category.BOOKS, "djvu", "djv"),
    POSTSCRIPT("PostScript", Category.DOCUMENTS, "ps", "eps"),
    EPUB("EPUB", Category.BOOKS, "epub"),
    MOBI("Kindle", Category.BOOKS, "mobi", "azw", "azw3", "azw4", "prc"),
    KFX("KFX", Category.BOOKS, "kfx", "kfx-zip"),
    FB2("FB2", Category.BOOKS, "fb2", "fbz"),
    IBA("iBooks Author", Category.BOOKS, "iba", "ibooks"),
    CBZ("CBZ", Category.COMICS, "cbz"),
    CBR("CBR", Category.COMICS, "cbr"),
    CB7("CB7", Category.COMICS, "cb7"),
    CBT("CBT", Category.COMICS, "cbt"),
    DOCX("Word", Category.DOCUMENTS, "docx"),
    DOC("Word 97-2003", Category.DOCUMENTS, "doc"),
    ODT("ODT", Category.DOCUMENTS, "odt"),
    RTF("RTF", Category.DOCUMENTS, "rtf"),
    PAGES("Pages", Category.DOCUMENTS, "pages"),
    MARKDOWN("Markdown", Category.TEXTS, "md", "markdown"),
    TEXT("Texto", Category.TEXTS, "txt", "log", "nfo"),
    ;

    val isComicArchive get() = this == CBZ || this == CBR || this == CB7 || this == CBT
    val isPlainText get() = this == TEXT || this == MARKDOWN

    companion object {
        private val byExtension: Map<String, Format> = entries.flatMap { f -> f.extensions.map { it to f } }.toMap()
        val allExtensions: List<String> = entries.flatMap { it.extensions.toList() }

        fun ofName(name: String): Format? {
            val lower = name.lowercase()
            if (lower.endsWith(".fb2.zip")) return FB2
            return byExtension[lower.substringAfterLast('.', "")]
        }
    }
}

/** Tipo real do conteúdo, pelos primeiros bytes: extensões trocadas são comuns (CBR que é ZIP, DOC que é RTF...). */
enum class Magic { ZIP, RAR, SEVEN_Z, TAR, PDF, DJVU, PS, EPS_BINARY, OLE, RTF, MOBI, KFX, GZIP, XML, UNKNOWN }

object Sniffer {
    fun sniff(file: File): Magic {
        val head = ByteArray(1024)
        val n = runCatching { RandomAccessFile(file, "r").use { it.read(head) } }.getOrDefault(-1)
        return if (n <= 0) Magic.UNKNOWN else sniff(head.copyOf(n))
    }

    fun sniff(b: ByteArray): Magic {
        fun at(i: Int, s: String) = b.size >= i + s.length && s.indices.all { b[i + it] == s[it].code.toByte() }
        fun hex(vararg v: Int) = b.size >= v.size && v.indices.all { b[it] == v[it].toByte() }
        return when {
            at(0, "PK\u0003\u0004") || at(0, "PK\u0005\u0006") -> Magic.ZIP
            at(0, "Rar!") -> Magic.RAR
            hex(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> Magic.SEVEN_Z
            at(0, "AT&TFORM") -> Magic.DJVU
            at(60, "BOOKMOBI") || at(60, "TEXtREAd") -> Magic.MOBI
            at(0, "CONT") || hex(0xEA, 0x44, 0x52, 0x4D) -> Magic.KFX
            hex(0xD0, 0xCF, 0x11, 0xE0) -> Magic.OLE
            hex(0xC5, 0xD0, 0xD3, 0xC6) -> Magic.EPS_BINARY
            hex(0x1F, 0x8B) -> Magic.GZIP
            at(0, "{\\rtf") -> Magic.RTF
            at(0, "%!PS") || at(0, "\u0004%!PS") -> Magic.PS
            at(257, "ustar") -> Magic.TAR
            String(b, Charsets.ISO_8859_1).contains("%PDF-") -> Magic.PDF
            String(b, Charsets.ISO_8859_1).trimStart('ï', '»', '¿', ' ', '\r', '\n').startsWith("<?xml") -> Magic.XML
            else -> Magic.UNKNOWN
        }
    }
}

/** Erro com mensagem pronta para mostrar a quem está lendo. */
open class BookException(message: String, cause: Throwable? = null) : Exception(message, cause)

class DrmException : BookException(
    "Este livro tem proteção (DRM) da loja e só abre no aplicativo em que foi comprado. O Nínive lê apenas arquivos sem proteção.",
)

class PasswordNeeded(val wrong: Boolean) : BookException(if (wrong) "Senha incorreta" else "Este arquivo pede senha")
