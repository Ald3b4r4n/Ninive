package app.ninive.core.convert

import app.ninive.core.BookException
import java.io.File
import java.util.zip.ZipFile
import org.w3c.dom.Element
import org.w3c.dom.Node

/** Formatação de um trecho de texto, comum a DOCX, ODT, RTF e DOC. */
internal data class RunStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val sup: Boolean = false,
    val sub: Boolean = false,
    val size: Float = 0f,
    val color: String? = null,
    val mono: Boolean = false,
) {
    /** [base] é o corpo do texto: só tamanhos bem diferentes viram estilo, para respeitar o ajuste de fonte do leitor. */
    fun wrap(html: String, base: Float): String {
        if (html.isEmpty()) return html
        val css = buildString {
            if (size > 0 && base > 0 && Math.abs(size / base - 1) > 0.08f) append("font-size:${"%.2f".format(java.util.Locale.ROOT, size / base)}em;")
            if (color != null && color != "000000" && color != "auto") append("color:#$color;")
            if (mono) append("font-family:monospace;")
        }
        var h = html
        if (css.isNotEmpty()) h = "<span style=\"$css\">$h</span>"
        if (sup) h = "<sup>$h</sup>"
        if (sub) h = "<sub>$h</sub>"
        if (strike) h = "<s>$h</s>"
        if (underline) h = "<u>$h</u>"
        if (italic) h = "<i>$h</i>"
        if (bold) h = "<b>$h</b>"
        return h
    }
}

/** Corpo do texto contínuo, com títulos virando capítulos e sumário. */
internal class FlowWriter(private val book: HtmlBook) {
    private val sb = StringBuilder()
    private var file = "c0000.xhtml"
    private var anchors = 0
    private var listTag: String? = null

    fun block(html: String) {
        endList()
        sb.append(html).append('\n')
        // Capítulos enormes deixam a paginação lenta: corta em um limite de bloco.
        if (sb.length > 400_000) flush()
    }

    fun heading(level: Int, html: String, plain: String) {
        endList()
        if (level == 1 && sb.length > 4000) flush()
        val id = "h${anchors++}"
        if (plain.isNotBlank()) book.toc += HtmlBook.TocEntry(plain.trim().take(200), "$file#$id", level - 1)
        sb.append("<h${level.coerceIn(1, 6)} id=\"$id\">").append(html).append("</h${level.coerceIn(1, 6)}>\n")
    }

    fun item(html: String, ordered: Boolean, level: Int) {
        val tag = if (ordered) "ol" else "ul"
        if (listTag != tag) {
            endList()
            listTag = tag
            sb.append("<$tag>")
        }
        sb.append(if (level > 0) "<li style=\"margin-left:${level * 1.5}em\">" else "<li>").append(html).append("</li>")
    }

    private fun endList() {
        listTag?.let { sb.append("</$it>\n") }
        listTag = null
    }

    private fun flush() {
        endList()
        if (sb.isBlank()) return
        book.chapter(sb.toString(), file)
        sb.clear()
        file = "c%04d.xhtml".format(book.chapters.size)
    }

    fun finish() {
        flush()
        if (book.chapters.isEmpty()) throw BookException("O documento está vazio")
    }
}

internal class Zip(file: File) : java.io.Closeable {
    private val zip = ZipFile(file)
    val names: List<String> = zip.entries().asSequence().map { it.name }.toList()
    fun read(name: String): ByteArray? = zip.getEntry(name.removePrefix("/"))?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
    fun xml(name: String): Element? = read(name)?.let { Xml.parse(it).documentElement }
    override fun close() = zip.close()
}

// ---------------------------------------------------------------- DOCX

internal object Docx {
    private class Style(val heading: Int, val run: RunStyle, val align: String?, val parent: String?, val list: Pair<String, String>?)

    private class Ctx(val zip: Zip, val book: HtmlBook) {
        val styles = HashMap<String, Style>()
        val rels = HashMap<String, Pair<String, Boolean>>()
        val ordered = HashMap<String, Boolean>()
        val notes = LinkedHashMap<String, String>()
        var base = 11f
        var images = 0
    }

