package app.ninive.core.docs

import app.ninive.core.BookException
import app.ninive.core.Box
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Font
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.PDFAnnotation
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.PDFPage
import com.artifex.mupdf.fitz.PDFWidget
import com.artifex.mupdf.fitz.Point
import com.artifex.mupdf.fitz.Quad
import com.artifex.mupdf.fitz.Rect
import com.artifex.mupdf.fitz.StructuredTextWalker
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class Vec(val x: Float, val y: Float)

enum class MarkKind { HIGHLIGHT, UNDERLINE, STRIKE }
enum class ShapeKind { RECT, ELLIPSE, LINE, ARROW }

/** Anotação existente. [index] vale até a próxima alteração da página. */
data class Note(val index: Int, val kind: Kind, val box: Box, val contents: String, val fontSize: Float, val movable: Boolean) {
    enum class Kind { TEXT, FREE_TEXT, MARKUP, INK, SHAPE, STAMP, OTHER }
}

data class FormField(val index: Int, val box: Box, val kind: Kind, val value: String, val options: List<String>, val label: String, val multiline: Boolean) {
    enum class Kind { TEXT, CHECK, RADIO, CHOICE }
}

/** Linha de texto impressa no PDF, para edição. */
data class TextLine(val text: String, val box: Box, val size: Float, val rgb: Int, val serif: Boolean, val mono: Boolean, val bold: Boolean, val baseline: Float)

/**
 * PDF aberto para leitura e edição. Trabalha sobre uma cópia, então o original só muda ao salvar
 * e o Windows não prende o arquivo.
 */
class PdfEditor(private val pdf: PDFDocument, private val password: String?, private val copy: File) : FitzDoc(pdf, password) {
    private var dirty = false

    init {
        // Sem histórico ainda dá para ler e editar: só não há desfazer.
        runCatching { pdf.enableJournal() }
    }

    val modified get() = dirty
    val canUndo get() = pdf.canUndo()
    val canRedo get() = pdf.canRedo()
    val isEncrypted get() = password != null

    private fun p(i: Int) = page(i) as PDFPage

    private inline fun <T> edit(name: String, structure: Boolean = false, block: () -> T): T {
        pdf.beginOperation(name)
        val r = try {
            block()
        } catch (e: Throwable) {
            runCatching { pdf.abandonOperation() }
            invalidate()
            throw e
        }
        pdf.endOperation()
        dirty = true
        if (structure) invalidate()
        return r
    }

    fun undo() {
        if (pdf.canUndo()) { pdf.undo(); dirty = true; invalidate() }
    }

    fun redo() {
        if (pdf.canRedo()) { pdf.redo(); dirty = true; invalidate() }
    }

    private fun origin(page: Int) = p(page).bounds.let { Vec(it.x0, it.y0) }
    private fun Box.rect(o: Vec) = Rect(x0 + o.x, y0 + o.y, x1 + o.x, y1 + o.y)
    private fun Vec.point(o: Vec) = Point(x + o.x, y + o.y)

    private fun annotate(page: Int, name: String, type: Int, block: PDFAnnotation.(Vec) -> Unit) = edit(name) {
        val pg = p(page)
        val a = pg.createAnnotation(type)
        a.block(origin(page))
        a.update()
        pg.update()
    }

    fun mark(page: Int, kind: MarkKind, boxes: List<Box>, rgb: Int) {
        if (boxes.isEmpty()) return
        val type = when (kind) {
            MarkKind.HIGHLIGHT -> PDFAnnotation.TYPE_HIGHLIGHT
            MarkKind.UNDERLINE -> PDFAnnotation.TYPE_UNDERLINE
            MarkKind.STRIKE -> PDFAnnotation.TYPE_STRIKE_OUT
        }
        annotate(page, "Marcar texto", type) { o ->
            color = rgb.floats()
            quadPoints = boxes.map { Quad(it.rect(o)) }.toTypedArray()
        }
    }

