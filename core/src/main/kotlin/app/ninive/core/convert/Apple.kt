package app.ninive.core.convert

import app.ninive.core.BookException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import org.w3c.dom.Element
import org.w3c.dom.Node

/** Pages e iBooks Author. */
internal object Apple {
    sealed interface Result {
        class Book(val book: HtmlBook) : Result
        class Pdf(val data: ByteArray) : Result

        /** Pacote que já é um EPUB por dentro (livros .ibooks). */
        data object Epub : Result
    }

    fun convert(file: File): Result = Zip(file).use { zip ->
        if ("META-INF/container.xml" in zip.names) return Result.Epub
        // O Pages pode guardar o documento inteiro em PDF, idêntico ao original.
        zip.names.firstOrNull { it.endsWith("Preview.pdf", true) }?.let { n -> zip.read(n)?.takeIf { it.size > 100 }?.let { return Result.Pdf(it) } }
        val book = HtmlBook(file.nameWithoutExtension)
        val xml = zip.names.firstOrNull { it.equals("index.xml", true) || it.endsWith("/index.xml", true) }?.let { zip.read(it) }
            ?: zip.names.firstOrNull { it.endsWith("index.xml.gz", true) }?.let { n -> zip.read(n)?.let { GZIPInputStream(ByteArrayInputStream(it)).readBytes() } }
        when {
            xml != null -> iwork09(xml, zip, book)
            else -> iwa(zip, book)
        }
        Result.Book(book)
    }

    fun cover(file: File): ByteArray? = Zip(file).use { zip ->
        val best = listOf("preview.jpg", "Thumbnail.jpg", "preview-web.jpg", "iTunesArtwork")
        best.firstNotNullOfOrNull { b -> zip.names.firstOrNull { it.substringAfterLast('/').equals(b, true) } }?.let { zip.read(it) }?.takeIf { HtmlBook.imageType(it) != null }
    }

    private val headingName = Regex("(?iu)(title|t[íi]tulo|heading|cabe[çc]alho|chapter|cap[íi]tulo)\\s*(\\d)?")

    private fun level(style: String?): Int {
        if (style == null || Regex("(?iu)subt[íi]t").containsMatchIn(style)) return if (style == null) 0 else 2
        val m = headingName.find(style) ?: return 0
        return m.groupValues[2].toIntOrNull()?.coerceIn(1, 6) ?: 1
    }

    // ---- iWork '09 e iBooks Author: XML

    private fun iwork09(data: ByteArray, zip: Zip, book: HtmlBook) {
        val root = Xml.parse(data).documentElement
        val names = root.all("paragraphstyle").associate { s -> s.attr("ID") to (s.attr("name") ?: s.attr("parent-ident") ?: s.attr("ident")) }
        val out = FlowWriter(book)
        var images = 0
        val bodies = root.all("text-body").ifEmpty { listOf(root) }
        val seen = HashSet<Element>()

        fun inline(n: Node): String = buildString {
            var c = n.firstChild
            while (c != null) {
                if (c is Element) when (c.local) {
                    "br", "lnbr", "crbr", "pgbr" -> append("<br/>")
                    "tab" -> append(' ')
                    "link" -> append(inline(c))
                    "footnotebr", "insertion-point", "selection-start", "selection-end" -> Unit
                    "attachment", "attachment-ref", "media", "image" -> c.all("data").firstNotNullOfOrNull { it.attr("path") }?.let { path ->
                        val full = zip.names.firstOrNull { it == path || it.endsWith("/$path") }
                        full?.let { zip.read(it) }?.let { book.image("p${images++}", it) }?.let { append("<img src=\"$it\"/>") }
                    }
                    else -> append(inline(c))
                } else if (c.nodeType == Node.TEXT_NODE) append(Xml.esc(c.nodeValue))
                c = c.nextSibling
            }
        }
        for (b in bodies) for (p in b.all("p")) {
            if (!seen.add(p)) continue
            val html = inline(p)
            val h = level(names[p.attr("style")])
            when {
                html.isBlank() -> out.block("<p>&#160;</p>")
                h > 0 -> out.heading(h, html, html.replace(Regex("<[^>]*>"), "").unescape())
                else -> out.block("<p>$html</p>")
            }
        }
        out.finish()
    }

    // ---- iWork 2013 em diante: IWA (Snappy + Protocol Buffers)

    private class Obj(val type: Int, val data: ByteArray)