    fun convert(file: File): HtmlBook = Zip(file).use { zip ->
        val main = zip.xml("_rels/.rels")?.elements?.firstOrNull { it.getAttribute("Type").endsWith("/officeDocument") }?.getAttribute("Target")?.removePrefix("/") ?: "word/document.xml"
        val doc = zip.xml(main) ?: throw BookException("Documento do Word corrompido")
        val dir = main.substringBeforeLast('/', "")
        val core = runCatching { zip.xml("docProps/core.xml") }.getOrNull()
        val book = HtmlBook(core?.child("title")?.textContent?.trim().orEmpty().ifEmpty { file.nameWithoutExtension }, core?.child("creator")?.textContent?.trim().orEmpty())
        val c = Ctx(zip, book)
        zip.xml("$dir/_rels/${main.substringAfterLast('/')}.rels")?.elements?.forEach { r ->
            val ext = r.getAttribute("TargetMode") == "External"
            val t = r.getAttribute("Target")
            c.rels[r.getAttribute("Id")] = (if (ext) t else if (t.startsWith("/")) t.drop(1) else "$dir/$t".replace("/./", "/")) to ext
        }
        zip.xml("$dir/styles.xml")?.let { styles(it, c) }
        zip.xml("$dir/numbering.xml")?.let { n ->
            val abs = n.elements.filter { it.local == "abstractNum" }.associate { a ->
                a.attr("abstractNumId") to a.elements.filter { it.local == "lvl" }.associate { it.attr("ilvl") to it.child("numFmt")?.attr("val") }
            }
            n.elements.filter { it.local == "num" }.forEach { num ->
                abs[num.child("abstractNumId")?.attr("val")]?.forEach { (lvl, fmt) -> c.ordered["${num.attr("numId")}/$lvl"] = fmt != "bullet" && fmt != "none" }
            }
        }
        val out = FlowWriter(book)
        val body = doc.child("body") ?: throw BookException("Documento do Word corrompido")
        blocks(body, c) { out.it() }
        for ((kind, label) in listOf("footnotes" to "Notas", "endnotes" to "Notas finais")) {
            val notes = zip.xml("$dir/$kind.xml")?.elements?.filter { it.attr("type") == null }?.toList().orEmpty()
            if (notes.isEmpty()) continue
            out.block("<h3>$label</h3>")
            notes.forEach { n -> out.block("<p><b>${n.attr("id")}.</b> ${n.elements.filter { it.local == "p" }.joinToString("<br/>") { runs(it, c, RunStyle()) }}</p>") }
        }
        out.finish()
        book
    }

    private fun styles(root: Element, c: Ctx) {
        val def = root.child("docDefaults")?.child("rPrDefault")?.child("rPr")
        def?.child("sz")?.attr("val")?.toFloatOrNull()?.let { c.base = it / 2 }
        for (s in root.elements.filter { it.local == "style" }) {
            val id = s.attr("styleId") ?: continue
            val name = s.child("name")?.attr("val").orEmpty().lowercase()
            val level = s.child("pPr")?.child("outlineLvl")?.attr("val")?.toIntOrNull()
            val heading = Regex("^heading (\\d)").find(name)?.groupValues?.get(1)?.toInt() ?: if (name == "title") 1 else if (level != null && level < 9) level + 1 else 0
            c.styles[id] = Style(heading, run(s.child("rPr"), RunStyle()), s.child("pPr")?.child("jc")?.attr("val"), s.child("basedOn")?.attr("val"), list(s.child("pPr")))
            if (s.attr("default") == "1" && s.attr("type") == "paragraph") s.child("rPr")?.child("sz")?.attr("val")?.toFloatOrNull()?.let { c.base = it / 2 }
        }
    }

    /** Número da lista e nível, ou null. */
    private fun list(pr: Element?): Pair<String, String>? {
        val num = pr?.child("numPr") ?: return null
        return num.child("numId")?.attr("val")?.let { it to (num.child("ilvl")?.attr("val") ?: "0") }
    }

    private fun chain(id: String?, c: Ctx): List<Style> {
        val out = ArrayList<Style>()
        var s = id
        while (s != null && out.size < 12) {
            val st = c.styles[s] ?: break
            out += st
            s = st.parent
        }
        return out
    }

    private fun on(e: Element?, current: Boolean) = if (e == null) current else e.attr("val").let { it == null || it !in setOf("0", "false", "none", "off") }

    private fun run(p: Element?, s: RunStyle): RunStyle {
        if (p == null) return s
        val vert = p.child("vertAlign")?.attr("val")
        val font = p.child("rFonts")?.attr("ascii").orEmpty().lowercase()
        return s.copy(
            bold = on(p.child("b"), s.bold), italic = on(p.child("i"), s.italic), underline = on(p.child("u"), s.underline), strike = on(p.child("strike"), s.strike),
            sup = if (vert != null) vert == "superscript" else s.sup, sub = if (vert != null) vert == "subscript" else s.sub,
            size = p.child("sz")?.attr("val")?.toFloatOrNull()?.div(2) ?: s.size,
            color = p.child("color")?.attr("val")?.takeIf { it.length == 6 } ?: s.color,
            mono = if (font.isNotEmpty()) "courier" in font || "consol" in font || "mono" in font else s.mono,
        )
    }

    private fun blocks(parent: Element, c: Ctx, emit: (FlowWriter.() -> Unit) -> Unit) {
        for (e in parent.elements) when (e.local) {
            "p" -> paragraph(e, c, emit)
            "tbl" -> table(e, c).let { emit { block(it) } }
            "sdt" -> e.child("sdtContent")?.let { blocks(it, c, emit) }
            "ins", "customXml", "smartTag" -> blocks(e, c, emit)
        }
    }

