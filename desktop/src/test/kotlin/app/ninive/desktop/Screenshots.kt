package app.ninive.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import app.ninive.core.Engine
import app.ninive.core.Library
import app.ninive.core.PageTint
import app.ninive.core.docs.MarkKind
import app.ninive.core.docs.PdfEditor
import app.ninive.core.docs.ShapeKind
import app.ninive.core.docs.Vec
import app.ninive.ui.AppState
import app.ninive.ui.Ask
import app.ninive.core.Box
import app.ninive.ui.EditTool
import app.ninive.ui.NiniveApp
import app.ninive.ui.Phase
import app.ninive.ui.Section
import app.ninive.ui.SettingsStore
import app.ninive.ui.SidePanel
import app.ninive.ui.ThemeMode
import app.ninive.ui.ViewMode
import java.io.File
import java.nio.file.Files
import javax.swing.SwingUtilities
import kotlin.system.exitProcess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import org.jetbrains.skia.EncodedImageFormat

/** A interface real desenhada fora da tela, com a biblioteca de amostras: capturas para revisão e para o README. */
class Stage(samples: File, val w: Int, val h: Int, dark: Boolean = false, scale: Float = 1.25f, mobile: Boolean = false) : AutoCloseable {
    private val tmp = Files.createTempDirectory("ninive-shots").toFile()
    val settings = SettingsStore(File(tmp, "ajustes.json")).also { s -> s.update { it.copy(theme = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, checkUpdates = false) } }
    val engine = Engine(File(tmp, "cache"), SkiaCodec)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    val library: Library
    val app: AppState
    private val scene: ImageComposeScene
    private var now = 0L

    init {
        File(tmp, "dados").mkdirs()
        File(tmp, "dados/biblioteca.json").writeText("{\"folders\":[\"" + samples.absolutePath.replace("\\", "\\\\") + "\"]}")
        library = Library(File(tmp, "dados"), File(tmp, "cache"), engine, scope)
        val platform = object : app.ninive.ui.Platform by DesktopPlatform() {
            override val isDesktop = !mobile
        }
        app = ui { AppState(platform, engine, library, settings, scope) }
        scene = ui { ImageComposeScene(w, h, Density(scale), Dispatchers.Swing) { NiniveApp(app) } }
        ui { app.start() }
        settle()
    }

    fun <T> ui(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        var r: Result<T>? = null
        SwingUtilities.invokeAndWait { r = runCatching(block) }
        return r!!.getOrThrow()
    }

    fun settle(frames: Int = 6, stepMs: Long = 60) = repeat(frames) {
        now += stepMs * 1_000_000
        ui { scene.render(now).close() }
        Thread.sleep(10)
    }

    private fun busy() = ui { library.scan.value.running || app.reader?.phase == Phase.Loading || app.reader?.searching == true || app.busy != null }

    fun idle() {
        val end = System.currentTimeMillis() + 180_000
        settle(3)
        while (busy() && System.currentTimeMillis() < end) {
            Thread.sleep(50)
            settle(1)
        }
        // Páginas e capas são desenhadas em segundo plano.
        repeat(12) { Thread.sleep(60); settle(1) }
    }

    fun pointer(type: PointerEventType, at: Offset, pressed: Boolean, right: Boolean = false) = ui {
        now += 16_000_000
        scene.sendPointerEvent(
            type, at, timeMillis = now / 1_000_000, buttons = PointerButtons(isPrimaryPressed = pressed && !right, isSecondaryPressed = pressed && right),
            button = if (type == PointerEventType.Move) null else if (right) PointerButton.Secondary else PointerButton.Primary,
        )
        scene.render(now).close()
    }

    fun hover(x: Float, y: Float) {
        pointer(PointerEventType.Enter, Offset(x, y), false)
        pointer(PointerEventType.Move, Offset(x, y), false)
        Thread.sleep(700)
        settle(14, 80)
    }

    fun click(x: Float, y: Float, right: Boolean = false) {
        pointer(PointerEventType.Move, Offset(x, y), false)
        pointer(PointerEventType.Press, Offset(x, y), true, right)
        pointer(PointerEventType.Release, Offset(x, y), false, right)
        Thread.sleep(360)
    }