    private fun iwa(zip: Zip, book: HtmlBook) {
        val objects = HashMap<Long, Obj>()
        fun archive(d: ByteArray) = runCatching { parseArchive(unframe(d), objects) }
        zip.names.filter { it.endsWith(".iwa") }.forEach { n -> zip.read(n)?.let { archive(it) } }
        zip.names.firstOrNull { it.endsWith("Index.zip", true) }?.let { zip.read(it) }?.let { inner ->
            ZipInputStream(ByteArrayInputStream(inner)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.name.endsWith(".iwa")) archive(z.readBytes())
                }
            }
        }
        fun styleName(id: Long?): String? {
            var at = id
            repeat(8) {
                val o = objects[at ?: return null] ?: return null
                val base = Proto(o.data).message(1) ?: return null
                base.string(1)?.let { return it }
                at = base.message(3)?.number(1)
            }
            return null
        }

        val stories = objects.entries.filter { it.value.type == 2001 || it.value.type == 2005 }.sortedBy { it.key }.mapNotNull { (_, o) ->
            val p = Proto(o.data)
            val text = p.strings(3).joinToString("")
            if (text.isBlank()) null else Triple(p.number(1)?.toInt() ?: 3, text, p.message(5)?.messages(1).orEmpty().map { (it.number(1) ?: 0L).toInt() to it.message(2)?.number(1) })
        }
        // 0 = corpo do documento; documentos de layout só têm caixas de texto (3).
        val used = stories.filter { it.first == 0 }.ifEmpty { stories.filter { it.first == 3 } }
        if (used.isEmpty()) throw BookException("Não foi possível ler o texto deste documento do Pages")
        val out = FlowWriter(book)
        for ((_, text, styles) in used) {
            var at = 0
            var next = 0
            var style: Long? = null
            for (line in text.split('\n')) {
                while (next < styles.size && styles[next].first <= at) style = styles[next++].second
                at += line.length + 1
                val clean = line.filter { it >= ' ' || it == '\t' || it == ' ' }.replace("￼", "")
                val html = Xml.esc(clean).replace(" ", "<br/>").replace("\t", " ")
                val h = level(styleName(style))
                when {
                    html.isBlank() -> out.block("<p>&#160;</p>")
                    h > 0 -> out.heading(h, html, clean)
                    else -> out.block("<p>$html</p>")
                }
            }
        }
        out.finish()
    }

    private fun unframe(d: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var p = 0
        while (p + 4 <= d.size) {
            val n = (d[p + 1].toInt() and 255) or (d[p + 2].toInt() and 255 shl 8) or (d[p + 3].toInt() and 255 shl 16)
            if (d[p].toInt() != 0 || p + 4 + n > d.size) throw BookException("Arquivo do Pages corrompido")
            out.write(snappy(d, p + 4, n))
            p += 4 + n
        }
        return out.toByteArray()
    }

    private fun snappy(d: ByteArray, from: Int, len: Int): ByteArray {
        var p = from
        val end = from + len
        fun u() = d[p++].toInt() and 255
        var size = 0
        var shift = 0
        while (true) {
            val b = u()
            size = size or (b and 0x7F shl shift)
            if (b and 0x80 == 0) break
            shift += 7
        }
        if (size < 0 || size > 64_000_000) throw BookException("Arquivo do Pages corrompido")
        val o = ByteArray(size)
        var n = 0
        while (p < end && n < size) {
            val t = u()
            if (t and 3 == 0) {
                var l = t shr 2
                if (l >= 60) {
                    val extra = l - 59
                    l = 0
                    for (i in 0 until extra) l = l or (u() shl (8 * i))
                }
                l++
                System.arraycopy(d, p, o, n, l)
                p += l
                n += l
            } else {
                val l: Int
                val off: Int
                when (t and 3) {
                    1 -> { l = (t shr 2 and 7) + 4; off = (t shr 5 shl 8) or u() }
                    2 -> { l = (t shr 2) + 1; off = u() or (u() shl 8) }
                    else -> { l = (t shr 2) + 1; off = u() or (u() shl 8) or (u() shl 16) or (u() shl 24) }
                }
                repeat(l) { o[n] = o[n - off]; n++ }
            }
        }
        return o
    }

    private fun parseArchive(d: ByteArray, out: HashMap<Long, Obj>) {
        var p = 0
        while (p < d.size) {
            var len = 0
            var shift = 0
            while (true) {
                val b = d[p++].toInt() and 255
                len = len or (b and 0x7F shl shift)
                if (b and 0x80 == 0) break
                shift += 7
            }
            val info = Proto(d.copyOfRange(p, p + len))
            p += len
            val id = info.number(1) ?: 0
            info.messages(2).forEachIndexed { i, m ->
                val size = (m.number(3) ?: 0).toInt()
                if (i == 0) out[id] = Obj((m.number(1) ?: 0).toInt(), d.copyOfRange(p, p + size))
                p += size
            }
        }
    }

    /** Campos de uma mensagem Protocol Buffers, sem esquema. */
    private class Proto(d: ByteArray) {
        private val fields = HashMap<Int, ArrayList<Any>>()

        init {
            var p = 0
            fun varint(): Long {
                var v = 0L
                var s = 0
                while (true) {
                    val b = d[p++].toInt() and 255
                    v = v or ((b and 0x7F).toLong() shl s)
                    if (b and 0x80 == 0) return v
                    s += 7
                }
            }
            while (p < d.size) {
                val key = varint().toInt()
                val value: Any = when (key and 7) {
                    0 -> varint()
                    1 -> { p += 8; 0L }
                    2 -> { val n = varint().toInt(); d.copyOfRange(p, p + n).also { p += n } }
                    5 -> { p += 4; 0L }
                    else -> break
                }
                fields.getOrPut(key ushr 3) { ArrayList() } += value
            }
        }

        fun number(f: Int) = fields[f]?.firstOrNull() as? Long
        fun string(f: Int) = (fields[f]?.firstOrNull() as? ByteArray)?.let { String(it) }
        fun strings(f: Int) = fields[f].orEmpty().filterIsInstance<ByteArray>().map { String(it) }
        fun message(f: Int) = (fields[f]?.firstOrNull() as? ByteArray)?.let { b -> runCatching { Proto(b) }.getOrNull() }
        fun messages(f: Int) = fields[f].orEmpty().filterIsInstance<ByteArray>().mapNotNull { b -> runCatching { Proto(b) }.getOrNull() }
    }
}