    private fun paragraph(p: Element, c: Ctx, emit: (FlowWriter.() -> Unit) -> Unit) {
        val pr = p.child("pPr")
        val styles = chain(pr?.child("pStyle")?.attr("val"), c)
        val heading = styles.firstOrNull { it.heading > 0 }?.heading ?: 0
        val style = styles.asReversed().fold(RunStyle()) { a, s -> merge(a, s.run) }
        val html = runs(p, c, if (heading > 0) style.copy(bold = false, size = 0f) else style)
        if (html.isBlank()) {
            emit { block("<p>&#160;</p>") }
            return
        }
        if (heading > 0) {
            emit { heading(heading, html, html.replace(Regex("<[^>]*>"), "").unescape()) }
            return
        }
        val item = list(pr) ?: styles.firstNotNullOfOrNull { it.list }
        if (item != null && item.first != "0") {
            emit { item(html, c.ordered["${item.first}/${item.second}"] == true, item.second.toIntOrNull() ?: 0) }
            return
        }
        val css = buildString {
            when (pr?.child("jc")?.attr("val") ?: styles.firstNotNullOfOrNull { it.align }) {
                "center" -> append("text-align:center;")
                "right", "end" -> append("text-align:right;")
                "both", "distribute" -> append("text-align:justify;")
                "left", "start" -> append("text-align:left;")
            }
            val ind = pr?.child("ind")
            (ind?.attr("left") ?: ind?.attr("start"))?.toFloatOrNull()?.takeIf { it > 0 }?.let { append("margin-left:${it / 240}em;") }
            ind?.attr("firstLine")?.toFloatOrNull()?.takeIf { it > 0 }?.let { append("text-indent:${it / 240}em;") }
        }
        val breakBefore = pr?.child("pageBreakBefore") != null
        emit { block("<p style=\"$css${if (breakBefore) "page-break-before:always;" else ""}\">$html</p>") }
    }

    private fun merge(a: RunStyle, b: RunStyle) = RunStyle(
        a.bold || b.bold, a.italic || b.italic, a.underline || b.underline, a.strike || b.strike, a.sup || b.sup, a.sub || b.sub,
        if (b.size > 0) b.size else a.size, b.color ?: a.color, a.mono || b.mono,
    )

    private fun runs(p: Element, c: Ctx, style: RunStyle): String = buildString {
        for (e in p.elements) when (e.local) {
            "r" -> append(text(e, c, style))
            "hyperlink" -> {
                val inner = runs(e, c, style)
                val target = e.attr("id")?.let { c.rels[it] }?.takeIf { it.second }?.first
                if (target != null) append("<a href=\"${Xml.esc(target)}\">$inner</a>") else append(inner)
            }
            "ins", "smartTag", "fldSimple", "dir", "bdo" -> append(runs(e, c, style))
            "sdt" -> e.child("sdtContent")?.let { append(runs(it, c, style)) }
            "oMath", "oMathPara" -> append("<i>${Xml.esc(e.textContent)}</i>")
        }
    }

    private fun text(r: Element, c: Ctx, inherited: RunStyle): String {
        val pr = r.child("rPr")
        if (pr?.child("vanish") != null) return ""
        val named = chain(pr?.child("rStyle")?.attr("val"), c).asReversed().fold(inherited) { a, s -> merge(a, s.run) }
        val style = run(pr, named)
        return buildString {
            val plain = StringBuilder()
            fun flush() {
                append(style.wrap(Xml.esc(plain.toString()), c.base))
                plain.clear()
            }
            fun walk(node: Element) {
                for (e in node.elements) when (e.local) {
                    "t" -> plain.append(e.textContent)
                    "tab" -> plain.append(' ')
                    "noBreakHyphen" -> plain.append('‑')
                    "sym" -> e.attr("char")?.toIntOrNull(16)?.let { plain.append(if (it and 0xF000 == 0xF000) '•' else it.toChar()) }
                    "br", "cr" -> { flush(); append("<br/>") }
                    "footnoteReference", "endnoteReference" -> { flush(); append("<sup>${e.attr("id")}</sup>") }
                    "drawing", "pict", "object" -> { flush(); append(picture(e, c)) }
                    "AlternateContent" -> (e.child("Choice") ?: e.child("Fallback"))?.let { walk(it) }
                }
            }
            walk(r)
            flush()
        }
    }

    private fun picture(e: Element, c: Ctx): String {
        val out = StringBuilder()
        val ids = e.all("blip").mapNotNull { it.attr("embed") } + e.all("imagedata").mapNotNull { it.attr("id") }
        for (id in ids.distinct()) {
            val data = c.rels[id]?.takeIf { !it.second }?.let { c.zip.read(it.first) } ?: continue
            c.book.image("d${c.images++}", data)?.let { out.append("<img src=\"$it\"/>") }
        }
        // Caixas de texto: o conteúdo é parágrafo comum.
        e.all("txbxContent").firstOrNull()?.let { t -> t.elements.filter { it.local == "p" }.forEach { out.append("<br/>").append(runs(it, c, RunStyle())) } }
        return out.toString()
    }