    fun ink(page: Int, strokes: List<List<Vec>>, rgb: Int, width: Float, opacity: Float = 1f) {
        val ok = strokes.filter { it.isNotEmpty() }.map { if (it.size == 1) it + Vec(it[0].x + 0.1f, it[0].y) else it }
        if (ok.isEmpty()) return
        annotate(page, "Desenhar", PDFAnnotation.TYPE_INK) { o ->
            color = rgb.floats()
            borderWidth = width
            setInkList(ok.map { s -> s.map { it.point(o) }.toTypedArray() }.toTypedArray())
            if (opacity < 1f) this.opacity = opacity
        }
    }

    fun shape(page: Int, kind: ShapeKind, a: Vec, b: Vec, rgb: Int, width: Float, fill: Boolean) {
        val type = when (kind) {
            ShapeKind.RECT -> PDFAnnotation.TYPE_SQUARE
            ShapeKind.ELLIPSE -> PDFAnnotation.TYPE_CIRCLE
            else -> PDFAnnotation.TYPE_LINE
        }
        annotate(page, "Desenhar forma", type) { o ->
            color = rgb.floats()
            borderWidth = width
            if (type == PDFAnnotation.TYPE_LINE) {
                setLine(a.point(o), b.point(o))
                if (kind == ShapeKind.ARROW) setLineEndingStyles(PDFAnnotation.LINE_ENDING_NONE, PDFAnnotation.LINE_ENDING_CLOSED_ARROW)
            } else {
                rect = Box.of(a.x, a.y, b.x, b.y).rect(o)
                if (fill) setInteriorColor(rgb.floats())
            }
        }
    }

    fun note(page: Int, at: Vec, text: String) = annotate(page, "Nota", PDFAnnotation.TYPE_TEXT) { o ->
        rect = Rect(at.x + o.x, at.y + o.y, at.x + o.x + 20, at.y + o.y + 20)
        color = floatArrayOf(1f, 0.8f, 0.25f)
        contents = text
    }

    fun freeText(page: Int, box: Box, text: String, size: Float, rgb: Int, font: String = "Helv") =
        annotate(page, "Escrever", PDFAnnotation.TYPE_FREE_TEXT) { o -> writeText(box.rect(o), text, size, rgb, font) }

    private fun PDFAnnotation.writeText(r: Rect, text: String, size: Float, rgb: Int, font: String) {
        rect = r
        setDefaultAppearance(font, size, rgb.floats())
        borderWidth = 0f
        contents = text
    }

    fun image(page: Int, box: Box, data: ByteArray) {
        val img = runCatching { Image(data) }.getOrElse { throw BookException("Imagem não reconhecida", it) }
        annotate(page, "Inserir imagem", PDFAnnotation.TYPE_STAMP) { o ->
            rect = box.rect(o)
            setStampImage(img)
            rect = box.rect(o)
        }
    }

    fun notes(page: Int): List<Note> {
        val o = origin(page)
        return p(page).annotations.orEmpty().mapIndexedNotNull { i, a ->
            val kind = when (a.type) {
                PDFAnnotation.TYPE_TEXT -> Note.Kind.TEXT
                PDFAnnotation.TYPE_FREE_TEXT -> Note.Kind.FREE_TEXT
                PDFAnnotation.TYPE_HIGHLIGHT, PDFAnnotation.TYPE_UNDERLINE, PDFAnnotation.TYPE_STRIKE_OUT, PDFAnnotation.TYPE_SQUIGGLY -> Note.Kind.MARKUP
                PDFAnnotation.TYPE_INK -> Note.Kind.INK
                PDFAnnotation.TYPE_SQUARE, PDFAnnotation.TYPE_CIRCLE, PDFAnnotation.TYPE_LINE, PDFAnnotation.TYPE_POLYGON, PDFAnnotation.TYPE_POLY_LINE -> Note.Kind.SHAPE
                PDFAnnotation.TYPE_STAMP -> Note.Kind.STAMP
                PDFAnnotation.TYPE_LINK, PDFAnnotation.TYPE_POPUP, PDFAnnotation.TYPE_WIDGET -> return@mapIndexedNotNull null
                else -> Note.Kind.OTHER
            }
            val r = a.bounds
            val size = if (kind == Note.Kind.FREE_TEXT) runCatching { a.defaultAppearance.size }.getOrDefault(12f) else 0f
            Note(i, kind, Box(r.x0 - o.x, r.y0 - o.y, r.x1 - o.x, r.y1 - o.y), a.contents.orEmpty(), size, kind != Note.Kind.MARKUP && kind != Note.Kind.OTHER)
        }
    }

