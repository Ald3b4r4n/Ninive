package app.ninive.core.docs

import app.ninive.core.BookDoc
import app.ninive.core.Box
import app.ninive.core.PageLink
import app.ninive.core.PagePixels
import app.ninive.core.PageSize
import app.ninive.core.PageTint
import app.ninive.core.PasswordNeeded
import app.ninive.core.TextLayout
import app.ninive.core.TextSelection
import app.ninive.core.TocItem
import com.artifex.mupdf.fitz.ColorSpace
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.DrawDevice
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.Outline
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.Page
import com.artifex.mupdf.fitz.Pixmap
import com.artifex.mupdf.fitz.Point
import com.artifex.mupdf.fitz.Quad
import com.artifex.mupdf.fitz.StructuredText
import java.io.Closeable

/** Tudo o que o MuPDF abre: PDF, XPS, EPUB e os formatos convertidos para EPUB. */
open class FitzDoc(private var doc: Document, private val password: String? = null, private val reopen: (() -> Document)? = null, private val onClose: Closeable? = null) : BookDoc {
    private val pages = object : LinkedHashMap<Int, Page>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Int, Page>): Boolean {
            // Sem destroy(): o coletor de lixo libera quando ninguém mais usa a página.
            return size > 6
        }
    }
    private val sizes = HashMap<Int, PageSize>()
    private var count = -1
    private var applied: String? = null

    init {
        if (doc.needsPassword() && (password == null || !doc.authenticatePassword(password))) {
            runCatching { close() }
            throw PasswordNeeded(wrong = password != null)
        }
    }

    final override val isReflowable = runCatching { doc.isReflowable }.getOrDefault(false)
    val isPdf get() = doc is PDFDocument

    override val pageCount: Int
        get() {
            if (count < 0) count = doc.countPages()
            return count
        }

    protected fun page(i: Int): Page = pages.getOrPut(i) { doc.loadPage(i) }

    protected fun invalidate() {
        pages.clear()
        sizes.clear()
        count = -1
    }

    override fun pageSize(page: Int): PageSize = sizes.getOrPut(page) {
        val b = page(page).bounds
        PageSize(maxOf(1f, b.x1 - b.x0), maxOf(1f, b.y1 - b.y0))
    }

    override fun render(page: Int, width: Int, height: Int, tint: PageTint): PagePixels {
        val p = page(page)
        val b = p.bounds
        val ctm = Matrix(1f, 0f, 0f, 1f, -b.x0, -b.y0).concat(Matrix(width / (b.x1 - b.x0), height / (b.y1 - b.y0)))
        val pix = Pixmap(ColorSpace.DeviceBGR, 0, 0, width, height, true)
        try {
            if (isReflowable) pix.clear() else pix.clear(255)
            val dev = DrawDevice(pix)
            try {
                p.run(dev, ctm)
                dev.close()
            } finally {
                dev.destroy()
            }
            val px = pix.pixels
            if (isReflowable) over(px, Tints.paper(tint)) else Tints.apply(px, tint)
            return PagePixels(width, height, px)
        } finally {
            pix.destroy()
        }
    }

    /** Compõe o texto (alfa pré-multiplicado) sobre o papel do tema. */
    private fun over(px: IntArray, paper: Int) {
        val pr = paper shr 16 and 255
        val pg = paper shr 8 and 255
        val pb = paper and 255
        val opaque = paper or -0x1000000
        for (i in px.indices) {
            val c = px[i]
            val a = c ushr 24
            if (a == 0) {
                px[i] = opaque
            } else if (a < 255) {
                val k = 255 - a
                val r = minOf(255, (c shr 16 and 255) + pr * k / 255)
                val g = minOf(255, (c shr 8 and 255) + pg * k / 255)
                val b = minOf(255, (c and 255) + pb * k / 255)
                px[i] = -0x1000000 or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private inline fun <T> structured(page: Int, block: (StructuredText, Float, Float) -> T): T {
        val p = page(page)
        val b = p.bounds
        val t = p.toStructuredText("preserve-whitespace")
        try {
            return block(t, b.x0, b.y0)
        } finally {
            t.destroy()
        }
    }

    override fun text(page: Int): String = structured(page) { t, _, _ -> t.asText() }

    override fun search(page: Int, query: String): List<Box> {
        if (query.isBlank()) return emptyList()
        // StructuredText.search() do MuPDF 1.28.5 derruba a JVM (toArray sem argumento); Page.search() não tem o defeito.
        val p = page(page)
        val b = p.bounds
        return p.search(query.trim(), StructuredText.SEARCH_IGNORE_CASE or StructuredText.SEARCH_IGNORE_DIACRITICS)
            .orEmpty().flatMap { hit ->
                // Um trecho que quebra de linha vira uma caixa por linha (marcar texto não cobre o parágrafo inteiro).
                val lines = mutableListOf<Box>()
                for (q in hit.map { it.box(b.x0, b.y0) }) {
                    val i = lines.indexOfLast { minOf(it.y1, q.y1) - maxOf(it.y0, q.y0) > 0.5f * minOf(it.y1 - it.y0, q.y1 - q.y0) }
                    if (i >= 0) lines[i] = lines[i].union(q) else lines += q
                }
                lines
            }
    }

    override fun select(page: Int, ax: Float, ay: Float, bx: Float, by: Float): TextSelection = structured(page) { t, x, y ->
        val a = Point(ax + x, ay + y)
        val b = Point(bx + x, by + y)
        t.snapSelection(a, b, StructuredText.SELECT_WORDS)
        val quads = t.highlight(a, b).orEmpty()
        if (quads.isEmpty()) TextSelection("", emptyList()) else TextSelection(t.copy(a, b).orEmpty(), quads.map { it.box(x, y) })
    }

    override fun links(page: Int): List<PageLink> {
        val p = page(page)
        val b = p.bounds
        return p.links.orEmpty().mapNotNull { l ->
            val r = l.bounds
            val box = Box(r.x0 - b.x0, r.y0 - b.y0, r.x1 - b.x0, r.y1 - b.y0)
            if (l.isExternal) return@mapNotNull PageLink(box, null, l.uri)
            val target = runCatching { doc.pageNumberFromLocation(doc.resolveLink(l)) }.getOrDefault(-1)
            if (target >= 0) PageLink(box, target, null) else null
        }
    }

    override fun toc(): List<TocItem> {
        val out = ArrayList<TocItem>()
        fun walk(items: Array<Outline>?, depth: Int) {
            for (o in items.orEmpty()) {
                if (out.size >= 5000) return
                val page = runCatching { doc.pageNumberFromLocation(doc.resolveLink(o)) }.getOrDefault(-1)
                val t = o.title?.trim().orEmpty()
                if (t.isNotEmpty() && page >= 0) out += TocItem(t, page, depth)
                walk(o.down, depth + 1)
            }
        }
        runCatching { walk(doc.loadOutline(), 0) }
        return out
    }

    override fun relayout(layout: TextLayout, page: Int): Int {
        if (!isReflowable) return page
        // Os marcadores do MuPDF não sobrevivem à troca de estilo: guarda o capítulo, a fração e o começo do texto da página.
        val spot = if (count > 0) runCatching { spot(page) }.getOrNull() else null
        val css = css(layout)
        if (reopen != null && applied != null && applied != css) {
            // O MuPDF guarda os capítulos já montados e ignora o CSS novo: só reabrindo ele vale.
            val fresh = reopen.invoke()
            password?.let { if (fresh.needsPassword()) fresh.authenticatePassword(it) }
            invalidate()
            doc.destroy()
            doc = fresh
        }
        applied = css
        doc.style(layout.publisherStyles, css)
        doc.layout(layout.width, layout.height, layout.fontSize)
        invalidate()
        val total = pageCount
        val at = spot?.let { runCatching { find(it) }.getOrNull() } ?: page
        return at.coerceIn(0, maxOf(0, total - 1))
    }

    private class Spot(val chapter: Int, val fraction: Float, val words: String)

    private fun letters(page: Int) = text(page).filter { it.isLetterOrDigit() }

    private fun spot(page: Int): Spot {
        val loc = doc.locationFromPageNumber(page)
        return Spot(loc.chapter, loc.page.toFloat() / maxOf(1, doc.countPages(loc.chapter)), letters(page).take(36))
    }

    private fun find(s: Spot): Int {
        val pages = maxOf(1, doc.countPages(s.chapter))
        val first = (0 until s.chapter).sumOf { doc.countPages(it) }
        val guess = (s.fraction * pages).toInt().coerceIn(0, pages - 1)
        if (s.words.length < 8) return first + guess
        // Procura o trecho da estimativa para fora; ele pode começar em uma página e terminar na seguinte.
        for (d in 0..minOf(pages, 40)) for (p in if (d == 0) listOf(guess) else listOf(guess - d, guess + d)) {
            if (p !in 0 until pages) continue
            val here = letters(first + p)
            val i = (here + if (p + 1 < pages) letters(first + p + 1).take(s.words.length) else "").indexOf(s.words)
            if (i in here.indices) return first + p
        }
        return first + guess
    }

    private fun css(l: TextLayout) = buildString {
        append("@page{margin:${2.4f * l.margin}em ${2.2f * l.margin}em}\n")
        append("body{margin:0}\n")
        append("p,li,div,blockquote,dd,dt,td{line-height:${l.lineHeight}}\n")
        if (l.justify) append("p{text-align:justify}\n") else append("p,div,li{text-align:left !important}\n")
        l.font.css?.let { append("body,p,div,span,li,td,a,blockquote,h1,h2,h3,h4{font-family:$it !important}\n") }
        l.ink?.let {
            append("*{color:#$it !important;background-color:transparent !important}\n")
            append("a{color:#$it !important}\n")
        }
    }

    internal fun writeTo(out: com.artifex.mupdf.fitz.DocumentWriter, progress: (Int, Int) -> Unit, cancelled: () -> Boolean) {
        try {
            val total = pageCount
            for (i in 0 until total) {
                if (cancelled()) break
                val p = page(i)
                val dev = out.beginPage(p.bounds)
                p.run(dev, Matrix(1f, 0f, 0f, 1f, 0f, 0f))
                out.endPage()
                progress(i + 1, total)
            }
            out.close()
        } finally {
            out.destroy()
        }
    }

    override val title get() = meta(Document.META_INFO_TITLE)
    override val author get() = meta(Document.META_INFO_AUTHOR)
    private fun meta(key: String) = runCatching { doc.getMetaData(key) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    override fun close() {
        pages.clear()
        runCatching { doc.destroy() }
        onClose?.close()
    }

    companion object {
        internal fun Quad.box(x: Float, y: Float) = Box(
            minOf(ul_x, ll_x) - x, minOf(ul_y, ur_y) - y, maxOf(ur_x, lr_x) - x, maxOf(ll_y, lr_y) - y,
        )
    }
}