    private fun table(t: Element, c: Ctx): String = buildString {
        append("<table>")
        for (row in t.elements.filter { it.local == "tr" }) {
            append("<tr>")
            for (cell in row.elements.filter { it.local == "tc" }) {
                val pr = cell.child("tcPr")
                val merge = pr?.child("vMerge")
                val span = pr?.child("gridSpan")?.attr("val")?.toIntOrNull()?.takeIf { it > 1 }?.let { " colspan=\"$it\"" }.orEmpty()
                append("<td$span>")
                if (merge == null || merge.attr("val") == "restart") {
                    for (b in cell.elements) when (b.local) {
                        "p" -> append(runs(b, c, chain(b.child("pPr")?.child("pStyle")?.attr("val"), c).asReversed().fold(RunStyle()) { a, s -> merge(a, s.run) })).append("<br/>")
                        "tbl" -> append(table(b, c))
                    }
                    if (endsWith("<br/>")) setLength(length - 5)
                }
                append("</td>")
            }
            append("</tr>")
        }
        append("</table>")
    }
}

internal fun String.unescape() = replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")

// ---------------------------------------------------------------- ODT

internal object Odt {
    private class Style(val run: RunStyle, val align: String?, val parent: String?, val breakBefore: Boolean, val list: String?)

    private class Ctx(val zip: Zip, val book: HtmlBook) {
        val styles = HashMap<String, Style>()
        val ordered = HashSet<String>()
        var base = 12f
        var images = 0
        val notes = ArrayList<String>()
    }

    fun convert(file: File): HtmlBook = Zip(file).use { zip ->
        if (zip.read("META-INF/manifest.xml")?.let { "encryption-data" in String(it) } == true) throw BookException("Este documento ODT está protegido por senha")
        val content = zip.xml("content.xml") ?: throw BookException("Documento ODT corrompido")
        val meta = runCatching { zip.xml("meta.xml") }.getOrNull()
        val book = HtmlBook(
            meta?.all("title")?.firstOrNull()?.textContent?.trim().orEmpty().ifEmpty { file.nameWithoutExtension },
            (meta?.all("initial-creator") ?: emptyList()).firstOrNull()?.textContent?.trim().orEmpty(),
        )
        val c = Ctx(zip, book)
        zip.xml("styles.xml")?.let { styles(it, c) }
        styles(content, c)
        val body = content.child("body")?.child("text") ?: throw BookException("Documento ODT sem texto")
        val out = FlowWriter(book)
        blocks(body, c, out)
        if (c.notes.isNotEmpty()) {
            out.block("<h3>Notas</h3>")
            c.notes.forEachIndexed { i, n -> out.block("<p><b>${i + 1}.</b> $n</p>") }
        }
        out.finish()
        book
    }

    private fun styles(root: Element, c: Ctx) {
        for (group in root.elements.filter { it.local == "styles" || it.local == "automatic-styles" }) {
            for (s in group.elements) {
                if (s.local == "list-style") {
                    if (s.elements.firstOrNull()?.local == "list-level-style-number") c.ordered += s.attr("name").orEmpty()
                    continue
                }
                val text = s.child("text-properties")
                val para = s.child("paragraph-properties")
                if (s.local == "default-style" && s.attr("family") == "paragraph") text?.attr("font-size")?.removeSuffix("pt")?.toFloatOrNull()?.let { c.base = it }
                if (s.local != "style") continue
                val pos = text?.attr("text-position").orEmpty()
                val font = (text?.attr("font-name") ?: text?.attr("font-family")).orEmpty().lowercase()
                c.styles[s.attr("name").orEmpty()] = Style(
                    RunStyle(
                        bold = text?.attr("font-weight") == "bold", italic = text?.attr("font-style") == "italic",
                        underline = text?.attr("text-underline-style").let { it != null && it != "none" },
                        strike = text?.attr("text-line-through-style").let { it != null && it != "none" },
                        sup = pos.startsWith("super"), sub = pos.startsWith("sub"),
                        size = text?.attr("font-size")?.takeIf { it.endsWith("pt") }?.removeSuffix("pt")?.toFloatOrNull() ?: 0f,
                        color = text?.attr("color")?.removePrefix("#")?.takeIf { it.length == 6 }, mono = "courier" in font || "mono" in font,
                    ),
                    para?.attr("text-align"), s.attr("parent-style-name"), para?.attr("break-before") == "page", s.attr("list-style-name")?.ifEmpty { null },
                )
            }
        }
    }

    private fun resolve(name: String?, c: Ctx): Style? {
        var s = c.styles[name] ?: return null
        var run = s.run
        var align = s.align
        val brk = s.breakBefore
        var list = s.list
        var n = 0
        while (s.parent != null && n++ < 10) {
            s = c.styles[s.parent] ?: break
            run = RunStyle(
                run.bold || s.run.bold, run.italic || s.run.italic, run.underline || s.run.underline, run.strike || s.run.strike, run.sup || s.run.sup, run.sub || s.run.sub,
                if (run.size > 0) run.size else s.run.size, run.color ?: s.run.color, run.mono || s.run.mono,
            )
            align = align ?: s.align
            list = list ?: s.list
        }
        return Style(run, align, null, brk, list)
    }

