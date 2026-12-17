package app.ninive.core.convert

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.ErrorHandler
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException

internal object Xml {
    /** Lê XML sem buscar entidades externas (nem na rede, nem no disco). */
    fun parse(data: ByteArray): Document = parse(ByteArrayInputStream(data))

    fun parse(input: InputStream): Document {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = false
        runCatching { f.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        val b = f.newDocumentBuilder()
        b.setEntityResolver { _, _ -> InputSource(ByteArrayInputStream(ByteArray(0))) }
        b.setErrorHandler(object : ErrorHandler {
            override fun warning(e: SAXParseException) = Unit
            override fun error(e: SAXParseException) = Unit
            override fun fatalError(e: SAXParseException) = throw e
        })
        return b.parse(input)
    }

    fun esc(s: String): String {
        val sb = StringBuilder(s.length + 16)
        for (c in s) when {
            c == '&' -> sb.append("&amp;")
            c == '<' -> sb.append("&lt;")
            c == '>' -> sb.append("&gt;")
            c == '"' -> sb.append("&quot;")
            c.code < 32 && c != '\n' && c != '\t' -> Unit
            c == '￾' || c == '￿' -> Unit
            else -> sb.append(c)
        }
        return sb.toString()
    }
}

/** Filhos que são elementos. */
internal val Node.elements: Sequence<Element>
    get() = sequence {
        var c = firstChild
        while (c != null) {
            if (c is Element) yield(c)
            c = c.nextSibling
        }
    }

/** Nome sem o prefixo ("w:p" -> "p"). */
internal val Element.local: String get() = tagName.substringAfter(':')
internal fun Element.child(name: String): Element? = elements.firstOrNull { it.local == name }

/** Todos os descendentes com esse nome, sem prefixo, na ordem do documento. */
internal fun Element.all(name: String): List<Element> {
    val l = getElementsByTagName("*")
    return (0 until l.length).mapNotNull { i -> (l.item(i) as Element).takeIf { it.local == name } }
}

/** Atributo pelo nome sem prefixo. */
internal fun Element.attr(name: String): String? {
    for (i in 0 until attributes.length) {
        val a = attributes.item(i)
        if (a.nodeName.substringAfter(':') == name) return a.nodeValue
    }
    return null
}

/** Livro montado em memória, gravado como EPUB para o MuPDF paginar. */
internal class HtmlBook(val title: String, val author: String = "") {
    class Chapter(val file: String, val html: String)
    class TocEntry(val title: String, val target: String, val depth: Int)

    val chapters = ArrayList<Chapter>()
    val toc = ArrayList<TocEntry>()
    val files = LinkedHashMap<String, ByteArray>()
    var css = ""

    fun chapter(body: String, file: String = "c%04d.xhtml".format(chapters.size)): String {
        chapters += Chapter(file, body)
        return file
    }

    /** Guarda uma imagem e devolve o caminho, ou null se não for um tipo conhecido. */
    fun image(name: String, data: ByteArray): String? {
        val ext = imageType(data) ?: return null
        val path = "img/${name.replace(Regex("[^A-Za-z0-9_-]"), "_")}.$ext"
        files.putIfAbsent(path, data)
        return path
    }

    /** Livro sem sumário próprio: monta um com os títulos do texto. */
    private fun tocFromHeadings() {
        val heading = Regex("(?is)<h([1-3])\\b([^>]*)>(.*?)</h\\1>")
        for (i in chapters.indices) {
            val c = chapters[i]
            var n = 0
            val html = heading.replace(c.html) { m ->
                val label = m.groupValues[3].replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().unescape()
                if (label.isEmpty()) return@replace m.value
                val id = "toc${i}_${n++}"
                toc += TocEntry(label.take(200), "${c.file}#$id", m.groupValues[1].toInt() - 1)
                "<a id=\"$id\"></a>${m.value}"
            }
            chapters[i] = Chapter(c.file, html)
        }
    }

