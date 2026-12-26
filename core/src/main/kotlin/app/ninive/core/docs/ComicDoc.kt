package app.ninive.core.docs

import app.ninive.core.BookDoc
import app.ninive.core.BookException
import app.ninive.core.ImageCodec
import app.ninive.core.Magic
import app.ninive.core.Names
import app.ninive.core.PagePixels
import app.ninive.core.PageSize
import app.ninive.core.PageTint
import app.ninive.core.Sniffer
import app.ninive.core.comic.ComicCameraMath
import app.ninive.core.comic.NormalizedRect
import app.ninive.core.comic.sha256Hex
import com.github.junrar.Archive
import java.io.Closeable
import java.io.File
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream

/** Quadrinho compactado (ZIP, RAR, 7-Zip ou TAR): uma imagem por página, em ordem natural. */
class ComicDoc private constructor(private val source: PageSource, private val codec: ImageCodec) : BookDoc {
    constructor(file: File, codec: ImageCodec, workDir: File) : this(openOrExplain(file, workDir), codec)

    /** EPUB de layout fixo feito de uma imagem por página: [pages] são os caminhos dentro do arquivo. */
    constructor(file: File, codec: ImageCodec, pages: List<String>) : this(ZipSource(file, pages), codec)

    private val sizes = HashMap<Int, PageSize>()

    init {
        if (source.names.isEmpty()) {
            source.close()
            throw BookException("Nenhuma imagem encontrada dentro do arquivo")
        }
    }

    override val pageCount get() = source.names.size
    val info: ComicInfo? by lazy { source.comicInfo()?.let { ComicInfo.parse(it) } }
    override val title get() = info?.title
    override val author get() = info?.writer

    override fun pageSize(page: Int) = sizes.getOrPut(page) {
        runCatching { codec.size(source.read(page)) }.getOrNull() ?: PageSize(1000f, 1500f)
    }

    override fun render(page: Int, width: Int, height: Int, tint: PageTint): PagePixels {
        val px = runCatching { codec.decode(source.read(page), width, height) }.getOrNull()
            ?: PagePixels(width, height, IntArray(width * height) { -0x2F2F30 })
        if (tint == PageTint.SEPIA) Tints.apply(px.argb, tint)
        return px
    }

    /** Bytes originais da imagem, para exportar sem perda. */
    fun original(page: Int): ByteArray = source.read(page)

    /** Hash SHA-256 dos bytes da página (chave de cache de quadros/balões). */
    fun pageHash(page: Int): String = sha256Hex(source.read(page))

    /** Decodifica em resolução reduzida (~800px no maior lado) para detecção rápida de quadros e balões. */
    fun decodeForLayout(page: Int, maxDim: Int = 800): Pair<PagePixels, String>? {
        val data = source.read(page)
        val hash = sha256Hex(data)
        val orig = sizes.getOrPut(page) { runCatching { codec.size(data) }.getOrNull() ?: PageSize(1000f, 1500f) }
        val ow = orig.width.coerceAtLeast(1f)
        val oh = orig.height.coerceAtLeast(1f)
        val scale = minOf(1f, maxDim / maxOf(ow, oh))
        val w = (ow * scale).toInt().coerceAtLeast(32)
        val h = (oh * scale).toInt().coerceAtLeast(32)
        val px = runCatching { codec.decode(data, w, h) }.getOrNull() ?: return null
        return px to hash
    }

    /** Recorta uma sub-região diretamente dos bytes originais em alta resolução (para balões ampliados). */
    fun decodeRegion(
        page: Int,
        rect: NormalizedRect,
        maxDim: Int = 1800,
        tint: PageTint = PageTint.NONE,
        padding: Float = 0.04f,
    ): PagePixels? {
        val data = source.read(page)
        val orig = sizes.getOrPut(page) { runCatching { codec.size(data) }.getOrNull() ?: PageSize(1000f, 1500f) }
        val crop = ComicCameraMath.computeBalloonCropPixels(rect, orig.width.toInt(), orig.height.toInt(), padding)
        if (crop.width <= 0 || crop.height <= 0) return null
        val px = runCatching { codec.decodeRegion(data, crop.x, crop.y, crop.width, crop.height, maxDim) }.getOrNull()
            ?: fallbackCrop(data, orig, crop, maxDim)
            ?: return null
        if (tint == PageTint.SEPIA) Tints.apply(px.argb, tint)
        return px
    }

