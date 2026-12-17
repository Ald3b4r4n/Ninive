package app.ninive.core.docs

import app.ninive.core.BookDoc
import app.ninive.core.Box
import app.ninive.core.PagePixels
import app.ninive.core.PageSize
import app.ninive.core.PageTint
import app.ninive.core.TextSelection
import app.ninive.core.TocItem
import app.ninive.core.djvu.DjvuNative
import java.io.File

class DjvuDoc(file: File) : BookDoc {
    private val handle = DjvuNative.open(file.absolutePath.toByteArray(Charsets.UTF_8))
    private val infos = HashMap<Int, IntArray>()
    private val texts = HashMap<Int, List<Word>>()

    private class Word(val text: String, val box: Box, val line: Int)

    override val pageCount = DjvuNative.pageCount(handle)

    private fun info(page: Int) = infos.getOrPut(page) { DjvuNative.pageInfo(handle, page) }

    override fun pageSize(page: Int): PageSize {
        val (w, h, dpi) = info(page)
        return PageSize(w * 72f / dpi, h * 72f / dpi)
    }

    override fun render(page: Int, width: Int, height: Int, tint: PageTint): PagePixels {
        val out = IntArray(width * height)
        DjvuNative.render(handle, page, width, height, 0, 0, width, height, out)
        Tints.apply(out, tint)
        return PagePixels(width, height, out)
    }

    private fun words(page: Int): List<Word> = texts.getOrPut(page) {
        val (_, h, dpi) = info(page)
        val k = 72f / dpi
        var line = 0
        String(DjvuNative.text(handle, page), Charsets.UTF_8).lineSequence().mapNotNull { l ->
            if (l.isBlank()) {
                line++
                return@mapNotNull null
            }
            val p = l.split(' ', limit = 5)
            if (p.size < 5) return@mapNotNull null
            val (x0, y0, x1, y1) = p.take(4).map { it.toFloat() }
            Word(p[4], Box(x0 * k, (h - y1) * k, x1 * k, (h - y0) * k), line)
        }.toList()
    }

    override fun text(page: Int): String =
        words(page).groupBy { it.line }.values.joinToString("\n") { l -> l.joinToString(" ") { it.text } }

    override fun search(page: Int, query: String): List<Box> {
        val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return emptyList()
        val ws = words(page)
        return ws.indices.filter { i ->
            i + terms.size <= ws.size && terms.indices.all { ws[i + it].text.contains(terms[it], ignoreCase = true) }
        }.map { i -> (1 until terms.size).fold(ws[i].box) { b, k -> b.union(ws[i + k].box) } }
    }

    override fun select(page: Int, ax: Float, ay: Float, bx: Float, by: Float): TextSelection {
        val ws = words(page)
        if (ws.isEmpty()) return TextSelection("", emptyList())
        fun nearest(x: Float, y: Float) = ws.indices.minBy { i ->
            val b = ws[i].box
            val dx = maxOf(b.x0 - x, 0f, x - b.x1)
            val dy = maxOf(b.y0 - y, 0f, y - b.y1)
            dx * dx + dy * dy * 4
        }
        val a = nearest(ax, ay)
        val b = nearest(bx, by)
        val part = ws.subList(minOf(a, b), maxOf(a, b) + 1).groupBy { it.line }.values
        return TextSelection(
            part.joinToString("\n") { l -> l.joinToString(" ") { it.text } },
            part.map { l -> l.map { it.box }.reduce(Box::union) },
        )
    }

    override fun toc(): List<TocItem> =
        String(DjvuNative.outline(handle), Charsets.UTF_8).lineSequence().mapNotNull { l ->
            val p = l.split('\t', limit = 3)
            if (p.size < 3) return@mapNotNull null
            val page = DjvuNative.resolve(handle, p[1].toByteArray(Charsets.UTF_8))
            if (page < 0) null else TocItem(p[2].trim(), page, p[0].toInt())
        }.toList()

    override fun close() = DjvuNative.close(handle)
}

object Tints {
    /** Fundo e tinta de cada tema de leitura. */
    fun paper(t: PageTint) = when (t) { PageTint.NONE -> 0xFFFFFF; PageTint.SEPIA -> 0xF6ECD9; PageTint.DARK -> 0x14181F }
    fun ink(t: PageTint) = when (t) { PageTint.NONE -> 0x000000; PageTint.SEPIA -> 0x3B2A1A; PageTint.DARK -> 0xD9DDE3 }

    /** Multiplica pelo papel (sépia) ou inverte a luminosidade mantendo as cores (escuro). */
    fun apply(px: IntArray, tint: PageTint) {
        if (tint == PageTint.NONE) return
        if (tint == PageTint.SEPIA) {
            val p = paper(tint)
            val pr = p shr 16 and 255
            val pg = p shr 8 and 255
            val pb = p and 255
            for (i in px.indices) {
                val c = px[i]
                px[i] = -0x1000000 or ((c shr 16 and 255) * pr / 255 shl 16) or ((c shr 8 and 255) * pg / 255 shl 8) or ((c and 255) * pb / 255)
            }
            return
        }
        for (i in px.indices) {
            val c = px[i]
            val r = c shr 16 and 255
            val g = c shr 8 and 255
            val b = c and 255
            // Inverte só a luminosidade: vermelho continua vermelho.
            val s = 255 - maxOf(r, g, b) - minOf(r, g, b)
            val k = { v: Int -> 20 + ((v + s).coerceIn(0, 255) * 200 / 255) }
            px[i] = -0x1000000 or (k(r) shl 16) or (k(g) shl 8) or k(b)
        }
    }
}