    fun write(target: File) {
        if (toc.isEmpty()) tocFromHeadings()
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        ZipOutputStream(tmp.outputStream().buffered(256 * 1024)).use { z ->
            val mime = "application/epub+zip".toByteArray()
            z.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mime.size.toLong()
                compressedSize = size
                crc = CRC32().also { it.update(mime) }.value
            })
            z.write(mime)
            z.closeEntry()
            fun put(name: String, data: ByteArray) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
            fun put(name: String, text: String) = put(name, text.toByteArray())
            put(
                "META-INF/container.xml",
                """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            )
            val used = chapters.ifEmpty { listOf(Chapter("c0000.xhtml", "<p></p>")) }
            put("book.opf", buildString {
                append("""<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">""")
                append("<dc:identifier id=\"id\">ninive</dc:identifier><dc:title>${Xml.esc(title)}</dc:title><dc:creator>${Xml.esc(author)}</dc:creator></metadata><manifest>")
                append("<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/><item id=\"css\" href=\"book.css\" media-type=\"text/css\"/>")
                used.forEachIndexed { i, c -> append("<item id=\"c$i\" href=\"${c.file}\" media-type=\"application/xhtml+xml\"/>") }
                files.keys.forEachIndexed { i, f -> append("<item id=\"f$i\" href=\"$f\" media-type=\"${mediaType(f)}\"/>") }
                append("</manifest><spine toc=\"ncx\">")
                used.indices.forEach { append("<itemref idref=\"c$it\"/>") }
                append("</spine></package>")
            })
            put("toc.ncx", ncx())
            put("book.css", BASE_CSS + css)
            for (c in used) {
                val full = c.html.trimStart('﻿', ' ', '\n', '\r', '\t').let { it.startsWith("<?xml") || it.startsWith("<!DOCTYPE", true) || it.startsWith("<html", true) }
                put(
                    c.file,
                    if (full) c.html else "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title></title><link rel=\"stylesheet\" type=\"text/css\" href=\"book.css\"/></head><body>${c.html}</body></html>",
                )
            }
            files.forEach { (n, d) -> put(n, d) }
        }
        target.delete()
        if (!tmp.renameTo(target)) error("Falha ao gravar ${target.name}")
    }

    private fun ncx() = buildString {
        append("""<?xml version="1.0" encoding="utf-8"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head/><docTitle><text>${Xml.esc(title)}</text></docTitle><navMap>""")
        var open = 0
        toc.forEachIndexed { i, t ->
            // Nunca pula níveis: um item só pode ser filho do anterior.
            val depth = minOf(t.depth, open)
            while (open > depth) { append("</navPoint>"); open-- }
            append("<navPoint id=\"n$i\" playOrder=\"${i + 1}\"><navLabel><text>${Xml.esc(t.title)}</text></navLabel><content src=\"${Xml.esc(t.target)}\"/>")
            open++
        }
        repeat(open) { append("</navPoint>") }
        append("</navMap></ncx>")
    }

    companion object {
        const val BASE_CSS = """
h1{font-size:1.7em;margin:1em 0 .6em}h2{font-size:1.4em;margin:1em 0 .5em}h3{font-size:1.2em;margin:.9em 0 .4em}
p{margin:0 0 .6em}img{max-width:100%}table{border-collapse:collapse;margin:.6em 0}td,th{border:1px solid #999;padding:.25em .45em;vertical-align:top}
pre{font-family:monospace;white-space:pre-wrap;margin:0}blockquote{margin:.6em 1.5em}.c{text-align:center}.r{text-align:right}.j{text-align:justify}
.cover{text-align:center;margin:0}
"""

        fun imageType(d: ByteArray): String? {
            fun b(i: Int) = if (i < d.size) d[i].toInt() and 255 else -1
            return when {
                b(0) == 0xFF && b(1) == 0xD8 -> "jpg"
                b(0) == 0x89 && b(1) == 'P'.code -> "png"
                b(0) == 'G'.code && b(1) == 'I'.code && b(2) == 'F'.code -> "gif"
                b(0) == 'B'.code && b(1) == 'M'.code -> "bmp"
                (b(0) == 'I'.code && b(1) == 'I'.code && b(2) == 42) || (b(0) == 'M'.code && b(1) == 'M'.code && b(3) == 42) -> "tif"
                b(0) == 0x49 && b(1) == 0x49 && b(2) == 0xBC -> "jxr"
                b(0) == 'R'.code && b(8) == 'W'.code && b(9) == 'E'.code -> "webp"
                else -> null
            }
        }

        fun mediaType(f: String) = when (f.substringAfterLast('.')) {
            "jpg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            "css" -> "text/css"
            "ttf", "otf" -> "font/otf"
            else -> "application/octet-stream"
        }
    }
}