    private fun blocks(parent: Element, c: Ctx, out: FlowWriter) {
        for (e in parent.elements) when (e.local) {
            "h" -> {
                val html = inline(e, c, RunStyle())
                if (html.isNotBlank()) out.heading(e.attr("outline-level")?.toIntOrNull() ?: 1, html, html.replace(Regex("<[^>]*>"), "").unescape())
            }
            "p" -> {
                val s = resolve(e.attr("style-name"), c)
                val html = inline(e, c, s?.run ?: RunStyle())
                val css = buildString {
                    when (s?.align) {
                        "center" -> append("text-align:center;")
                        "end", "right" -> append("text-align:right;")
                        "justify" -> append("text-align:justify;")
                    }
                    if (s?.breakBefore == true) append("page-break-before:always;")
                }
                if (s?.list != null && html.isNotBlank()) out.item(html, s.list in c.ordered, 0)
                else out.block("<p style=\"$css\">${html.ifBlank { "&#160;" }}</p>")
            }
            "list" -> list(e, c, out, e.attr("style-name"), 0)
            "table" -> out.block(table(e, c))
            "section", "index-body", "table-of-content" -> blocks(e, c, out)
            "frame" -> out.block("<p>${frame(e, c)}</p>")
        }
    }

    private fun list(l: Element, c: Ctx, out: FlowWriter, style: String?, level: Int) {
        for (item in l.elements) for (e in item.elements) when (e.local) {
            "p", "h" -> out.item(inline(e, c, resolve(e.attr("style-name"), c)?.run ?: RunStyle()), style in c.ordered, level)
            "list" -> list(e, c, out, e.attr("style-name") ?: style, level + 1)
        }
    }

    private fun table(t: Element, c: Ctx): String = buildString {
        append("<table>")
        fun rows(p: Element) {
            for (r in p.elements) when (r.local) {
                "table-row" -> {
                    append("<tr>")
                    for (cell in r.elements.filter { it.local == "table-cell" }) {
                        val span = cell.attr("number-columns-spanned")?.takeIf { it != "1" }?.let { " colspan=\"$it\"" }.orEmpty()
                        append("<td$span>")
                        append(cell.elements.joinToString("<br/>") { if (it.local == "table") table(it, c) else inline(it, c, resolve(it.attr("style-name"), c)?.run ?: RunStyle()) })
                        append("</td>")
                    }
                    append("</tr>")
                }
                "table-header-rows", "table-rows", "table-row-group" -> rows(r)
            }
        }
        rows(t)
        append("</table>")
    }

    private fun inline(p: Element, c: Ctx, style: RunStyle): String = buildString {
        var n: Node? = p.firstChild
        while (n != null) {
            when (n) {
                is Element -> when (n.local) {
                    "span" -> {
                        val own = resolve(n.attr("style-name"), c)?.run
                        val s = if (own == null) style else RunStyle(
                            style.bold || own.bold, style.italic || own.italic, style.underline || own.underline, style.strike || own.strike, own.sup, own.sub,
                            if (own.size > 0) own.size else style.size, own.color ?: style.color, style.mono || own.mono,
                        )
                        append(inline(n, c, s))
                    }
                    "s" -> append("&#160;".repeat((n.attr("c")?.toIntOrNull() ?: 1).coerceAtMost(200)))
                    "tab" -> append(" ")
                    "line-break" -> append("<br/>")
                    "a" -> append("<a href=\"${Xml.esc(n.attr("href").orEmpty())}\">${inline(n, c, style)}</a>")
                    "frame" -> append(frame(n, c))
                    "note" -> {
                        c.notes += n.child("note-body")?.elements?.joinToString(" ") { inline(it, c, RunStyle()) }.orEmpty()
                        append("<sup>${c.notes.size}</sup>")
                    }
                    "annotation", "tracked-changes" -> Unit
                    else -> append(inline(n, c, style))
                }
                else -> if (n.nodeType == Node.TEXT_NODE) append(style.wrap(Xml.esc(n.nodeValue.replace(Regex("\\s+"), " ")), c.base))
            }
            n = n.nextSibling
        }
    }

    private fun frame(f: Element, c: Ctx): String {
        f.elements.filter { it.local == "image" }.forEach { i ->
            val data = i.attr("href")?.removePrefix("./")?.let { c.zip.read(it) } ?: return@forEach
            c.book.image("o${c.images++}", data)?.let { return "<img src=\"$it\"/>" }
        }
        return f.child("text-box")?.elements?.joinToString("<br/>") { inline(it, c, RunStyle()) }.orEmpty()
    }
}

// ---------------------------------------------------------------- DOC (Word 97-2003)

internal object DocBinary {
    fun convert(file: File): HtmlBook {
        val doc = try {
            file.inputStream().buffered().use { org.apache.poi.hwpf.HWPFDocument(it) }
        } catch (e: org.apache.poi.EncryptedDocumentException) {
            throw BookException("Este documento do Word está protegido por senha", e)
        } catch (e: org.apache.poi.hwpf.OldWordFileFormatException) {
            return old(file)
        }
        doc.use { d ->
            val info = d.summaryInformation
            val book = HtmlBook(info?.title?.trim().orEmpty().ifEmpty { file.nameWithoutExtension }, info?.author?.trim().orEmpty())
            val out = FlowWriter(book)
            val range = d.range
            val pictures = d.picturesTable
            var images = 0
            val sizes = HashMap<Int, Int>()
            for (i in 0 until minOf(range.numParagraphs(), 400)) {
                val p = range.getParagraph(i)
                for (k in 0 until p.numCharacterRuns()) p.getCharacterRun(k).let { sizes.merge(it.fontSize, it.text().length, Int::plus) }
            }
            val base = (sizes.maxByOrNull { it.value }?.key ?: 24) / 2f

            fun inline(p: org.apache.poi.hwpf.usermodel.Paragraph): String = buildString {
                var field = 0
                for (k in 0 until p.numCharacterRuns()) {
                    val r = p.getCharacterRun(k)
                    if (pictures.hasPicture(r)) {
                        val data = runCatching { pictures.extractPicture(r, true)?.content }.getOrNull()
                        data?.let { book.image("w${images++}", it) }?.let { append("<img src=\"$it\"/>") }
                        continue
                    }
                    if (r.isVanished || r.isFldVanished) continue
                    val text = StringBuilder()
                    for (ch in r.text()) when (ch) {
                        '\u0013' -> field++
                        '\u0014', '\u0015' -> if (field > 0) field--
                        '\u000B' -> text.append('\n')
                        '\t' -> text.append(' ')
                        '\u001E' -> text.append('‑')
                        else -> if (field == 0 && ch.code >= 32) text.append(ch)
                    }
                    val s = RunStyle(
                        r.isBold, r.isItalic, r.underlineCode != 0, r.isStrikeThrough, r.subSuperScriptIndex.toInt() == 1, r.subSuperScriptIndex.toInt() == 2, r.fontSize / 2f,
                        r.ico24.takeIf { it > 0 }?.let { "%02X%02X%02X".format(it and 255, it shr 8 and 255, it shr 16 and 255) }, r.fontName.orEmpty().contains("courier", true),
                    )
                    append(s.wrap(Xml.esc(text.toString()).replace("\n", "<br/>"), base))
                }
            }

            var i = 0
            while (i < range.numParagraphs()) {
                val p = range.getParagraph(i)
                if (p.isInTable) {
                    val t = runCatching { range.getTable(p) }.getOrNull()
                    if (t != null && t.numParagraphs() > 0) {
                        out.block(buildString {
                            append("<table>")
                            for (a in 0 until t.numRows()) {
                                append("<tr>")
                                val row = t.getRow(a)
                                for (b in 0 until row.numCells()) {
                                    val cell = row.getCell(b)
                                    append("<td>").append((0 until cell.numParagraphs()).joinToString("<br/>") { inline(cell.getParagraph(it)) }).append("</td>")
                                }
                                append("</tr>")
                            }
                            append("</table>")
                        })
                        i += t.numParagraphs()
                        continue
                    }
                }
                val html = inline(p)
                val level = p.lvl + 1
                when {
                    html.isBlank() -> out.block("<p>&#160;</p>")
                    level in 1..6 -> out.heading(level, html, html.replace(Regex("<[^>]*>"), "").unescape())
                    p.isInList -> out.item(html, false, p.ilvl)
                    else -> {
                        val align = when (p.justification) { 1 -> "center"; 2 -> "right"; 3 -> "justify"; else -> "left" }
                        out.block("<p style=\"text-align:$align\">$html</p>")
                    }
                }
                i++
            }
            out.finish()
            return book
        }
    }

