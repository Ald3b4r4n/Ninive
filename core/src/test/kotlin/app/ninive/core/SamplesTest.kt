package app.ninive.core

import app.ninive.core.convert.TextFile
import app.ninive.core.docs.ComicDoc
import app.ninive.core.docs.FormField
import app.ninive.core.docs.MarkKind
import app.ninive.core.docs.Note
import app.ninive.core.docs.PdfEditor
import app.ninive.core.docs.ShapeKind
import app.ninive.core.docs.Vec
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

/** Abre cada amostra de scripts/make_samples.py. Sem a pasta de amostras, os testes são pulados. */
class SamplesTest {
    private val samples = File(System.getProperty("ninive.samples"))
    private val out = File(samples.parentFile, "saida").apply { mkdirs() }
    private val engine = Engine(File(out, "cache"), AwtCodec)

    private fun sample(end: String): File {
        assumeTrue("sem amostras em $samples", samples.isDirectory)
        return samples.walkTopDown().first { it.name.endsWith(end) }
    }

    private fun png(name: String, p: PagePixels) {
        val im = BufferedImage(p.width, p.height, BufferedImage.TYPE_INT_RGB)
        im.setRGB(0, 0, p.width, p.height, p.argb, 0, p.width)
        ImageIO.write(im, "png", File(out, "$name.png"))
    }

    private fun snap(name: String, d: BookDoc, page: Int) {
        val s = d.pageSize(page)
        png(name, d.render(page, (900 * s.ratio).toInt(), 900))
    }

