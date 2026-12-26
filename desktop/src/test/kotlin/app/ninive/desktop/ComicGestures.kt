package app.ninive.desktop

import androidx.compose.ui.geometry.Offset
import app.ninive.core.comic.ComicCameraMath
import app.ninive.core.comic.ReaderFocusState
import app.ninive.ui.ComicFocusMode
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.system.exitProcess

private var comicFailures = 0
private fun checkComic(name: String, ok: Boolean, detail: String) {
    println("${if (ok) "ok   " else "FALHA"} $name — $detail")
    if (!ok) comicFailures++
}

private fun makeSyntheticComicPage(): ByteArray {
    val img = BufferedImage(1000, 1040, BufferedImage.TYPE_INT_ARGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.color = Color.WHITE
    g.fillRect(0, 0, 1000, 1040)
    val panels = listOf(
        Triple(intArrayOf(50, 50, 430, 430), Color(252, 200, 118), listOf("HOJE VAMOS", "TESTAR A SUA", "PERCEPÇÃO.")),
        Triple(intArrayOf(520, 50, 430, 430), Color(245, 112, 134), listOf("ESSA É UMA", "OBRA DO", "BASQUIAT.")),
        Triple(intArrayOf(50, 520, 430, 430), Color(140, 70, 30), listOf("O QUE VOCÊ", "PODE FALAR", "SOBRE ELA?")),
        Triple(intArrayOf(520, 520, 430, 430), Color(35, 32, 40), listOf("NÃO SEI,", "DOUTOR,", "ESTOU PERDIDO.")),
    )
    for ((r, bg, lines) in panels) {
        g.color = bg
        g.fillRect(r[0], r[1], r[2], r[3])
        g.color = Color.BLACK
        g.stroke = BasicStroke(6f)
        g.drawRect(r[0], r[1], r[2], r[3])
        val bx = r[0] + 55
        val by = r[1] + 28
        val bw = 315
        val bh = 205
        g.color = Color.WHITE
        g.fillOval(bx, by, bw, bh)
        g.color = Color.BLACK
        g.stroke = BasicStroke(4f)
        g.drawOval(bx, by, bw, bh)
        g.font = Font(Font.SANS_SERIF, Font.BOLD, 24)
        lines.forEachIndexed { i, line -> g.drawString(line, bx + 48, by + 70 + i * 38) }
    }
    g.color = Color.BLACK
    g.font = Font(Font.SANS_SERIF, Font.BOLD, 20)
    g.drawString("@TESTE", 52, 1015)
    g.dispose()
    return ByteArrayOutputStream().also { ImageIO.write(img, "jpg", it) }.toByteArray()
}

private fun makeCbz(target: File, pageBytes: List<ByteArray>) {
    ZipOutputStream(target.outputStream().buffered()).use { z ->
        pageBytes.forEachIndexed { i, bytes ->
            z.putNextEntry(ZipEntry("pagina_%02d.jpg".format(i + 1)))
            z.write(bytes)
            z.closeEntry()
        }
    }
}

/**
 * Testa o fluxo real de leitura de quadrinhos (CBZ) na interface Compose:
 * FullPage -> toque no quadro -> PanelFocus (1 -> 2 -> 3 -> 4) -> toque no balão -> BalloonOverlay ->
 * retorno ao quadro -> retorno à página inteira -> modo Lupa de balões em tela cheia -> isolamento de PDF.
 */
fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { ".work/comic-gestos" }).apply { deleteRecursively(); mkdirs() }
    val customImg = args.getOrNull(1)?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
    val dir = File(out, "hqs").apply { mkdirs() }
    val p1 = customImg?.readBytes() ?: makeSyntheticComicPage()
    makeCbz(File(dir, "Tirinha #01.cbz"), listOf(p1, makeSyntheticComicPage()))
    // Também cria um PDF simples para garantir que o modo de quadros NÃO ativa em PDF.
    File(dir, "Documento.pdf").writeText(
        "%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Count 1/Kids[3 0 R]>>endobj\n3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 600 800]>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF",
        Charsets.ISO_8859_1,
    )

    var code = 0
    try {
        Stage(dir, 1080, 2340, scale = 2.75f, mobile = true).use { s ->
            s.idle()
            s.open("Documento")
            val pdfReader = s.ui { s.app.reader!! }
            checkComic("PDF isolado: foco de quadrinhos desligado", !pdfReader.comicGuidedAvailable, "comicGuidedAvailable=${pdfReader.comicGuidedAvailable}")
            s.ui { s.app.closeReader() }
            s.idle()

            s.open("Tirinha")
            val r = s.ui { s.app.reader!! }
            checkComic("CBZ habilita foco de quadrinhos", r.comicGuidedAvailable, "comicGuidedAvailable=${r.comicGuidedAvailable}")

            // Espera detecção de layout em background concluir.
            repeat(30) {
                if (s.ui { r.comicLayouts[0] != null }) return@repeat
                Thread.sleep(60)
                s.settle(1)
            }
            val layout = s.ui { r.comicLayouts[0] }
            checkComic("Layout detectado com 4 quadros", layout != null && layout.panels.size == 4, "panels=${layout?.panels?.size}, balloons=${layout?.allBalloons()?.size}")
            if (layout != null) {
                layout.panels.forEachIndexed { idx, p ->
                    println("  Quadro ${idx + 1}: bounds=(%.2f, %.2f, %.2f, %.2f) baloes=%d".format(p.bounds.left, p.bounds.top, p.bounds.right, p.bounds.bottom, p.balloons.size))
                    p.balloons.forEach { b ->
                        println("    Balao ${b.id}: bounds=(%.2f, %.2f, %.2f, %.2f) poly=%d".format(b.bounds.left, b.bounds.top, b.bounds.right, b.bounds.bottom, b.polygon?.size ?: 0))
                    }
                }
            }
            s.shot(File(out, "01-pagina-inteira.png"))

            // 1) Toque no quadro 1 -> PanelFocus(0, 0)
            val base = s.ui { r.pageBaseRects[0]!! }
            val p0 = layout!!.panels[0].bounds
            s.click(base.left + p0.centerX * base.width, base.top + p0.centerY * base.height)
            Thread.sleep(420)
            s.settle(18, 30)
            checkComic("Toque no quadro 1 entra em PanelFocus(0, 0)", s.ui { r.focus == ReaderFocusState.PanelFocus(0, 0) }, "focus=${r.focus}, cam=${r.currentCamera}")
            s.shot(File(out, "02-quadro-1-foco.png"))

            // 1b) Zoom por pinça e arraste dentro do quadro em foco
            val mid = Offset(s.w / 2f, s.h / 2f)
            s.pinch(mid, 240f, 480f, Offset.Zero)
            s.settle(10, 30)
            val zAfterPinch = s.ui { r.panelZoom }
            checkComic("Pinça dentro do quadro amplia (panelZoom > 1.5)", zAfterPinch > 1.5f, "panelZoom=$zAfterPinch")
            s.drag(mid + Offset(120f, 0f), mid - Offset(120f, 0f), touch = true)
            s.settle(8, 30)
            val panAfterDrag = s.ui { r.panelPan }
            checkComic("Com zoom no quadro, arrastar move sem trocar de quadro", s.ui { r.focus == ReaderFocusState.PanelFocus(0, 0) } && panAfterDrag.x < -20f, "focus=${r.focus}, pan=$panAfterDrag")
            s.shot(File(out, "02b-quadro-1-zoom.png"))
            s.ui { r.resetPanelZoom() }
            s.settle(10, 30)
            checkComic("Reset de zoom volta panelZoom para 1.0", s.ui { r.panelZoom == 1f }, "panelZoom=${r.panelZoom}")

            // 2) Toque no balão dentro do quadro 1 -> BalloonOverlay com returnState = PanelFocus(0, 0)
            val b0 = layout.panels[0].balloons.firstOrNull()
            checkComic("Quadro 1 possui balão detectado", b0 != null, "balloons=${layout.panels[0].balloons.size}")
            if (b0 != null) {
                val bScreen = s.ui {
                    ComicCameraMath.normalizedToScreen(b0.bounds, base, s.w.toFloat(), s.h.toFloat(), r.currentCamera)
                }
                s.click(bScreen.centerX, bScreen.centerY)
                repeat(20) { Thread.sleep(30); s.settle(1, 20) }
                val f = s.ui { r.focus }
                checkComic("Toque no balão abre BalloonOverlay a partir do quadro", f is ReaderFocusState.BalloonOverlay && f.returnState == ReaderFocusState.PanelFocus(0, 0), "focus=$f, crop=${r.balloonCropSize}")
                checkComic("Recorte HD do balão carregado", s.ui { r.balloonImage != null }, "cropSize=${r.balloonCropSize}")
                s.shot(File(out, "03-balao-no-quadro.png"))

                // Tocar fora (topo abaixo da barra / canto inferior) fecha o balão e volta ao quadro
                s.click(80f, s.h * 0.85f)
                s.settle(12, 30)
                checkComic("Toque fora fecha BalloonOverlay e volta ao PanelFocus", s.ui { r.focus == ReaderFocusState.PanelFocus(0, 0) }, "focus=${r.focus}")
            }

            // 3) Avança sequencialmente 1 -> 2 -> 3
            s.click(s.w * 0.90f, s.h * 0.50f)
            Thread.sleep(260)
            s.settle(16, 30)
            checkComic("Toque na lateral direita avança para quadro 2", s.ui { r.focus == ReaderFocusState.PanelFocus(0, 1) }, "focus=${r.focus}")
            s.click(s.w * 0.90f, s.h * 0.50f)
            Thread.sleep(260)
            s.settle(16, 30)
            checkComic("Toque na lateral direita avança para quadro 3", s.ui { r.focus == ReaderFocusState.PanelFocus(0, 2) }, "focus=${r.focus}")
            s.shot(File(out, "04-quadro-3-foco.png"))

            // 4) Toque no centro (fora de balão: parte inferior do quadro 3) recolhe de volta para FullPage
            val p2 = layout.panels[2].bounds
            val belowBalloonScreen = s.ui {
                ComicCameraMath.normalizedToScreen(
                    app.ninive.core.comic.NormalizedRect(p2.centerX - 0.02f, p2.bottom - 0.08f, p2.centerX + 0.02f, p2.bottom - 0.04f),
                    base, s.w.toFloat(), s.h.toFloat(), r.currentCamera,
                )
            }
            s.click(belowBalloonScreen.centerX, belowBalloonScreen.centerY)
            Thread.sleep(260)
            s.settle(16, 30)
            checkComic("Toque no centro (fora do balão) recolhe para FullPage", s.ui { r.focus == ReaderFocusState.FullPage }, "focus=${r.focus}")
            checkComic("Barra superior (menu) volta visível ao sair do quadro", s.ui { r.bars }, "bars=${r.bars}")

            // 4b) Mesmo se ocultar as barras na página inteira, tocar fora da página (área cinza acima) traz o menu de volta
            s.ui { r.bars = false }
            s.settle(6, 30)
            s.click(s.w * 0.50f, s.h * 0.12f)
            s.settle(8, 30)
            checkComic("Tocar na área vazia acima da página reexibe a barra de menu", s.ui { r.bars }, "bars=${r.bars}")

            // 5) Modo Lupa de balões em tela cheia (diretamente de FullPage)
            s.ui { r.setComicFocusMode(ComicFocusMode.BALLOON) }
            s.settle(6, 30)
            if (b0 != null) {
                s.click(base.left + b0.bounds.centerX * base.width, base.top + b0.bounds.centerY * base.height)
                Thread.sleep(420)
                repeat(16) { Thread.sleep(25); s.settle(1, 20) }
                val f = s.ui { r.focus }
                checkComic("Modo Lupa: toque no balão em tela cheia abre BalloonOverlay(FullPage)", f is ReaderFocusState.BalloonOverlay && f.returnState == ReaderFocusState.FullPage, "focus=$f")
                s.shot(File(out, "05-balao-tela-cheia.png"))
                s.ui { r.onBack() }
                s.settle(10, 30)
                checkComic("Voltar fecha BalloonOverlay para FullPage", s.ui { r.focus == ReaderFocusState.FullPage }, "focus=${r.focus}")
            }
            s.ui { s.app.closeReader() }
        }
    } catch (e: Throwable) {
        e.printStackTrace()
        code = 1
    }
    println(if (comicFailures == 0 && code == 0) "COMIC GESTOS: tudo certo" else "COMIC GESTOS: $comicFailures falha(s)")
    exitProcess(if (comicFailures > 0) 1 else code)
}