    private fun annot(page: Int, index: Int): PDFAnnotation = p(page).annotations[index]

    fun deleteNote(page: Int, index: Int) = edit("Apagar") {
        val pg = p(page)
        pg.deleteAnnotation(annot(page, index))
        pg.update()
    }

    fun editNote(page: Int, index: Int, text: String) = edit("Editar texto") {
        val a = annot(page, index)
        a.contents = text
        a.update()
        p(page).update()
    }

    /** Move e, quando faz sentido, redimensiona a anotação para [to]. */
    fun moveNote(page: Int, index: Int, to: Box) = edit("Mover") {
        val o = origin(page)
        val a = annot(page, index)
        val r = a.bounds
        val target = to.rect(o)
        val dx = target.x0 - r.x0
        val dy = target.y0 - r.y0
        when (a.type) {
            PDFAnnotation.TYPE_INK -> {
                val sx = to.width / maxOf(0.1f, r.x1 - r.x0)
                val sy = to.height / maxOf(0.1f, r.y1 - r.y0)
                setInk(a, a.inkList.map { s -> s.map { Point(target.x0 + (it.x - r.x0) * sx, target.y0 + (it.y - r.y0) * sy) } })
            }
            PDFAnnotation.TYPE_LINE -> {
                val l = a.line
                a.setLine(Point(l[0].x + dx, l[0].y + dy), Point(l[1].x + dx, l[1].y + dy))
            }
            PDFAnnotation.TYPE_POLYGON, PDFAnnotation.TYPE_POLY_LINE ->
                a.vertices = a.vertices.map { Point(it.x + dx, it.y + dy) }.toTypedArray()
            else -> a.rect = target
        }
        a.update()
        p(page).update()
    }

    private fun setInk(a: PDFAnnotation, strokes: List<List<Point>>) = a.setInkList(strokes.map { it.toTypedArray() }.toTypedArray())

    /** Remove de verdade o conteúdo sob as áreas e deixa uma tarja preta. */
    fun redact(page: Int, boxes: List<Box>) = edit("Tarja permanente") {
        val o = origin(page)
        val pg = p(page)
        boxes.forEach { b ->
            val a = pg.createAnnotation(PDFAnnotation.TYPE_REDACT)
            a.rect = b.rect(o)
            a.update()
        }
        pg.applyRedactions(true, PDFPage.REDACT_IMAGE_PIXELS, PDFPage.REDACT_LINE_ART_REMOVE_IF_TOUCHED, PDFPage.REDACT_TEXT_REMOVE)
        pg.update()
    }

    fun lineAt(page: Int, x: Float, y: Float): TextLine? {
        val o = origin(page)
        val found = ArrayList<TextLine>()
        val t = p(page).toStructuredText("preserve-whitespace")
        try {
            t.walk(object : StructuredTextWalker {
                val text = StringBuilder()
                var size = 0f
                var argb = 0
                var serif = false
                var mono = false
                var bold = false
                var base = 0f
                var box: Box? = null
                override fun beginLine(bbox: Rect, wmode: Int, dir: Point) {
                    text.clear()
                    size = 0f
                    box = Box(bbox.x0 - o.x, bbox.y0 - o.y, bbox.x1 - o.x, bbox.y1 - o.y)
                }
                override fun onChar(c: Int, origin: Point, font: Font, sz: Float, q: Quad, color: Int, flags: Int, bidi: Int) {
                    if (size == 0f) {
                        size = sz
                        argb = color
                        serif = font.isSerif
                        mono = font.isMono
                        bold = font.isBold
                        base = origin.y - o.y
                    }
                    text.appendCodePoint(c)
                }
                override fun endLine() {
                    val b = box ?: return
                    if (text.isNotBlank()) found += TextLine(text.toString().trimEnd(), b, size, argb and 0xFFFFFF, serif, mono, bold, base)
                }
                override fun onImageBlock(bbox: Rect, transform: Matrix, image: Image) = Unit
                override fun beginTextBlock(bbox: Rect, flags: Int) = Unit
                override fun endTextBlock() = Unit
                override fun beginStruct(standard: String?, raw: String?, index: Int) = Unit
                override fun endStruct() = Unit
                override fun onVector(bbox: Rect, info: StructuredTextWalker.VectorInfo, argb: Int) = Unit
            })
        } finally {
            t.destroy()
        }
        return found.filter { it.box.contains(x, y) }.minByOrNull { it.box.height }
    }