    @Test fun everySampleOpensAndDraws() {
        assumeTrue(samples.isDirectory)
        val failures = ArrayList<String>()
        for (f in samples.walkTopDown().filter { it.isFile }.sortedBy { it.name }) {
            if ("senha" in f.name) continue
            try {
                val t = System.nanoTime()
                val facts = engine.facts(f)
                check(facts.problem == null) { "problema: ${facts.problem}" }
                checkNotNull(facts.cover) { "sem capa" }
                File(out, "capa-${f.name}.jpg").writeBytes(facts.cover!!)
                engine.open(f).use { d ->
                    if (d.isReflowable) d.relayout(TextLayout(), 0)
                    val n = d.pageCount
                    check(n > 0) { "0 páginas" }
                    val p = minOf(1, n - 1)
                    snap(f.name, d, p)
                    val text = (0 until minOf(n, 4)).joinToString("\n") { d.text(it) }
                    println("OK %-42s %3d pág. %2d no sumário, %5d letras, %4d ms | %s | %s".format(f.name, n, d.toc().size, text.length, (System.nanoTime() - t) / 1_000_000, facts.title, facts.author))
                    if (Format.ofName(f.name)?.isComicArchive != true && "fixo" !in f.name && f.extension != "eps" && f.extension != "ps") check(text.length > 40) { "sem texto" }
                }
            } catch (e: Throwable) {
                failures += "${f.name}: $e ${generateSequence(e.cause) { it.cause }.joinToString(" <- ")}\n   ${(e.cause ?: e).stackTrace.take(6).joinToString("\n   ")}"
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test fun kindleTextSurvivesConversion() {
        for (end in listOf(".mobi", ".azw", ".azw3", ".kfx", ".iba", ".pages", ".fb2", "(docx).docx", "(doc).doc", "(rtf).rtf", "(odt).odt", "(texto).txt")) {
            val f = sample(end)
            engine.open(f).use { d ->
                d.relayout(TextLayout(), 0)
                val all = (0 until d.pageCount).joinToString("\n") { d.text(it) }.replace(Regex("\\s+"), " ")
                val expected = when {
                    "Ata" in f.name -> listOf("Ata da reunião", "Assunto 2 — aquisição de obras", "doze títulos", "pinguim — “aspas”", "Aprovar orçamento", "Dom Casmurro", "1882")
                    end in listOf(".azw", ".kfx", ".iba", ".pages") -> listOf("De como Itaguaí ganhou", "Simão Bacamarte", "o meu emprego único", "expansão íntima", "sal das coisas")
                    else -> listOf("conheço de vista e de chapéu", "Já acabei, murmurou ele", "Rua de Mata-cavalos")
                }
                // A hifenização e a justificação mudam espaços, não letras.
                val flat = all.replace(" ", "").replace("\u00AD", "")
                expected.forEach { assertTrue(it.replace(" ", "") in flat, "$end: faltou \"$it\" em ${all.take(1500)}") }
                assertTrue(d.toc().isNotEmpty(), "$end: sem sumário")
            }
        }
    }

    @Test fun comicPagesAreInNaturalOrder() {
        assertIs<ComicDoc>(engine.open(sample("Zênite #01 (2026).cbz"))).use { assertEquals(12, it.pageCount) }
        val facts = engine.facts(sample("kumo_v02.cb7"))
        assertEquals("Kumo", facts.series)
        assertEquals(2.0, facts.number)
        assertTrue(facts.manga)
        assertIs<ComicDoc>(engine.open(sample("(layout fixo).epub"))).close()
    }

    @Test fun passwordIsAsked() {
        val f = sample("com senha.pdf")
        assertFalse(assertFailsWith<PasswordNeeded> { engine.open(f) }.wrong)
        assertTrue(assertFailsWith<PasswordNeeded> { engine.open(f, "errada") }.wrong)
        engine.open(f, "1234").use { assertTrue(it.pageCount > 1) }
        assertEquals("Protegido por senha", engine.facts(f).problem)
    }

    @Test fun reflowKeepsThePlace() {
        engine.open(sample("Dom Casmurro.epub")).use { d ->
            d.relayout(TextLayout(), 0)
            val page = d.pageCount / 2
            val words = d.text(page).trim().take(40)
            val bigger = d.relayout(TextLayout(fontSize = 20f, ink = "D9DDE3"), page)
            assertTrue(bigger > page, "$bigger > $page")
            png("epub-escuro", d.render(bigger, 600, 886, PageTint.DARK))
            val back = d.relayout(TextLayout(), bigger)
            assertTrue(Math.abs(back - page) <= 1, "$back ~ $page ($words)")
            assertTrue((0 until d.pageCount).any { d.search(it, "chapeu").isNotEmpty() }, "busca sem acento")
        }
    }

    @Test fun editPdf() {
        val f = File(out, "editar.pdf")
        sample("Manual da Biblioteca.pdf").copyTo(f, overwrite = true)
        val original = f.readBytes()
        (engine.open(f) as PdfEditor).use { e ->
            val n = e.pageCount
            val hit = e.search(0, "Bacamarte").first()
            e.mark(0, MarkKind.HIGHLIGHT, listOf(hit), 0xF5C76B)
            e.ink(0, listOf(listOf(Vec(60f, 600f), Vec(120f, 640f), Vec(200f, 590f))), 0xC02020, 3f)
            e.shape(0, ShapeKind.ARROW, Vec(300f, 600f), Vec(420f, 650f), 0x1F4E9E, 2f, false)
            e.freeText(0, Box(60f, 660f, 300f, 690f), "Anotação: revisão", 14f, 0x1F4E9E)
            e.note(0, Vec(500f, 100f), "Lembrete")
            e.image(0, Box(400f, 680f, 520f, 780f), AwtCodec.jpeg(PagePixels(60, 50, IntArray(3000) { -0xFF9900 }), 90))
            assertEquals(6, e.notes(0).size)
            val box = e.notes(0).first { it.kind == Note.Kind.INK }
            e.moveNote(0, box.index, box.box.moved(40f, 20f))
            assertEquals(box.box.x0 + 40, e.notes(0).first { it.kind == Note.Kind.INK }.box.x0, 2f)
            e.undo()
            assertEquals(box.box.x0, e.notes(0).first { it.kind == Note.Kind.INK }.box.x0, 2f)
            e.redo()
            snap("pdf-anotado", e, 0)

            val line = assertNotNull(e.search(1, "caridade").firstOrNull()?.let { e.lineAt(1, it.x0 + 2, it.y0 + it.height / 2) })
            e.replaceLine(1, line, "Linha trocada: ação e coração")
            assertTrue("Linha trocada" in e.text(1) || e.notes(1).any { "Linha trocada" in it.contents })
            assertTrue(e.search(1, "caridade").isEmpty())
            e.redact(1, listOf(e.search(1, "boticário").first()))
            assertTrue(e.search(1, "boticário").isEmpty())
            snap("pdf-trocado", e, 1)

            e.rotate(listOf(2), 90)
            assertTrue(e.pageSize(2).ratio > 1)
            e.insertBlank(1)
            assertEquals(n + 1, e.pageCount)
            e.delete(setOf(1))
            assertEquals(n, e.pageCount)
            e.arrange(listOf(1, 0) + (2 until n))
            assertTrue("Bacamarte" in e.text(1))
            assertEquals(1, e.insertPdf(0, sample("(formulário).pdf")))
            assertTrue(original.contentEquals(f.readBytes()), "o original só muda ao salvar")
            e.save(f)
            e.extract(listOf(0, 2), File(out, "extraido.pdf"))
            assertEquals(n + 1, e.pageCount)
        }
        (engine.open(f) as PdfEditor).use { e -> assertTrue(e.notes(2).size >= 6, "${e.notes(2)}") }
        engine.open(File(out, "extraido.pdf")).use { assertEquals(2, it.pageCount) }
    }

    @Test fun fillFormAndProtect() {
        val f = File(out, "ficha.pdf")
        sample("(formulário).pdf").copyTo(f, overwrite = true)
        (engine.open(f) as PdfEditor).use { e ->
            val fields = e.fields(0)
            assertEquals(5, fields.size)
            e.setField(0, fields.first { it.kind == FormField.Kind.TEXT }.index, "José Álvares")
            e.setField(0, fields.first { it.kind == FormField.Kind.CHECK }.index, null)
            e.setField(0, fields.first { it.kind == FormField.Kind.CHOICE }.index, "30 dias")
            snap("ficha", e, 0)
            e.save(f, "segredo")
        }
        assertFailsWith<PasswordNeeded> { engine.open(f) }
        (engine.open(f, "segredo") as PdfEditor).use { e ->
            assertEquals("José Álvares", e.fields(0).first { it.kind == FormField.Kind.TEXT }.value)
            assertEquals("30 dias", e.fields(0).first { it.kind == FormField.Kind.CHOICE }.value)
            e.save(f, "")
        }
        engine.open(f).close()
    }

    @Test fun exportsToPdf() {
        for (end in listOf("kumo_v01.cbt", "Dom Casmurro.epub", ".djvu")) {
            val t = File(out, "exportado.pdf")
            engine.open(sample(end)).use { d ->
                if (d.isReflowable) d.relayout(TextLayout(), 0)
                engine.exportPdf(d, t)
                engine.open(t).use { assertEquals(d.pageCount, it.pageCount, end) }
            }
        }
    }

    @Test fun textEncodingsRoundTrip() {
        val f = File(out, "texto.txt")
        for (enc in TextFile.Encoding.entries) {
            TextFile.write(f, "Ação\ncoração ░▒\n".let { if (enc == TextFile.Encoding.ANSI) "Ação\ncoração\n" else if (enc == TextFile.Encoding.DOS) "Aço ░▒\nfim\n" else it }, enc, crlf = true)
            val r = TextFile.decode(f.readBytes(), enc == TextFile.Encoding.DOS)
            assertEquals(enc, r.encoding)
            assertTrue(r.crlf)
            assertTrue(r.text.startsWith("A") && r.text.lines().size == 3, "$enc ${r.text}")
        }
    }

    object AwtCodec : ImageCodec {
        override fun size(data: ByteArray) = ImageIO.read(ByteArrayInputStream(data))?.let { PageSize(it.width.toFloat(), it.height.toFloat()) }
        override fun decode(data: ByteArray, width: Int, height: Int): PagePixels? {
            val src = ImageIO.read(ByteArrayInputStream(data)) ?: return null
            val im = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE)
            im.createGraphics().apply {
                setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                drawImage(src, 0, 0, width, height, null)
                dispose()
            }
            return PagePixels(width, height, im.getRGB(0, 0, width, height, null, 0, width))
        }
        override fun jpeg(pixels: PagePixels, quality: Int): ByteArray {
            val im = BufferedImage(pixels.width, pixels.height, BufferedImage.TYPE_INT_RGB)
            im.setRGB(0, 0, pixels.width, pixels.height, pixels.argb, 0, pixels.width)
            return ByteArrayOutputStream().also { ImageIO.write(im, "jpg", it) }.toByteArray()
        }
    }
}
