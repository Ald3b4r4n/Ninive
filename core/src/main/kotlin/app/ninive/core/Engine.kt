package app.ninive.core

import app.ninive.core.convert.Apple
import app.ninive.core.convert.DocBinary
import app.ninive.core.convert.Docx
import app.ninive.core.convert.EpubInfo
import app.ninive.core.convert.FixedEpub
import app.ninive.core.convert.HtmlBook
import app.ninive.core.convert.Kfx
import app.ninive.core.convert.Mobi
import app.ninive.core.convert.Odt
import app.ninive.core.convert.Rtf
import app.ninive.core.convert.Texts
import app.ninive.core.convert.Xml
import app.ninive.core.convert.all
import app.ninive.core.convert.attr
import app.ninive.core.docs.ComicDoc
import app.ninive.core.docs.DjvuDoc
import app.ninive.core.docs.FitzDoc
import app.ninive.core.docs.PdfEditor
import app.ninive.core.ps.PostScript
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.DocumentWriter
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.Rect
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile

/** O que se descobre de um arquivo ao colocá-lo na biblioteca. */
class BookFacts(
    val cover: ByteArray?,
    val ratio: Float,
    val pages: Int,
    val title: String?,
    val author: String?,
    val series: String?,
    val number: Double?,
    val year: Int?,
    val manga: Boolean,
    val problem: String?,
)

/** Abre qualquer formato e cuida dos arquivos convertidos em [cache]. */
class Engine(private val cache: File, private val codec: ImageCodec) {
    private val converted = File(cache, "convertidos")
    private val work = File(cache, "trabalho")
    val layoutCacheDir = File(cache, "quadros")

    init {
        // Sobras de uma sessão que terminou à força.
        work.deleteRecursively()
        work.mkdirs()
        converted.mkdirs()
        layoutCacheDir.mkdirs()
    }

    private fun scratch(ext: String) = File(work, UUID.randomUUID().toString() + ext)