    private fun fallbackCrop(data: ByteArray, orig: PageSize, crop: app.ninive.core.comic.PixelCrop, maxDim: Int): PagePixels? {
        val ow = orig.width.toInt().coerceAtLeast(1)
        val oh = orig.height.toInt().coerceAtLeast(1)
        val fullScale = minOf(1f, (maxDim * 2f) / maxOf(ow, oh))
        val fw = (ow * fullScale).toInt().coerceAtLeast(1)
        val fh = (oh * fullScale).toInt().coerceAtLeast(1)
        val full = runCatching { codec.decode(data, fw, fh) }.getOrNull() ?: return null
        val cx = (crop.x * fullScale).toInt().coerceIn(0, fw - 1)
        val cy = (crop.y * fullScale).toInt().coerceIn(0, fh - 1)
        val cw = (crop.width * fullScale).toInt().coerceIn(1, fw - cx)
        val ch = (crop.height * fullScale).toInt().coerceIn(1, fh - cy)
        val out = IntArray(cw * ch)
        for (y in 0 until ch) System.arraycopy(full.argb, (cy + y) * fw + cx, out, y * cw, cw)
        return PagePixels(cw, ch, out)
    }

    override fun close() = source.close()

    companion object {
        private val images = setOf("jpg", "jpeg", "jpe", "png", "webp", "gif", "bmp", "avif", "jfif")

        internal fun isPage(name: String): Boolean {
            val n = name.replace('\\', '/')
            return n.substringAfterLast('.', "").lowercase() in images &&
                !n.startsWith("__MACOSX/") && "/__MACOSX/" !in n && !n.substringAfterLast('/').startsWith("._")
        }

        private fun isPassword(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(8)
            .any { it.javaClass.simpleName.contains("Password") || it.message.orEmpty().contains("encrypt", true) }

        /** Só a primeira página, sem extrair o resto: usado para a capa. */
        fun cover(file: File): Cover? = when (Sniffer.sniff(file)) {
            Magic.ZIP, Magic.SEVEN_Z, Magic.RAR -> openSource(file, null).use { s ->
                if (s.names.isEmpty()) null else Cover(s.read(0), s.names.size, s.comicInfo()?.let { ComicInfo.parse(it) })
            }
            else -> tarCover(file)
        }

        private fun tarCover(file: File): Cover? {
            var names = emptyList<String>()
            var xml: ByteArray? = null
            tar(file).use { t ->
                names = generateSequence { t.nextEntry }.onEach { e ->
                    if (e.name.substringAfterLast('/').equals("ComicInfo.xml", true) && e.size < 4_000_000) xml = t.readBytes()
                }.filter { it.isFile && isPage(it.name) }.map { it.name }.toList()
            }
            val first = names.minWithOrNull(Names.natural) ?: return null
            tar(file).use { t ->
                while (true) {
                    val e = t.nextEntry ?: return null
                    if (e.name == first) return Cover(t.readBytes(), names.size, xml?.let { ComicInfo.parse(it) })
                }
            }
        }

        private fun openOrExplain(file: File, workDir: File): PageSource = try {
            openSource(file, workDir)
        } catch (e: BookException) {
            workDir.deleteRecursively()
            throw e
        } catch (e: Throwable) {
            workDir.deleteRecursively()
            throw BookException(if (isPassword(e)) "Quadrinho protegido por senha não é suportado" else "Arquivo de quadrinhos corrompido ou incompleto", e)
        }

        private fun openSource(file: File, workDir: File?): PageSource = when (Sniffer.sniff(file)) {
            Magic.ZIP -> ZipSource(file)
            Magic.RAR -> RarSource(file, workDir)
            Magic.SEVEN_Z -> SevenZSource(file, workDir)
            else -> TarSource(file, workDir ?: throw BookException("Formato de quadrinhos não reconhecido"))
        }

        internal fun tar(file: File): TarArchiveInputStream {
            val raw = file.inputStream().buffered(256 * 1024)
            raw.mark(8)
            val a = raw.read()
            val b = raw.read()
            raw.reset()
            return TarArchiveInputStream(
                when {
                    a == 0x1F && b == 0x8B -> GzipCompressorInputStream(raw, true)
                    a == 'B'.code && b == 'Z'.code -> BZip2CompressorInputStream(raw, true)
                    a == 0xFD && b == '7'.code -> XZCompressorInputStream(raw, true)
                    else -> raw
                },
                "UTF-8",
            )
        }
    }
}

class Cover(val image: ByteArray, val pages: Int, val info: ComicInfo?)

/** Metadados no padrão ComicRack (ComicInfo.xml), muito usado em CBZ/CBR. */
data class ComicInfo(val series: String?, val number: Double?, val title: String?, val volume: Int?, val writer: String?, val year: Int?, val manga: Boolean) {
    companion object {
        fun parse(xml: ByteArray): ComicInfo? = runCatching {
            val root = app.ninive.core.convert.Xml.parse(xml).documentElement
            fun v(name: String) = root.getElementsByTagName(name).item(0)?.textContent?.trim()?.ifEmpty { null }
            ComicInfo(
                v("Series"), v("Number")?.replace(',', '.')?.toDoubleOrNull(), v("Title"), v("Volume")?.toIntOrNull(), v("Writer"),
                v("Year")?.toIntOrNull(), v("Manga").equals("YesAndRightToLeft", true),
            )
        }.getOrNull()
    }
}

internal interface PageSource : Closeable {
    val names: List<String>
    fun read(index: Int): ByteArray
    fun comicInfo(): ByteArray?
}

private fun isInfo(name: String) = name.replace('\\', '/').substringAfterLast('/').equals("ComicInfo.xml", true)

/** ZIP permite acesso direto: nada é extraído para o disco. */
private class ZipSource(file: File, order: List<String>? = null) : PageSource {
    private val zip = ZipFile.builder().setFile(file).get()
    private val pages = order?.mapNotNull { zip.getEntry(it) } ?: zip.entries.asSequence().filter { !it.isDirectory && ComicDoc.isPage(it.name) }.sortedWith(compareBy(Names.natural) { it.name }).toList()
    override val names = pages.map { it.name }
    override fun read(index: Int) = zip.getInputStream(pages[index]).use { it.readBytes() }
    override fun comicInfo() = zip.entries.asSequence().firstOrNull { isInfo(it.name) }?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
    override fun close() = zip.close()
}

/**
 * RAR e 7-Zip "sólidos" só podem ser lidos em sequência. Com pasta de trabalho, o arquivo é extraído
 * uma vez e as páginas vêm do disco; sem ela (capa), lê só o necessário.
 */
private abstract class SequentialSource(private val dir: File?) : PageSource {
    protected fun target(index: Int) = File(dir!!, "%05d.img".format(index))
    protected val extracted get() = dir != null
    abstract fun readDirect(index: Int): ByteArray
    override fun read(index: Int): ByteArray = if (dir != null) target(index).readBytes() else readDirect(index)
    override fun close() { dir?.deleteRecursively() }
}

private class RarSource(file: File, dir: File?) : SequentialSource(dir) {
    private val rar = Archive(file)
    private val headers = rar.fileHeaders.filter { !it.isDirectory }
    private val pages = headers.filter { ComicDoc.isPage(it.fileName) }.sortedWith(compareBy(Names.natural) { it.fileName })
    override val names = pages.map { it.fileName }

