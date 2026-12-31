package app.ninive.desktop

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.ninive.core.CrashLog
import app.ninive.core.Engine
import app.ninive.core.ImageCodec
import app.ninive.core.Library
import app.ninive.core.PagePixels
import app.ninive.core.PageSize
import app.ninive.core.ReleaseAsset
import app.ninive.core.ReleaseInfo
import app.ninive.core.comic.OnnxPageLayoutDetector
import app.ninive.core.comic.PageLayoutDetector
import app.ninive.ui.AppState
import app.ninive.ui.NiniveApp
import kotlinx.coroutines.launch
import app.ninive.ui.Platform
import app.ninive.core.adDomains
import app.ninive.core.OnlinePolicy
import app.ninive.ui.SettingsStore
import app.ninive.ui.multi
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import java.io.PrintWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.swing.JFileChooser
import javax.swing.UIManager
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect

object Paths {
    private val home = File(System.getProperty("user.home"))

    /** Pasta do programa instalado (onde fica o .exe), ou null rodando pelo Gradle. */
    val appDir: File? = System.getProperty("jpackage.app-path")?.let { File(it).parentFile }

    /** Com portatil.txt ao lado do programa, tudo fica na própria pasta e não há atualização automática. */
    val portable = appDir?.let { File(it, "portatil.txt").isFile } == true

    val dataDir: File by lazy {
        val dir = if (portable) File(appDir, "dados") else File(System.getenv("APPDATA") ?: home.path, "Ninive")
        dir.apply { mkdirs() }
    }

    /** Capas e conversões: na pasta do programa quando dá para gravar lá (o disco C costuma estar cheio). */
    val cacheDir: File by lazy {
        val local = appDir?.let { File(it, "cache") }
        if (local != null && runCatching { local.mkdirs(); File(local, ".teste").apply { writeText("") }.delete() }.getOrDefault(false)) local
        else File(System.getenv("LOCALAPPDATA") ?: dataDir.path, "Ninive/cache").apply { mkdirs() }
    }
}

/** A primeira janela abre uma porta local; as seguintes mandam os arquivos para ela e encerram. */
class SingleInstance(private val port: Int = 47_393) {
    private var server: ServerSocket? = null

    fun acquire(args: List<String>): Boolean = try {
        server = ServerSocket(port, 10, InetAddress.getLoopbackAddress())
        true
    } catch (_: Exception) {
        runCatching {
            Socket(InetAddress.getLoopbackAddress(), port).use { s ->
                PrintWriter(s.getOutputStream().bufferedWriter(Charsets.UTF_8), true).use { w ->
                    w.println("NINIVE")
                    if (args.isEmpty()) w.println("--show") else args.forEach { w.println(it) }
                }
            }
        }
        false
    }

    fun listen(onMessage: (String) -> Unit) {
        val s = server ?: return
        thread(isDaemon = true, name = "ninive-instancia") {
            while (!s.isClosed) runCatching {
                s.accept().use { c ->
                    val lines = c.getInputStream().bufferedReader(Charsets.UTF_8).readLines()
                    if (lines.firstOrNull() == "NINIVE") lines.drop(1).filter { it.isNotBlank() }.forEach(onMessage)
                }
            }
        }
    }

    fun release() = runCatching { server?.close() }
}

/** Decodifica imagens com o Skia (JPEG, PNG, WebP, GIF, BMP, AVIF). */
object SkiaCodec : ImageCodec {
    override fun size(data: ByteArray) = runCatching { Image.makeFromEncoded(data).use { PageSize(it.width.toFloat(), it.height.toFloat()) } }.getOrNull()

    override fun decode(data: ByteArray, width: Int, height: Int): PagePixels? = runCatching {
        Image.makeFromEncoded(data).use { img ->
            Bitmap().use { bmp ->
                bmp.allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
                Canvas(bmp).use { c ->
                    c.drawImageRect(img, Rect.makeWH(img.width.toFloat(), img.height.toFloat()), Rect.makeWH(width.toFloat(), height.toFloat()), FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true)
                }
                val bytes = bmp.readPixels() ?: return null
                val ints = IntArray(width * height)
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(ints)
                PagePixels(width, height, ints)
            }
        }
    }.getOrNull()