    /** Arrasta passando pelos pontos, com o dedo ou com o mouse. [hold]: segura antes de mover. */
    fun drag(from: Offset, to: Offset, touch: Boolean, hold: Boolean = false) {
        fun send(t: PointerEventType, at: Offset, down: Boolean) = ui {
            now += 16_000_000
            scene.sendPointerEvent(
                t, at, timeMillis = now / 1_000_000, type = if (touch) PointerType.Touch else PointerType.Mouse,
                buttons = PointerButtons(isPrimaryPressed = down), button = if (t == PointerEventType.Move) null else PointerButton.Primary,
            )
            scene.render(now).close()
        }
        if (!touch) send(PointerEventType.Move, from, false)
        send(PointerEventType.Press, from, true)
        if (hold) { Thread.sleep(700); settle(12, 60) }
        for (i in 1..20) send(PointerEventType.Move, from + (to - from) * (i / 20f), true)
        // Parado no fim: solta sem embalo.
        repeat(12) { send(PointerEventType.Move, to, true) }
        send(PointerEventType.Release, to, false)
        settle()
    }

    /** Dois dedos em volta de um ponto: a distância entre eles vai de [from] a [to] enquanto o ponto anda [walk]. */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    fun pinch(center: Offset, from: Float, to: Float, walk: Offset) {
        fun send(t: PointerEventType, k: Float, a: Boolean, b: Boolean) = ui {
            now += 16_000_000
            val c = center + walk * k
            val half = Offset((from + (to - from) * k) / 2f, 0f)
            scene.sendPointerEvent(
                t,
                listOf(
                    androidx.compose.ui.scene.ComposeScenePointer(androidx.compose.ui.input.pointer.PointerId(1), c - half, a, PointerType.Touch),
                    androidx.compose.ui.scene.ComposeScenePointer(androidx.compose.ui.input.pointer.PointerId(2), c + half, b, PointerType.Touch),
                ),
                timeMillis = now / 1_000_000,
            )
            scene.render(now).close()
        }
        send(PointerEventType.Press, 0f, true, false)
        send(PointerEventType.Press, 0f, true, true)
        for (i in 1..20) send(PointerEventType.Move, i / 20f, true, true)
        repeat(12) { send(PointerEventType.Move, 1f, true, true) }
        send(PointerEventType.Release, 1f, true, false)
        send(PointerEventType.Release, 1f, false, false)
        settle()
    }

    /** Cópia do que está na tela, para ler cores. */
    fun <T> look(block: (org.jetbrains.skia.Bitmap) -> T): T = ui {
        now += 16_000_000
        scene.render(now).use { img -> org.jetbrains.skia.Bitmap.makeFromImage(img).use(block) }
    }