    /** Apaga a linha original e escreve [text] no mesmo lugar, com tamanho e cor parecidos. */
    fun replaceLine(page: Int, line: TextLine, text: String) = edit("Editar texto") {
        val o = origin(page)
        val pg = p(page)
        val b = line.box
        // Faixa central: não encosta nas linhas vizinhas.
        val cover = Box(b.x0 - 0.5f, b.y0 + b.height * 0.25f, b.x1 + 0.5f, b.y1 - b.height * 0.25f)
        val r = pg.createAnnotation(PDFAnnotation.TYPE_REDACT)
        r.rect = cover.rect(o)
        r.update()
        pg.applyRedactions(false, PDFPage.REDACT_IMAGE_NONE, PDFPage.REDACT_LINE_ART_NONE, PDFPage.REDACT_TEXT_REMOVE)
        if (text.isNotBlank()) {
            val font = when { line.mono -> "Cour"; line.serif -> "TiRo"; else -> "Helv" }
            val pageWidth = pg.bounds.let { it.x1 - it.x0 }
            val lines = text.lines().size
            val top = line.baseline - line.size * 0.95f
            val room = maxOf(b.width, text.lines().maxOf { it.length } * line.size * 0.62f) + line.size
            val a = pg.createAnnotation(PDFAnnotation.TYPE_FREE_TEXT)
            a.writeText(
                Box(b.x0 - 1, top, minOf(pageWidth - 2, b.x0 + room), top + line.size * 1.3f * lines + 2).rect(o),
                text, line.size, line.rgb, font,
            )
            a.update()
        }
        pg.update()
    }

    // ---- Formulários

    private fun widgets(page: Int): List<PDFWidget> = p(page).widgets.orEmpty().toList()

    fun fields(page: Int): List<FormField> {
        val o = origin(page)
        return widgets(page).mapIndexedNotNull { i, w ->
            if (w.isReadOnly) return@mapIndexedNotNull null
            val kind = when (w.fieldType) {
                PDFWidget.TYPE_TEXT -> FormField.Kind.TEXT
                PDFWidget.TYPE_CHECKBOX -> FormField.Kind.CHECK
                PDFWidget.TYPE_RADIOBUTTON -> FormField.Kind.RADIO
                PDFWidget.TYPE_COMBOBOX, PDFWidget.TYPE_LISTBOX -> FormField.Kind.CHOICE
                else -> return@mapIndexedNotNull null
            }
            val r = w.bounds
            FormField(
                i, Box(r.x0 - o.x, r.y0 - o.y, r.x1 - o.x, r.y1 - o.y), kind, w.value.orEmpty(),
                if (kind == FormField.Kind.CHOICE) w.options.orEmpty().toList() else emptyList(), w.label.orEmpty(), kind == FormField.Kind.TEXT && w.isMultiline,
            )
        }
    }

    fun setField(page: Int, index: Int, value: String?) = edit("Preencher") {
        val w = widgets(page)[index]
        when {
            value == null -> w.toggle()
            w.isChoice -> w.setChoiceValue(value)
            else -> w.setTextValue(value)
        }
        w.update()
        p(page).update()
    }

    // ---- Páginas

    fun rotate(pages: Collection<Int>, degrees: Int) = edit("Girar páginas", structure = true) {
        pages.forEach { i ->
            val obj = pdf.findPage(i)
            val now = obj.getInheritable("Rotate")?.takeIf { it.isNumber }?.asInteger() ?: 0
            obj.put("Rotate", ((now + degrees) % 360 + 360) % 360)
        }
    }