    /** Word 6 e 95: só o texto. */
    private fun old(file: File): HtmlBook {
        val text = file.inputStream().buffered().use { i ->
            org.apache.poi.poifs.filesystem.POIFSFileSystem(i).use { fs -> org.apache.poi.hwpf.extractor.Word6Extractor(fs).use { it.text } }
        }
        val book = HtmlBook(file.nameWithoutExtension)
        val out = FlowWriter(book)
        text.split(Regex("\r\n|\r|\n")).forEach { out.block("<p>${Xml.esc(it).ifBlank { "&#160;" }}</p>") }
        out.finish()
        return book
    }
}

// ---------------------------------------------------------------- RTF

internal class Rtf(private val d: ByteArray, name: String) {
    private val book = HtmlBook(name)
    private val out = FlowWriter(book)

    private data class State(
        val run: RunStyle = RunStyle(),
        val align: String = "",
        val uc: Int = 1,
        val skip: Boolean = false,
        val pict: Boolean = false,
        val charset: java.nio.charset.Charset? = null,
        val table: Boolean = false,
        val fontTable: Boolean = false,
        val colorTable: Boolean = false,
        val outline: Int = 0,
        val hidden: Boolean = false,
        val list: Boolean = false,
        val level: Int = 0,
        val marker: Boolean = false,
    )

    private var s = State()
    private val stack = ArrayList<State>()
    private val plain = StringBuilder()
    private val para = StringBuilder()
    private val bytes = java.io.ByteArrayOutputStream()
    private val cell = StringBuilder()
    private val rowCells = ArrayList<String>()
    private val rows = StringBuilder()
    private var ansi = charset(1252)
    private val fonts = HashMap<Int, java.nio.charset.Charset?>()
    private val monoFonts = HashSet<Int>()
    private val fontName = StringBuilder()
    private val marker = StringBuilder()
    private var font = 0
    private val colors = ArrayList<String?>()
    private var r = 0
    private var g = 0
    private var b = 0
    private var colorSet = false
    private val hex = StringBuilder()
    private var binary: ByteArray? = null
    private var images = 0

    private fun charset(cp: Int) = runCatching { java.nio.charset.Charset.forName(if (cp == 10000) "x-MacRoman" else if (cp == 65001) "UTF-8" else "windows-$cp") }
        .recoverCatching { java.nio.charset.Charset.forName("Cp$cp") }.getOrDefault(Charsets.ISO_8859_1)

    private fun decode() {
        if (bytes.size() == 0) return
        plain.append(String(bytes.toByteArray(), s.charset ?: ansi))
        bytes.reset()
    }

    private fun flushRun() {
        decode()
        if (plain.isNotEmpty()) para.append(s.run.wrap(Xml.esc(plain.toString()), 12f))
        plain.clear()
    }

    private fun style(next: State) {
        if (next.run != s.run || next.charset != s.charset) flushRun()
        s = next
    }

    private fun endParagraph() {
        flushRun()
        val html = para.toString()
        para.clear()
        if (s.table) {
            cell.append(html).append("<br/>")
            return
        }
        endTable()
        if (s.outline in 1..6 && html.isNotBlank()) out.heading(s.outline, html, html.replace(Regex("<[^>]*>"), "").unescape())
        else if (s.list && html.isNotBlank()) out.item(html, marker.any { it.isDigit() }, s.level)
        else out.block("<p style=\"${s.align}\">${html.ifBlank { "&#160;" }}</p>")
        marker.clear()
    }

    private fun endTable() {
        if (rows.isNotEmpty()) out.block("<table>$rows</table>")
        rows.clear()
    }

    fun convert(): HtmlBook {
        var i = 0
        var skipChars = 0
        fun text(c: Int) {
            if (s.fontTable) { fontName.append(c.toChar()); return }
            if (s.colorTable) {
                if (c == ';'.code) {
                    colors += if (colorSet) "%02X%02X%02X".format(r, g, b) else null
                    r = 0; g = 0; b = 0; colorSet = false
                }
                return
            }
            if (s.pict) { hex.append(c.toChar()); return }
            if (s.marker) { marker.append(c.toChar()); return }
            if (s.skip || s.hidden) return
            if (skipChars > 0) { skipChars--; return }
            bytes.write(c)
        }
        while (i < d.size) {
            val c = d[i].toInt() and 255
            when (c.toChar()) {
                '{' -> { decode(); stack += s; i++ }
                '}' -> {
                    if (s.fontTable) endFont()
                    if (s.pict && stack.lastOrNull()?.pict != true) picture()
                    val prev = if (stack.isEmpty()) State() else stack.removeAt(stack.size - 1)
                    style(prev)
                    skipChars = 0
                    i++
                }
                '\r', '\n' -> i++
                '\\' -> {
                    i++
                    if (i >= d.size) break
                    val k = d[i].toInt().toChar()
                    if (k.isLetter() && k.code < 128) {
                        val a = i
                        while (i < d.size && d[i].toInt().toChar().let { it in 'a'..'z' || it in 'A'..'Z' }) i++
                        val word = String(d, a, i - a, Charsets.ISO_8859_1)
                        val n0 = i
                        if (i < d.size && d[i] == '-'.code.toByte()) i++
                        while (i < d.size && d[i] in 48..57) i++
                        val n = if (i > n0) String(d, n0, i - n0, Charsets.ISO_8859_1).toIntOrNull() else null
                        if (i < d.size && d[i] == 32.toByte()) i++
                        when (word) {
                            "u" -> if (n != null && !s.skip && !s.pict && !s.fontTable && !s.hidden && !s.marker) {
                                decode()
                                plain.append((if (n < 0) n + 65536 else n).toChar())
                                skipChars = s.uc
                            }
                            "bin" -> {
                                val len = (n ?: 0).coerceIn(0, d.size - i)
                                if (s.pict) binary = d.copyOfRange(i, i + len)
                                i += len
                            }
                            else -> word(word, n)
                        }
                    } else {
                        i++
                        when (k) {
                            '\'' -> {
                                val v = if (i + 2 <= d.size) String(d, i, 2, Charsets.ISO_8859_1).toIntOrNull(16) else null
                                i += 2
                                if (v != null) text(v)
                            }
                            '*' -> s = s.copy(skip = true)
                            '~' -> { decode(); plain.append(' ') }
                            '_' -> { decode(); plain.append('‑') }
                            '\\', '{', '}' -> text(k.code)
                            '\r', '\n' -> if (!s.skip) endParagraph()
                        }
                    }
                }
                else -> { text(c); i++ }
            }
        }
        flushRun()
        if (para.isNotEmpty()) { s = s.copy(table = false); endParagraph() }
        endTable()
        out.finish()
        return book
    }

    private fun endFont() {
        val n = fontName.toString().lowercase()
        if ("courier" in n || "mono" in n || "consol" in n) monoFonts += font
        fontName.clear()
    }

    private fun picture() {
        val data = binary ?: run {
            val h = hex.filter { it.isLetterOrDigit() }
            ByteArray(h.length / 2) { i -> ((Character.digit(h[i * 2], 16) shl 4) or Character.digit(h[i * 2 + 1], 16)).toByte() }
        }
        hex.clear()
        binary = null
        flushRun()
        book.image("t${images++}", data)?.let { para.append("<img src=\"$it\"/>") }
    }

    private fun word(w: String, n: Int?) {
        val on = n != 0
        when (w) {
            "fonttbl" -> s = s.copy(fontTable = true, skip = false)
            "colortbl" -> s = s.copy(colorTable = true)
            "stylesheet", "info", "header", "footer", "headerl", "headerr", "headerf", "footerl", "footerr", "footerf", "fldinst", "listtable", "listoverridetable", "rsidtbl",
            "generator", "themedata", "colorschememapping", "latentstyles", "datastore", "xmlnstbl", "nonshppict", "objdata", "bkmkstart", "bkmkend", "pntext", "filetbl", "revtbl",
            -> s = s.copy(skip = true)
            // Estes vêm depois de \* mas trazem conteúdo visível.
            "listtext" -> { marker.clear(); s = s.copy(marker = true) }
            "shppict", "shptxt" -> s = s.copy(skip = stack.lastOrNull()?.skip == true)
            "pict" -> if (!s.skip) { flushRun(); s = s.copy(pict = true) }
            "red" -> { r = n ?: 0; colorSet = true }
            "green" -> { g = n ?: 0; colorSet = true }
            "blue" -> { b = n ?: 0; colorSet = true }
            "fcharset" -> if (s.fontTable) fonts[font] = when (n) {
                0, 1 -> null
                77 -> charset(10000); 128 -> charset(932); 129 -> charset(949); 134 -> charset(936); 136 -> charset(950); 161 -> charset(1253); 162 -> charset(1254)
                163 -> charset(1258); 177 -> charset(1255); 178 -> charset(1256); 186 -> charset(1257); 204 -> charset(1251); 222 -> charset(874); 238 -> charset(1250)
                else -> null
            }
            "f" -> if (s.fontTable) { if (fontName.isNotEmpty()) endFont(); font = n ?: 0 } else style(s.copy(charset = fonts[n], run = s.run.copy(mono = n in monoFonts)))
            "ansicpg" -> ansi = charset(n ?: 1252)
            "mac" -> ansi = charset(10000)
            "uc" -> s = s.copy(uc = n ?: 1)
        }
        if (s.skip || s.fontTable || s.colorTable || s.pict || s.marker) return
        when (w) {
            "par", "sect" -> endParagraph()
            "page" -> { endParagraph(); out.block("<div style=\"page-break-before:always\"></div>") }
            "line" -> { flushRun(); para.append("<br/>") }
            "tab" -> { decode(); plain.append(' ') }
            "emdash" -> { decode(); plain.append('—') }
            "endash" -> { decode(); plain.append('–') }
            "bullet" -> { decode(); plain.append('•') }
            "lquote" -> { decode(); plain.append('‘') }
            "rquote" -> { decode(); plain.append('’') }
            "ldblquote" -> { decode(); plain.append('“') }
            "rdblquote" -> { decode(); plain.append('”') }
            "emspace" -> { decode(); plain.append(' ') }
            "enspace" -> { decode(); plain.append(' ') }
            "cell" -> {
                flushRun()
                rowCells += cell.toString() + para
                cell.clear()
                para.clear()
            }
            "row" -> {
                rows.append("<tr>").append(rowCells.joinToString("") { "<td>$it</td>" }).append("</tr>")
                rowCells.clear()
            }
            "b" -> style(s.copy(run = s.run.copy(bold = on)))
            "i" -> style(s.copy(run = s.run.copy(italic = on)))
            "ul" -> style(s.copy(run = s.run.copy(underline = on)))
            "ulnone" -> style(s.copy(run = s.run.copy(underline = false)))
            "strike" -> style(s.copy(run = s.run.copy(strike = on)))
            "super" -> style(s.copy(run = s.run.copy(sup = on, sub = false)))
            "sub" -> style(s.copy(run = s.run.copy(sub = on, sup = false)))
            "nosupersub" -> style(s.copy(run = s.run.copy(sub = false, sup = false)))
            "fs" -> style(s.copy(run = s.run.copy(size = (n ?: 24) / 2f)))
            "cf" -> style(s.copy(run = s.run.copy(color = colors.getOrNull(n ?: 0))))
            "v" -> s = s.copy(hidden = on)
            "plain" -> style(s.copy(run = RunStyle(), hidden = false))
            "pard" -> s = s.copy(align = "", table = false, outline = 0, list = false, level = 0)
            "ls" -> s = s.copy(list = true)
            "ilvl" -> s = s.copy(level = n ?: 0)
            "intbl" -> s = s.copy(table = true)
            "outlinelevel" -> s = s.copy(outline = (n ?: 8) + 1)
            "qc" -> s = s.copy(align = "text-align:center")
            "qr" -> s = s.copy(align = "text-align:right")
            "qj" -> s = s.copy(align = "text-align:justify")
            "ql" -> s = s.copy(align = "text-align:left")
        }
    }
}