    init {
        if (headers.any { it.isEncrypted }) {
            rar.close()
            throw BookException("Quadrinho protegido por senha não é suportado")
        }
        if (extracted) {
            dir!!.mkdirs()
            val order = pages.withIndex().associate { (i, h) -> h to i }
            for (h in headers) order[h]?.let { i -> target(i).outputStream().buffered().use { rar.extractFile(h, it) } }
        }
    }

    private fun bytes(h: com.github.junrar.rarfile.FileHeader) = java.io.ByteArrayOutputStream().also { rar.extractFile(h, it) }.toByteArray()
    override fun readDirect(index: Int) = bytes(pages[index])
    override fun comicInfo() = headers.firstOrNull { isInfo(it.fileName) }?.let { runCatching { bytes(it) }.getOrNull() }
    override fun close() {
        rar.close()
        super.close()
    }
}

private class SevenZSource(file: File, dir: File?) : SequentialSource(dir) {
    private val zip = SevenZFile.builder().setFile(file).get()
    private val pages = zip.entries.filter { !it.isDirectory && it.hasStream() && ComicDoc.isPage(it.name.orEmpty()) }.sortedWith(compareBy(Names.natural) { it.name })
    override val names = pages.map { it.name }
    private val xml = zip.entries.firstOrNull { isInfo(it.name.orEmpty()) }

    init {
        if (extracted) {
            dir!!.mkdirs()
            val order = names.withIndex().associate { (i, n) -> n to i }
            while (true) {
                val e = zip.nextEntry ?: break
                val i = order[e.name] ?: continue
                target(i).outputStream().use { out -> zip.getInputStream(e).copyTo(out, 128 * 1024) }
            }
        }
    }

    override fun readDirect(index: Int) = zip.getInputStream(pages[index]).use { it.readBytes() }
    override fun comicInfo() = xml?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
    override fun close() {
        zip.close()
        super.close()
    }
}

private class TarSource(file: File, dir: File) : SequentialSource(dir) {
    private var xml: ByteArray? = null
    override val names: List<String>

    init {
        dir.mkdirs()
        val found = ArrayList<Pair<String, File>>()
        ComicDoc.tar(file).use { t ->
            while (true) {
                val e = t.nextEntry ?: break
                if (!e.isFile) continue
                if (isInfo(e.name)) xml = t.readBytes()
                if (!ComicDoc.isPage(e.name)) continue
                val f = File(dir, "t${found.size}")
                f.outputStream().use { t.copyTo(it, 128 * 1024) }
                found += e.name to f
            }
        }
        val sorted = found.sortedWith(compareBy(Names.natural) { it.first })
        sorted.forEachIndexed { i, (_, f) -> f.renameTo(target(i)) }
        names = sorted.map { it.first }
    }

    override fun readDirect(index: Int) = error("sem extração")
    override fun comicInfo() = xml
}