    /** Nova ordem das páginas; índices ausentes são excluídos. */
    fun arrange(order: List<Int>) {
        if (order.isEmpty()) throw BookException("O PDF precisa ter pelo menos uma página")
        edit("Organizar páginas", structure = true) { pdf.rearrangePages(order.toIntArray()) }
    }

    fun delete(pages: Set<Int>) = arrange((0 until pageCount).filter { it !in pages })

    fun insertBlank(at: Int) {
        val ref = pageSize((at - 1).coerceIn(0, pageCount - 1))
        edit("Página em branco", structure = true) {
            pdf.insertPage(at, pdf.addPage(Rect(0f, 0f, ref.width, ref.height), 0, pdf.newDictionary(), ""))
        }
    }

    /** Insere todas as páginas de outro PDF e devolve quantas entraram. */
    fun insertPdf(at: Int, file: File): Int {
        val other = Document.openDocument(file.readBytes(), "application/pdf") as? PDFDocument ?: throw BookException("O arquivo escolhido não é um PDF")
        try {
            if (other.needsPassword()) throw BookException("O PDF escolhido pede senha")
            val n = other.countPages()
            edit("Juntar PDF", structure = true) {
                val graft = pdf.newPDFGraftMap()
                for (i in 0 until n) graft.graftPage(at + i, other, i)
            }
            return n
        } finally {
            other.destroy()
        }
    }

    fun insertImage(at: Int, data: ByteArray) {
        val img = runCatching { Image(data) }.getOrElse { throw BookException("Imagem não reconhecida", it) }
        edit("Inserir imagem", structure = true) {
            val w = 595f
            val h = w * img.height / maxOf(1, img.width)
            val xo = pdf.newDictionary()
            xo.put("Im", pdf.addImage(img))
            val res = pdf.newDictionary()
            res.put("XObject", xo)
            pdf.insertPage(at, pdf.addPage(Rect(0f, 0f, w, h), 0, res, "q $w 0 0 $h 0 0 cm /Im Do Q"))
        }
    }

    fun extract(pages: List<Int>, target: File) {
        val out = PDFDocument()
        try {
            val graft = out.newPDFGraftMap()
            pages.forEachIndexed { i, src -> graft.graftPage(i, pdf, src) }
            saveTo(target) { out.save(it.absolutePath, "garbage=deduplicate,compress=yes") }
        } finally {
            out.destroy()
        }
    }

    // ---- Salvar

    /** [newPassword]: null mantém a proteção atual, "" remove, qualquer outro valor protege com AES-256. */
    fun save(target: File, newPassword: String? = null) {
        if (newPassword != null && (',' in newPassword || newPassword.any { it.code !in 33..126 })) {
            throw BookException("Use uma senha sem espaços, acentos ou vírgulas")
        }
        val options = buildString {
            append("garbage=compact,compress=yes,compress-images=yes,compress-fonts=yes")
            when {
                newPassword == null -> Unit
                newPassword.isEmpty() -> append(",decrypt=yes")
                else -> append(",encrypt=aes-256,user-password=$newPassword,owner-password=$newPassword")
            }
        }
        saveTo(target) { pdf.save(it.absolutePath, options) }
        dirty = false
    }

    private fun saveTo(target: File, write: (File) -> Unit) {
        val dir = target.absoluteFile.parentFile
        dir.mkdirs()
        val tmp = File(dir, ".${target.name}.ninive-tmp")
        try {
            write(tmp)
            if (tmp.length() == 0L) throw BookException("Falha ao gravar o PDF")
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: java.nio.file.FileSystemException) {
            throw BookException("Não foi possível gravar em ${target.name}: o arquivo está aberto em outro programa ou a pasta é protegida", e)
        } finally {
            tmp.delete()
        }
    }

    override fun close() {
        super.close()
        copy.delete()
    }

    private fun Int.floats() = floatArrayOf((this shr 16 and 255) / 255f, (this shr 8 and 255) / 255f, (this and 255) / 255f)
}