    /** Recorte HD direto via Skia drawImageRect sobre a sub-região original, sem re-escalar miniaturas borradas. */
    override fun decodeRegion(data: ByteArray, x: Int, y: Int, width: Int, height: Int, maxDim: Int): PagePixels? = runCatching {
        Image.makeFromEncoded(data).use { img ->
            val rx0 = x.coerceIn(0, img.width - 1)
            val ry0 = y.coerceIn(0, img.height - 1)
            val rx1 = (x + width).coerceIn(rx0 + 1, img.width)
            val ry1 = (y + height).coerceIn(ry0 + 1, img.height)
            val rw = rx1 - rx0
            val rh = ry1 - ry0
            val scale = minOf(1f, maxDim.toFloat() / maxOf(rw, rh))
            val outW = (rw * scale).toInt().coerceAtLeast(1)
            val outH = (rh * scale).toInt().coerceAtLeast(1)
            Bitmap().use { bmp ->
                bmp.allocPixels(ImageInfo(outW, outH, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
                Canvas(bmp).use { c ->
                    c.drawImageRect(
                        img,
                        Rect.makeXYWH(rx0.toFloat(), ry0.toFloat(), rw.toFloat(), rh.toFloat()),
                        Rect.makeWH(outW.toFloat(), outH.toFloat()),
                        FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
                        null,
                        true,
                    )
                }
                val bytes = bmp.readPixels() ?: return null
                val ints = IntArray(outW * outH)
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(ints)
                PagePixels(outW, outH, ints)
            }
        }
    }.getOrNull()

    override fun jpeg(pixels: PagePixels, quality: Int): ByteArray = toImage(pixels).use { it.encodeToData(EncodedImageFormat.JPEG, quality)!!.bytes }

    fun bitmap(p: PagePixels): Bitmap {
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo(p.width, p.height, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        val buf = ByteBuffer.allocate(p.argb.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.asIntBuffer().put(p.argb)
        bmp.installPixels(buf.array())
        bmp.setImmutable()
        return bmp
    }

    fun toImage(p: PagePixels): Image = bitmap(p).use { Image.makeFromBitmap(it) }
}

private val incoming = Channel<String>(Channel.UNLIMITED)

class DesktopPlatform(private val onnxRunner: DesktopOnnxRunner = DesktopOnnxRunner()) : Platform {
    override val appVersion = BuildInfo.VERSION
    override val isDesktop = true
    override val comicLayoutDetector: PageLayoutDetector = OnnxPageLayoutDetector(onnxRunner)
    var frame: Frame? = null
    var onQuit: () -> Unit = {}
    fun closeVision() = onnxRunner.close()
    private val full = mutableStateOf(false)
    override var fullscreen: Boolean
        get() = full.value
        set(v) { full.value = v }

    override suspend fun pickFiles(title: String, extensions: List<String>, multiple: Boolean): List<File> = withContext(Dispatchers.Main) {
        val d = FileDialog(frame, title, FileDialog.LOAD)
        d.isMultipleMode = multiple
        // No Windows o filtro vai no nome do arquivo.
        d.file = extensions.joinToString(";") { "*.$it" }
        d.isVisible = true
        d.files.orEmpty().toList()
    }

    override suspend fun pickFolder(): String? = withContext(Dispatchers.Main) {
        val c = JFileChooser(File(System.getProperty("user.home")))
        c.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        c.dialogTitle = "Escolher pasta da biblioteca"
        c.approveButtonText = "Escolher"
        if (c.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) c.selectedFile.absolutePath else null
    }

    override suspend fun pickSave(title: String, suggested: String): File? = withContext(Dispatchers.Main) {
        val d = FileDialog(frame, title, FileDialog.SAVE)
        d.file = suggested
        d.isVisible = true
        val name = d.file ?: return@withContext null
        val ext = suggested.substringAfterLast('.', "")
        File(d.directory, if (ext.isNotEmpty() && !name.endsWith(".$ext", true)) "$name.$ext" else name)
    }

    override fun reveal(file: File) {
        thread {
            if (file.exists()) ProcessBuilder("explorer.exe", "/select,", file.absolutePath).start()
            else file.parentFile?.takeIf { it.isDirectory }?.let { ProcessBuilder("explorer.exe", it.absolutePath).start() }
        }
    }

    override fun copyText(text: String) = Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)

    override fun bitmap(pixels: PagePixels): ImageBitmap = SkiaCodec.bitmap(pixels).asComposeImageBitmap()

    override fun decode(data: ByteArray): ImageBitmap? = runCatching { Image.makeFromEncoded(data).toComposeImageBitmap() }.getOrNull()

    override fun takeCrashReport(): String? = CrashLog.take(File(Paths.dataDir, "ultimo-erro.txt"))

    override fun imageResource(name: String): ImageBitmap? = runCatching {
        DesktopPlatform::class.java.getResourceAsStream("/$name")?.use { Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap() }
    }.getOrNull()

    override fun browse(app: AppState, url: String) {
        app.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val exe = (System.getProperty("java.library.path").split(File.pathSeparator) +
                    listOfNotNull(System.getProperty("ninive.browser")))
                    .map { File(it, "Online.exe") }.first { it.isFile }
                val policy = OnlinePolicy(java.net.URI(url).host)
                val process = ProcessBuilder(exe.absolutePath, url, adDomains.joinToString(","),
                    policy.pages.joinToString(","), policy.resources.joinToString(",")).start()
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            val file = File(String(java.util.Base64.getDecoder().decode(line), Charsets.UTF_8))
                            app.scope.launch { if (file.isFile) app.openFiles(listOf(file)) }
                        }
                    }
                    check(process.waitFor() == 0)
                } finally { process.destroy() }
            } catch (e: Exception) {
                app.scope.launch { app.message("Falha ao abrir fontes online. Verifique o WebView2.") }
            }
        }
    }
    override val updateDir: File get() = File(Paths.cacheDir, "atualizacao").apply { mkdirs() }

    override fun pickUpdateAsset(release: ReleaseInfo): ReleaseAsset? =
        if (Paths.appDir != null && !Paths.portable) release.asset { it.endsWith("-windows-setup.exe") } else null

    override fun installUpdate(file: File) {
        ProcessBuilder(file.absolutePath).directory(file.parentFile).start()
        onQuit()
    }
}