    fun shot(file: File) {
        idle()
        ui {
            now += 400_000_000
            scene.render(now).close()
            now += 400_000_000
            scene.render(now).use { file.writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        }
        println("captura: ${file.name}")
    }

    fun book(name: String) = library.data.value.books.first { it.file.name.contains(name) }

    fun open(name: String) {
        ui { app.open(book(name)) }
        idle()
    }

    override fun close() {
        ui { app.dispose(); scene.close() }
        tmp.deleteRecursively()
    }
}

fun main(args: Array<String>) {
    val out = File(args.firstOrNull() ?: "build/screenshots").apply { mkdirs() }
    val samples = File(System.getProperty("ninive.samples") ?: ".work/samples")
    var code = 0
    try {
        Stage(samples, 1600, 1000).use { s ->
            val app = s.app
            // Alguns já lidos e em andamento, como numa biblioteca de verdade.
            s.ui {
                val day = 86_400_000L
                val t = System.currentTimeMillis()
                s.library.update(s.book("Zênite #01").id) { it.copy(opened = t - 5 * day, finished = true, progress = 1f) }
                s.library.update(s.book("Zênite #02").id) { it.copy(opened = t - 3 * day, finished = true, progress = 1f) }
                s.library.update(s.book("Zênite #03").id) { it.copy(opened = t - day, progress = 0.42f) }
                s.library.update(s.book("Dom Casmurro.epub").id) { it.copy(opened = t - 2 * 3600_000, progress = 0.35f, favorite = true) }
                s.library.update(s.book("Manual da Biblioteca").id) { it.copy(opened = t - 4 * day, progress = 0.6f) }
            }
            s.shot(File(out, "inicio.png"))
            s.ui { app.go(Section.COMICS) }
            s.shot(File(out, "quadrinhos.png"))
            s.ui { app.series = "COMICS/" + s.book("Zênite #01").seriesKey }
            s.shot(File(out, "serie.png"))
            s.ui { app.go(Section.BOOKS) }
            s.hover(400f, 300f)
            s.shot(File(out, "livros.png"))
            s.ui { app.go(Section.DOCUMENTS) }
            s.shot(File(out, "documentos.png"))

            s.open("Zênite #03")
            s.ui { app.reader!!.changeMode(ViewMode.DOUBLE); app.reader!!.goTo(3) }
            s.shot(File(out, "leitor-hq.png"))
            s.ui { app.closeReader() }

            s.open("Dom Casmurro.epub")
            s.shot(File(out, "leitor-livro.png"))
            s.ui { app.reader!!.setTint(PageTint.SEPIA); app.reader!!.panel = SidePanel.TOC }
            s.shot(File(out, "leitor-sepia.png"))
            s.ui { app.reader!!.panel = SidePanel.SEARCH; app.reader!!.query = "chapéu"; app.reader!!.search("chapéu") }
            s.shot(File(out, "busca.png"))
            s.ui { app.reader!!.setTint(PageTint.NONE); app.closeReader() }

            // PDF com marcações feitas pelas ferramentas do editor.
            val pdf = File(s.book("Manual da Biblioteca").path)
            val copy = File(out.parentFile, "Manual (editado).pdf")
            pdf.copyTo(copy, overwrite = true)
            s.ui { app.openFiles(listOf(copy)) }
            s.idle()
            val r = s.ui { app.reader!! }
            s.ui { r.changeMode(ViewMode.SINGLE) }
            s.idle()
            runBlocking {
                r.use { d ->
                    val e = d as PdfEditor
                    e.mark(0, MarkKind.HIGHLIGHT, e.search(0, "Itaguaí"), 0xF5C76B)
                    e.mark(0, MarkKind.UNDERLINE, e.search(0, "Simão Bacamarte"), 0x1F4E9E)
                    e.ink(0, listOf(listOf(Vec(70f, 700f), Vec(110f, 690f), Vec(150f, 720f), Vec(200f, 695f), Vec(240f, 715f))), 0xC0262D, 2.5f)
                    e.shape(0, ShapeKind.ARROW, Vec(330f, 640f), Vec(250f, 600f), 0xC0262D, 2f, false)
                    e.freeText(0, Box(340f, 625f, 540f, 660f), "Revisar este trecho", 13f, 0xC0262D)
                    e.note(0, Vec(520f, 90f), "Conferir a data com a secretaria.")
                }
            }
            s.ui { r.edit(0) {}; r.toggleEditing(); r.choose(EditTool.HIGHLIGHT) }
            s.shot(File(out, "editor-pdf.png"))
            s.ui { r.ask = Ask.Pages }
            s.shot(File(out, "paginas.png"))
            s.ui { r.ask = null; r.app.closeReader() }
            copy.delete()

            s.ui { app.go(Section.SETTINGS) }
            s.shot(File(out, "ajustes.png"))
            s.ui { app.go(Section.ABOUT) }
            s.shot(File(out, "sobre.png"))
        }
        Stage(samples, 1600, 1000, dark = true).use { s ->
            s.ui { s.app.go(Section.COMICS) }
            s.shot(File(out, "escuro.png"))
            s.open("Dom Casmurro.epub")
            s.ui { s.app.reader!!.setTint(PageTint.DARK) }
            s.shot(File(out, "leitor-escuro.png"))
        }
        // Tamanho de celular, para conferir o layout do Android.
        Stage(samples, 1080, 2340, scale = 2.75f, mobile = true).use { s ->
            s.ui { s.app.go(Section.COMICS) }
            s.shot(File(out, "celular-quadrinhos.png"))
            s.open("Zênite #03")
            s.shot(File(out, "celular-leitor.png"))
        }
    } catch (e: Throwable) {
        e.printStackTrace()
        code = 1
    }
    exitProcess(code)
}