/** Metadados e capa de um EPUB pronto. */
internal class EpubInfo(val title: String?, val author: String?, val series: String?, val number: Double?, val cover: ByteArray?, val encrypted: Boolean) {
    companion object {
        fun read(file: File): EpubInfo = ZipFile(file).use { zip ->
            fun bytes(path: String): ByteArray? {
                val e = zip.getEntry(path)
                    ?: runCatching { zip.getEntry(java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8")) }.getOrNull()
                    ?: return null
                return zip.getInputStream(e).use { it.readBytes() }
            }

            val container = Xml.parse(bytes("META-INF/container.xml") ?: error("sem container.xml")).documentElement
            val opfPath = container.all("rootfile").first().getAttribute("full-path")
            val opf = Xml.parse(bytes(opfPath) ?: error("sem OPF")).documentElement
            val meta = opf.child("metadata")
            val items = opf.child("manifest")?.elements?.toList().orEmpty()
            val metas = meta?.elements?.filter { it.local == "meta" }?.toList().orEmpty()
            fun named(n: String) = metas.firstOrNull { it.getAttribute("name") == n }?.getAttribute("content")?.ifBlank { null }
            fun property(n: String) = metas.firstOrNull { it.getAttribute("property") == n }?.textContent?.trim()?.ifBlank { null }
            val base = opfPath.substringBeforeLast('/', "")
            fun resolve(href: String): String {
                val parts = ArrayList(base.split('/').filter { it.isNotEmpty() })
                for (s in href.substringBefore('#').split('/')) when (s) {
                    "", "." -> Unit
                    ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                    else -> parts += s
                }
                return parts.joinToString("/")
            }

            val coverId = named("cover")
            fun isImage(e: Element) = e.getAttribute("media-type").startsWith("image/")
            val item = items.firstOrNull { "cover-image" in it.getAttribute("properties").split(' ') }
                ?: items.firstOrNull { it.getAttribute("id") == coverId && isImage(it) }
                ?: items.firstOrNull { isImage(it) && (it.getAttribute("id") + it.getAttribute("href")).contains("cover", true) }
            val cover = item?.let { bytes(resolve(it.getAttribute("href"))) }?.takeIf { HtmlBook.imageType(it) != null }
            val rights = bytes("META-INF/encryption.xml")?.let { String(it) }.orEmpty()
            EpubInfo(
                meta?.child("title")?.textContent?.trim()?.ifBlank { null },
                meta?.elements?.filter { it.local == "creator" }?.map { it.textContent.trim() }?.filter { it.isNotEmpty() }?.joinToString(", ")?.ifBlank { null },
                named("calibre:series") ?: property("belongs-to-collection"),
                (named("calibre:series_index") ?: property("group-position"))?.toDoubleOrNull(),
                cover,
                // Fontes ofuscadas usam só estes algoritmos; qualquer outro é conteúdo protegido.
                Regex("Algorithm=\"([^\"]+)\"").findAll(rights).any { m ->
                    "idpf.org/2008/embedding" !in m.groupValues[1] && "ns.adobe.com/pdf/enc#RC" !in m.groupValues[1]
                },
            )
        }
    }
}

/** EPUB de layout fixo em que cada página é uma única imagem (quadrinhos, infantis, revistas). */
internal object FixedEpub {
    /** Caminhos das imagens na ordem de leitura, ou null se o livro não for desse tipo. */
    fun pages(file: File): List<String>? = ZipFile(file).use { zip ->
        fun xml(path: String) = zip.getEntry(path)?.let { e -> zip.getInputStream(e).use { Xml.parse(it).documentElement } }
        val opfPath = xml("META-INF/container.xml")?.all("rootfile")?.firstOrNull()?.getAttribute("full-path") ?: return null
        val opf = xml(opfPath) ?: return null
        val fixed = opf.child("metadata")?.elements?.any { m ->
            (m.getAttribute("property") == "rendition:layout" && m.textContent.trim() == "pre-paginated") ||
                (m.getAttribute("name") == "fixed-layout" && m.getAttribute("content") == "true")
        } == true
        if (!fixed) return null
        fun join(base: String, href: String): String {
            val parts = ArrayList(base.substringBeforeLast('/', "").split('/').filter { it.isNotEmpty() })
            for (s in java.net.URLDecoder.decode(href.substringBefore('#').replace("+", "%2B"), "UTF-8").split('/')) when (s) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts += s
            }
            return parts.joinToString("/")
        }
        val items = opf.child("manifest")?.elements?.associate { it.getAttribute("id") to it.getAttribute("href") }.orEmpty()
        val spine = opf.child("spine")?.elements?.mapNotNull { items[it.getAttribute("idref")] }?.map { join(opfPath, it) }?.toList().orEmpty()
        val out = ArrayList<String>()
        for (page in spine) {
            val root = runCatching { xml(page) }.getOrNull() ?: return null
            val images = root.all("img").mapNotNull { it.attr("src") } + root.all("image").mapNotNull { it.attr("href") }
            val text = root.child("body")?.textContent?.trim().orEmpty()
            // Página com texto de verdade ou várias imagens: melhor deixar o texto dinâmico cuidar.
            if (images.size != 1 || text.length > 40) return null
            out += join(page, images[0])
        }
        out.ifEmpty { null }
    }
}