private fun arg(app: AppState, a: String) {
    val f = File(a.trim().removeSurrounding("\""))
    if (f.isFile) app.openFiles(listOf(f))
}

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    val instance = SingleInstance()
    if (!instance.acquire(args.toList())) return
    CrashLog.install(File(Paths.dataDir, "ultimo-erro.txt"), "Nínive ${BuildInfo.VERSION} · ${System.getProperty("os.name")} ${System.getProperty("os.version")} · Java ${System.getProperty("java.version")}")
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    args.forEach { incoming.trySend(it) }

    val engine = Engine(Paths.cacheDir, SkiaCodec)
    val settings = SettingsStore(File(Paths.dataDir, "ajustes.json"))
    val platform = DesktopPlatform()
    val icon = DesktopPlatform::class.java.getResourceAsStream("/ninive.png")?.use { BitmapPainter(Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap()) }

    application(exitProcessOnExit = true) {
        val scope = rememberCoroutineScope()
        val library = remember { Library(Paths.dataDir, Paths.cacheDir, engine, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())) }
        val app = remember { AppState(platform, engine, library, settings, scope) }
        val saved = settings.now.window
        val state = rememberWindowState(
            placement = if (settings.now.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            size = if (saved.size == 4) DpSize(saved[2].dp, saved[3].dp) else DpSize(1280.dp, 840.dp),
            position = if (saved.size == 4) WindowPosition(saved[0].dp, saved[1].dp) else WindowPosition.PlatformDefault,
        )
        fun quit() {
            settings.update {
                it.copy(
                    maximized = state.placement == WindowPlacement.Maximized,
                    window = if (state.placement == WindowPlacement.Floating) listOf(state.position.x.value.toInt(), state.position.y.value.toInt(), state.size.width.value.toInt(), state.size.height.value.toInt()) else it.window,
                )
            }
            app.dispose()
            platform.closeVision()
            instance.release()
            exitApplication()
        }
        platform.onQuit = { quit() }

        // Tela cheia do leitor.
        var before by remember { mutableStateOf(WindowPlacement.Floating) }
        LaunchedEffect(platform.fullscreen) {
            if (platform.fullscreen) {
                before = state.placement
                state.placement = WindowPlacement.Fullscreen
            } else if (state.placement == WindowPlacement.Fullscreen) {
                state.placement = before
            }
        }
        LaunchedEffect(Unit) {
            app.start()
            instance.listen { incoming.trySend(it) }
            for (a in incoming) {
                if (a != "--show") runCatching { arg(app, a) }
                javax.swing.SwingUtilities.invokeLater {
                    platform.frame?.let { f -> if (f.state == Frame.ICONIFIED) f.state = Frame.NORMAL; f.toFront(); f.requestFocus() }
                }
            }
        }

        Window(
            onCloseRequest = { if (app.reader?.modified == true) app.reader?.close() else quit() },
            state = state, title = app.reader?.book?.title?.let { "$it — Nínive" } ?: "Nínive", icon = icon,
            onKeyEvent = { e ->
                if (e.type == KeyEventType.KeyDown && app.reader == null && app.writer == null) {
                    when {
                        e.key == Key.Escape -> app.onBack()
                        e.isCtrlPressed && e.key == Key.O -> { app.addFiles(); true }
                        else -> false
                    }
                } else if (e.type == KeyEventType.KeyDown && app.writer != null && e.isCtrlPressed && e.key == Key.S) {
                    app.writer?.save(); true
                } else if (e.type == KeyEventType.KeyDown && app.writer != null && e.key == Key.Escape) {
                    app.writer?.requestClose(); true
                } else {
                    false
                }
            },
            onPreviewKeyEvent = { e ->
                multi = e.isCtrlPressed || e.isShiftPressed
                false
            },
        ) {
            DisposableEffect(Unit) {
                platform.frame = window
                window.minimumSize = java.awt.Dimension(480, 560)
                onDispose { platform.frame = null }
            }
            val drop = remember {
                object : DragAndDropTarget {
                    override fun onDrop(event: DragAndDropEvent): Boolean = runCatching {
                        val t = event.awtTransferable
                        if (!t.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return false
                        @Suppress("UNCHECKED_CAST")
                        val files = t.getTransferData(DataFlavor.javaFileListFlavor) as List<File>
                        val dirs = files.filter { it.isDirectory }
                        dirs.forEach { app.library.addFolder(it.absolutePath) }
                        if (dirs.isNotEmpty()) app.message("Procurando livros e quadrinhos em ${dirs.joinToString { it.name }}")
                        app.openFiles(files.filter { it.isFile })
                        true
                    }.getOrDefault(false)
                }
            }
            Box(Modifier.fillMaxSize().dragAndDropTarget(shouldStartDragAndDrop = { true }, target = drop)) { NiniveApp(app) }
        }
    }
}
