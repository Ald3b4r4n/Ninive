package app.ninive.core

import java.io.Closeable

/** Página já desenhada, em ARGB de 32 bits (alfa pré-multiplicado). */
class PagePixels(val width: Int, val height: Int, val argb: IntArray)

data class PageSize(val width: Float, val height: Float) {
    val ratio get() = if (height > 0) width / height else 0.7f
}

/** Retângulo em unidades da página (origem no canto superior esquerdo). */
data class Box(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
    val width get() = x1 - x0
    val height get() = y1 - y0
    fun contains(x: Float, y: Float) = x in x0..x1 && y in y0..y1
    fun union(o: Box) = Box(minOf(x0, o.x0), minOf(y0, o.y0), maxOf(x1, o.x1), maxOf(y1, o.y1))
    fun moved(dx: Float, dy: Float) = Box(x0 + dx, y0 + dy, x1 + dx, y1 + dy)

    companion object {
        fun of(ax: Float, ay: Float, bx: Float, by: Float) = Box(minOf(ax, bx), minOf(ay, by), maxOf(ax, bx), maxOf(ay, by))
    }
}

data class TocItem(val title: String, val page: Int, val depth: Int)
data class PageLink(val box: Box, val page: Int?, val uri: String?)
data class TextSelection(val text: String, val boxes: List<Box>)

/** Ajustes de leitura dos formatos de texto dinâmico. */
data class TextLayout(
    val width: Float = 420f,
    val height: Float = 620f,
    val fontSize: Float = 12f,
    val margin: Float = 1f,
    val lineHeight: Float = 1.35f,
    val font: TextFont = TextFont.BOOK,
    val justify: Boolean = true,
    /** Cor do texto em RRGGBB, ou null para preto. */
    val ink: String? = null,
    val publisherStyles: Boolean = true,
)

enum class TextFont(val label: String, val css: String?) {
    BOOK("Do livro", null),
    SERIF("Com serifa", "Charis SIL, serif"),
    SANS("Sem serifa", "sans-serif"),
    MONO("Monoespaçada", "monospace"),
}

enum class PageTint { NONE, SEPIA, DARK }

/**
 * Documento aberto. Não é seguro para uso por várias threads ao mesmo tempo:
 * quem usa deve chamar sempre a partir do mesmo despachante.
 */
interface BookDoc : Closeable {
    val pageCount: Int
    fun pageSize(page: Int): PageSize

    /** Desenha a página inteira em [width] x [height]. */
    fun render(page: Int, width: Int, height: Int, tint: PageTint = PageTint.NONE): PagePixels
    fun toc(): List<TocItem> = emptyList()
    fun links(page: Int): List<PageLink> = emptyList()
    fun text(page: Int): String = ""
    fun search(page: Int, query: String): List<Box> = emptyList()
    fun select(page: Int, ax: Float, ay: Float, bx: Float, by: Float): TextSelection = TextSelection("", emptyList())

    /** Texto dinâmico: aceita [relayout]. */
    val isReflowable: Boolean get() = false

    /** Refaz as páginas com novos ajustes e devolve a página em que o ponto [page] foi parar. */
    fun relayout(layout: TextLayout, page: Int): Int = page

    val title: String? get() = null
    val author: String? get() = null
}

/** Decodifica imagens com os recursos de cada sistema (JPEG, PNG, WebP, GIF, BMP, AVIF...). */
interface ImageCodec {
    /** Largura e altura sem decodificar tudo, ou null se não reconhecer. */
    fun size(data: ByteArray): PageSize?
    fun decode(data: ByteArray, width: Int, height: Int): PagePixels?
    /** Decodifica apenas um recorte em alta resolução, evitando carregar a página inteira em RAM. */
    fun decodeRegion(data: ByteArray, x: Int, y: Int, width: Int, height: Int, maxDim: Int = 1800): PagePixels? = null
    fun jpeg(pixels: PagePixels, quality: Int): ByteArray
}