    private fun key(file: File): String {
        val id = "$CONVERTER_VERSION|${file.absolutePath}|${file.length()}|${file.lastModified()}"
        return MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** Resultado da conversão, reaproveitado enquanto o original não mudar. */
    private fun convertedFile(file: File, build: (String) -> File): File {
        val k = key(file)
        synchronized(LOCKS[Math.floorMod(k.hashCode(), LOCKS.size)]) {
            converted.listFiles { f -> f.nameWithoutExtension == k && f.extension != "tmp" }?.firstOrNull()?.let {
                it.setLastModified(System.currentTimeMillis())
                return it
            }
            val made = build(k)
            prune()
            return made
        }
    }

    private fun prune() {
        val files = converted.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        files.forEach { f ->
            total += f.length()
            if (total > CACHE_LIMIT) f.delete()
        }
    }

    private fun epub(k: String, b: HtmlBook) = File(converted, "$k.epub").also { b.write(it) }
    private fun pdf(k: String, d: ByteArray) = File(converted, "$k.pdf").also { it.writeBytes(d) }

    /** Formato pelo nome, corrigido pelo conteúdo quando a extensão mente. */
    fun format(file: File): Format? {
        val byName = Format.ofName(file.name) ?: return null
        val magic = Sniffer.sniff(file)
        return when (magic) {
            Magic.PDF -> if (byName == Format.EPUB || byName == Format.TEXT || byName.isComicArchive || byName == Format.DOC || byName == Format.DOCX) Format.PDF else byName
            Magic.RTF -> if (byName == Format.DOC || byName == Format.DOCX) Format.RTF else byName
            Magic.OLE -> if (byName == Format.DOCX) Format.DOC else byName
            Magic.ZIP -> if (byName == Format.DOC) Format.DOCX else byName
            Magic.MOBI -> Format.MOBI
            Magic.KFX -> Format.KFX
            Magic.DJVU -> Format.DJVU
            else -> byName
        }
    }

    private fun isFxl(file: File) = runCatching { FixedEpub.pages(file) }.getOrNull()

    fun open(file: File, password: String? = null): BookDoc {
        if (!file.isFile) throw BookException("O arquivo não está mais em ${file.parent}")
        if (!file.canRead()) throw BookException("Sem permissão para ler ${file.name}")
        if (file.length() == 0L) throw BookException("O arquivo está vazio (0 bytes)")
        val f = format(file) ?: throw BookException("Formato não suportado: ${file.extension}")
        return friendly {
            when (f) {
                Format.CBZ, Format.CBR, Format.CB7, Format.CBT -> ComicDoc(file, codec, scratch(""))
                Format.DJVU -> DjvuDoc(file)
                Format.PDF -> editor(file, password)
                Format.EPUB -> isFxl(file)?.let { ComicDoc(file, codec, it) } ?: fitz(prepare(file, f), password)
                else -> prepare(file, f).let { if (it.extension == "pdf") editor(it, password) else fitz(it, password) }
            }
        }
    }

    private fun editor(file: File, password: String?): BookDoc {
        // Cópia de trabalho: o original fica livre para outros programas e só muda ao salvar.
        val copy = scratch(".pdf")
        file.copyTo(copy)
        val doc = try {
            Document.openDocument(copy.absolutePath)
        } catch (e: Throwable) {
            copy.delete()
            throw e
        }
        val pdf = doc as? PDFDocument ?: return FitzDoc(doc, password, onClose = { copy.delete() })
        return PdfEditor(pdf, password, copy)
    }

    private fun fitz(file: File, password: String?): FitzDoc {
        val open = { Document.openDocument(file.absolutePath) }
        return FitzDoc(open(), password, open)
    }

    /** Devolve um arquivo que o MuPDF abre direto, convertendo quando preciso. */
    private fun prepare(file: File, format: Format): File = when (format) {
        Format.EPUB -> {
            if (runCatching { EpubInfo.read(file).encrypted }.getOrDefault(false)) throw DrmException()
            file
        }
        Format.FB2 -> if (Sniffer.sniff(file) == Magic.ZIP) convertedFile(file) { k ->
            File(converted, "$k.fb2").also { out ->
                ZipFile(file).use { z ->
                    val e = z.entries().asSequence().firstOrNull { it.name.endsWith(".fb2", true) } ?: throw BookException("Nenhum livro FB2 dentro do ZIP")
                    z.getInputStream(e).use { i -> out.outputStream().use { i.copyTo(it) } }
                }
            }
        } else file
        Format.POSTSCRIPT -> convertedFile(file) { k -> File(converted, "$k.pdf").also { PostScript.toPdf(file, it, scratch("")) } }
        Format.MOBI -> if (Sniffer.sniff(file) == Magic.PDF) file else convertedFile(file) { k ->
            when (val r = Mobi(file).convert()) {
                is Mobi.Result.Book -> epub(k, r.book)
                is Mobi.Result.Pdf -> pdf(k, r.data)
            }
        }
        Format.KFX -> convertedFile(file) { k -> epub(k, Kfx(file).convert()) }
        Format.DOCX -> convertedFile(file) { k ->
            if (Sniffer.sniff(file) != Magic.ZIP) throw BookException("Documento do Word corrompido ou protegido por senha")
            epub(k, Docx.convert(file))
        }
        Format.DOC -> if (Sniffer.sniff(file) == Magic.XML) file else convertedFile(file) { k -> epub(k, DocBinary.convert(file)) }
        Format.ODT -> convertedFile(file) { k -> epub(k, Odt.convert(file)) }
        Format.RTF -> convertedFile(file) { k -> epub(k, Rtf(file.readBytes(), file.nameWithoutExtension).convert()) }
        Format.PAGES, Format.IBA -> convertedFile(file) { k ->
            when (val r = Apple.convert(file)) {
                is Apple.Result.Book -> epub(k, r.book)
                is Apple.Result.Pdf -> pdf(k, r.data)
                Apple.Result.Epub -> {
                    if (EpubInfo.read(file).encrypted) throw DrmException()
                    file.copyTo(File(converted, "$k.epub"), overwrite = true)
                }
            }
        }
        Format.TEXT -> convertedFile(file) { k -> epub(k, Texts.convert(file)) }
        else -> file
    }

    private inline fun <T> friendly(block: () -> T): T = try {
        block()
    } catch (e: BookException) {
        throw e
    } catch (e: OutOfMemoryError) {
        throw BookException("Arquivo grande demais para a memória disponível", e)
    } catch (e: UnsatisfiedLinkError) {
        throw BookException("Componente de leitura ausente na instalação. Reinstale o Nínive.", e)
    } catch (e: Exception) {
        throw BookException("Não foi possível abrir: arquivo corrompido ou em um formato que o Nínive não reconhece", e)
    }

    // ---- Biblioteca

    /** Capa em JPEG e metadados. Nunca lança: o problema vem descrito no resultado. */
    fun facts(file: File): BookFacts = try {
        friendly { readFacts(file) }
    } catch (e: PasswordNeeded) {
        BookFacts(null, 0.7f, 0, null, null, null, null, null, false, "Protegido por senha")
    } catch (e: BookException) {
        BookFacts(null, 0.7f, 0, null, null, null, null, null, false, e.message)
    }

    private fun readFacts(file: File): BookFacts {
        if (file.length() == 0L) throw BookException("O arquivo está vazio (0 bytes)")
        val f = format(file) ?: throw BookException("Formato não suportado")
        if (f.isComicArchive) {
            val c = ComicDoc.cover(file) ?: throw BookException("Nenhuma imagem encontrada dentro do arquivo")
            val (jpeg, ratio) = shrink(c.image) ?: (null to 0.65f)
            val i = c.info
            return BookFacts(jpeg, ratio, c.pages, i?.title, i?.writer, i?.series, i?.number, i?.year, i?.manga == true, null)
        }
        var title: String? = null
        var author: String? = null
        var series: String? = null
        var number: Double? = null
        var image: ByteArray? = null
        when (f) {
            Format.EPUB -> EpubInfo.read(file).let {
                if (it.encrypted) throw DrmException()
                title = it.title; author = it.author; series = it.series; number = it.number; image = it.cover
            }
            Format.MOBI -> if (Sniffer.sniff(file) == Magic.MOBI) Mobi(file).let { title = it.title; author = it.author; image = it.cover() }
            Format.KFX -> Kfx(file).let { title = it.title; author = it.author; image = it.cover() }
            Format.FB2 -> runCatching { fb2(prepare(file, f)) }.getOrNull()?.let { title = it.title; author = it.author; series = it.series; number = it.number; image = it.cover }
            Format.IBA, Format.PAGES -> image = Apple.cover(file)
            else -> Unit
        }
        image?.let { shrink(it) }?.let { (jpeg, ratio) ->
            // Arquivos Kindle protegidos têm capa legível, mas não abrem: avisa já na estante.
            val problem = if (f == Format.MOBI || f == Format.KFX) runCatching { prepare(file, f) }.exceptionOrNull()?.let { (it as? BookException)?.message ?: "Não foi possível ler este arquivo" } else null
            return BookFacts(jpeg, ratio, 0, title, author, series, number, null, false, problem)
        }
        val doc = when (f) {
            Format.DJVU -> DjvuDoc(file)
            else -> fitz(prepare(file, f), null)
        }
        return doc.use { d ->
            if (d.isReflowable) d.relayout(TextLayout(width = 360f, height = 540f, fontSize = 12f), 0)
            val size = d.pageSize(0)
            val h = COVER_HEIGHT
            val w = (h * size.ratio).toInt().coerceIn(40, h * 2)
            BookFacts(
                codec.jpeg(d.render(0, w, h), 84), size.ratio, if (d.isReflowable) 0 else d.pageCount,
                title ?: d.title?.takeIf { f != Format.PDF || usefulTitle(it) }, author ?: d.author, series, number, null, false, null,
            )
        }
    }

    /** Muitos PDFs trazem como título o nome do arquivo do Word ou lixo do gerador. */
    private fun usefulTitle(t: String) = t.length > 3 && !Regex("(?iu)(microsoft word|untitled|sem t[íi]tulo|\\.(docx?|pdf|indd|qxd|xlsx?|pptx?|cdr|ai|tmp)$|^[\\d_.-]+$)").containsMatchIn(t)

    private fun shrink(data: ByteArray): Pair<ByteArray, Float>? {
        val s = codec.size(data) ?: return null
        // Capa dupla (frente e verso abertos): a frente é a metade direita, mas cortar erraria em artes largas.
        val h = minOf(COVER_HEIGHT.toFloat(), s.height).toInt().coerceAtLeast(1)
        val w = (h * s.ratio).toInt().coerceIn(1, COVER_HEIGHT * 2)
        val px = codec.decode(data, w, h) ?: return null
        return codec.jpeg(px, 84) to s.ratio
    }

    private class Fb2(val title: String?, val author: String?, val series: String?, val number: Double?, val cover: ByteArray?)

    private fun fb2(file: File): Fb2 {
        val root = file.inputStream().buffered().use { Xml.parse(it) }.documentElement
        val info = root.all("title-info").firstOrNull()
        val who = info?.all("author")?.firstOrNull()
        val name = listOf("first-name", "middle-name", "last-name").mapNotNull { n -> who?.all(n)?.firstOrNull()?.textContent?.trim()?.ifEmpty { null } }.joinToString(" ")
        val seq = info?.all("sequence")?.firstOrNull()
        val id = info?.all("coverpage")?.firstOrNull()?.all("image")?.firstOrNull()?.attr("href")?.removePrefix("#")
        val cover = id?.let { i -> root.all("binary").firstOrNull { it.getAttribute("id") == i } }?.let { java.util.Base64.getMimeDecoder().decode(it.textContent) }
        return Fb2(info?.all("book-title")?.firstOrNull()?.textContent?.trim(), name.ifEmpty { null }, seq?.attr("name")?.ifBlank { null }, seq?.attr("number")?.toDoubleOrNull(), cover)
    }

    // ---- Exportar

    /** Grava [doc] como PDF. Quadrinhos mantêm as imagens originais, sem recomprimir. */
    fun exportPdf(doc: BookDoc, target: File, progress: (Int, Int) -> Unit = { _, _ -> }, cancelled: () -> Boolean = { false }) {
        val total = doc.pageCount
        target.absoluteFile.parentFile?.mkdirs()
        val tmp = File(target.absoluteFile.parentFile, ".${target.name}.ninive-tmp")
        try {
            if (doc is FitzDoc) {
                doc.writeTo(DocumentWriter(tmp.absolutePath, "pdf", "compress=yes"), progress, cancelled)
            } else {
                val pdf = PDFDocument()
                try {
                    for (i in 0 until total) {
                        if (cancelled()) return
                        val size = doc.pageSize(i)
                        val original = (doc as? ComicDoc)?.original(i)?.takeIf { HtmlBook.imageType(it) in setOf("jpg", "png") }
                        val data = original ?: run {
                            val h = if (doc is ComicDoc) size.height.toInt() else (size.height * 200 / 72).toInt()
                            codec.jpeg(doc.render(i, (h * size.ratio).toInt().coerceAtLeast(1), h), 88)
                        }
                        val img = Image(data)
                        val w = if (doc is ComicDoc) 595f else size.width
                        val h = w / size.ratio
                        val xo = pdf.newDictionary()
                        xo.put("Im", pdf.addImage(img))
                        val res = pdf.newDictionary()
                        res.put("XObject", xo)
                        pdf.insertPage(-1, pdf.addPage(Rect(0f, 0f, w, h), 0, res, "q $w 0 0 $h 0 0 cm /Im Do Q"))
                        img.destroy()
                        progress(i + 1, total)
                    }
                    pdf.save(tmp.absolutePath, "garbage=compact,compress=yes")
                } finally {
                    pdf.destroy()
                }
            }
            if (cancelled()) return
            java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    fun cacheSize(): Long = converted.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
    fun clearCache() { converted.listFiles()?.forEach { it.delete() } }

    private companion object {
        /** Aumente ao mudar um conversor, para refazer o que está em cache. */
        const val CONVERTER_VERSION = 1
        const val CACHE_LIMIT = 1_500_000_000L
        const val COVER_HEIGHT = 720
        val LOCKS = Array(16) { Any() }
    }
}
