package app.ninive.core.comic

import app.ninive.core.PagePixels
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

class ComicLayoutTest {

    @Test
    fun letterboxTransformPreservesAspectAndUnmapsAccurately() {
        // Página vertical típica de HQ (2:3 -> 1000x1500) em entrada 640x640.
        val tf = LetterboxTransform.compute(1000, 1500, 640)
        assertEquals(640f / 1500f, tf.scale, 1e-4f)
        assertTrue(tf.padX > 100f, "padX esperado > 100, obteve ${tf.padX}")
        assertEquals(0f, tf.padY, 0.5f)

        // Um quadro em [0.10..0.90] x [0.20..0.80] no espaço original -> projeta para letterbox e volta.
        val cx = tf.padX + 0.50f * 1000f * tf.scale
        val cy = tf.padY + 0.50f * 1500f * tf.scale
        val w = 0.80f * 1000f * tf.scale
        val h = 0.60f * 1500f * tf.scale
        val back = tf.unmapToNormalizedRect(cx, cy, w, h)
        assertEquals(0.10f, back.left, 0.005f)
        assertEquals(0.20f, back.top, 0.005f)
        assertEquals(0.90f, back.right, 0.005f)
        assertEquals(0.80f, back.bottom, 0.005f)

        // Confere preenchimento cinza neutro RGB(114, 114, 114) nas barras laterais e normalização 0..1 no conteúdo.
        val redPx = PagePixels(100, 200, IntArray(100 * 200) { 0xFFFF0000.toInt() })
        val (nchw, tf2) = LetterboxTransform.preprocessToNchw(redPx, 64)
        assertEquals(3 * 64 * 64, nchw.size)
        // Canto esquerdo (barra de letterbox): cinza 114/255 nos 3 canais.
        assertEquals(114f / 255f, nchw[0], 0.01f)
        assertEquals(114f / 255f, nchw[64 * 64], 0.01f)
        assertEquals(114f / 255f, nchw[2 * 64 * 64], 0.01f)
        // Centro (conteúdo vermelho puro): R=1, G=0, B=0.
        val mid = 32 * 64 + 32
        assertEquals(1f, nchw[mid], 0.02f)
        assertEquals(0f, nchw[64 * 64 + mid], 0.02f)
        assertEquals(0f, nchw[2 * 64 * 64 + mid], 0.02f)
        assertEquals(16f, tf2.padX, 0.5f)
    }

    @Test
    fun yoloPostProcessorAppliesNmsAssociatesBalloonsAndSortsReadingOrder() {
        val tf = LetterboxTransform.compute(1000, 1000, 640)
        val config = YoloConfig(inputSize = 640, panelClassId = 0, balloonClassId = 1)
        // Tensor sintético [1, 6, 7]: 4 quadros 2x2 + 1 duplicata do quadro 1 (deve cair no NMS) + 1 balão no quadro 2 + 1 balão avulso.
        val anchors = 7
        val channels = 6
        val data = FloatArray(channels * anchors)
        fun set(a: Int, cx: Float, cy: Float, w: Float, h: Float, pScore: Float, bScore: Float) {
            data[0 * anchors + a] = cx
            data[1 * anchors + a] = cy
            data[2 * anchors + a] = w
            data[3 * anchors + a] = h
            data[4 * anchors + a] = pScore
            data[5 * anchors + a] = bScore
        }
        // Quadro 2 (superior direito) inserido fora de ordem de propósito
        set(0, 470f, 170f, 270f, 270f, 0.91f, 0.02f)
        // Quadro 1 (superior esquerdo) + duplicata quase idêntica com confiança menor
        set(1, 170f, 170f, 270f, 270f, 0.95f, 0.01f)
        set(2, 175f, 172f, 268f, 268f, 0.72f, 0.01f)
        // Quadro 4 (inferior direito) e Quadro 3 (inferior esquerdo)
        set(3, 470f, 470f, 270f, 270f, 0.88f, 0.01f)
        set(4, 170f, 470f, 270f, 270f, 0.89f, 0.01f)
        // Balão dentro do quadro superior direito
        set(5, 480f, 110f, 160f, 90f, 0.02f, 0.86f)
        // Balão avulso na margem inferior (fora de todos os quadros)
        set(6, 320f, 625f, 120f, 26f, 0.01f, 0.79f)

        val output = OnnxTensorOutput(data, longArrayOf(1, channels.toLong(), anchors.toLong()))
        val dets = YoloPostProcessor.decode(output, tf, config)
        assertEquals(6, dets.size, "NMS deve remover a duplicata do quadro 1 e manter 4 quadros + 2 balões")

        val ltr = YoloPostProcessor.buildLayout(dets, "hash1", ReadingDirection.LEFT_TO_RIGHT, config, "onnx-test")
        assertEquals(4, ltr.panels.size)
        assertTrue(ltr.panels[0].bounds.centerX < 0.5f && ltr.panels[0].bounds.centerY < 0.5f)
        assertTrue(ltr.panels[1].bounds.centerX > 0.5f && ltr.panels[1].bounds.centerY < 0.5f)
        assertTrue(ltr.panels[2].bounds.centerX < 0.5f && ltr.panels[2].bounds.centerY > 0.5f)
        assertTrue(ltr.panels[3].bounds.centerX > 0.5f && ltr.panels[3].bounds.centerY > 0.5f)
        assertEquals(1, ltr.panels[1].balloons.size, "Balão deve estar vinculado ao quadro superior direito")
        assertEquals(ltr.panels[1].id, ltr.panels[1].balloons[0].panelId)
        assertEquals(1, ltr.standaloneBalloons.size, "Balão fora dos quadros deve ir para standaloneBalloons")

        // Modo Mangá (direita -> esquerda) inverte a ordem dentro de cada faixa horizontal.
        val rtl = YoloPostProcessor.buildLayout(dets, "hash1", ReadingDirection.RIGHT_TO_LEFT, config, "onnx-test")
        assertTrue(rtl.panels[0].bounds.centerX > 0.5f && rtl.panels[0].bounds.centerY < 0.5f)
        assertTrue(rtl.panels[1].bounds.centerX < 0.5f && rtl.panels[1].bounds.centerY < 0.5f)
        assertEquals(1, rtl.panels[0].balloons.size)
    }

    @Test
    fun onnxDetectorFallsBackToHeuristicWhenModelAbsentOrEmpty() = runBlocking {
        val strip = synthetic2x2ComicStrip()
        val missingRunner = object : OnnxSessionRunner {
            override val isModelAvailable = false
            override suspend fun run(inputNchw: FloatArray, inputSize: Int): OnnxTensorOutput? = error("não deve ser chamado")
            override fun close() {}
        }
        val detector = OnnxPageLayoutDetector(missingRunner)
        val layout = detector.detect(strip, "synthetic2x2", ReadingDirection.LEFT_TO_RIGHT)
        assertEquals(4, layout.panels.size, "Fallback heurístico deve detectar os 4 quadros")

        val emptyRunner = object : OnnxSessionRunner {
            override val isModelAvailable = true
            override suspend fun run(inputNchw: FloatArray, inputSize: Int) =
                OnnxTensorOutput(FloatArray(6 * 10), longArrayOf(1, 6, 10))
            override fun close() {}
        }
        val layout2 = OnnxPageLayoutDetector(emptyRunner).detect(strip, "synthetic2x2", ReadingDirection.LEFT_TO_RIGHT)
        assertEquals(4, layout2.panels.size, "ONNX vazio deve delegar automaticamente ao heurístico")
    }

    @Test
    fun heuristicDetects2x2PanelsAndSpeechBalloonsWithFooterIgnored() = runBlocking {
        val strip = synthetic2x2ComicStrip()
        val detector = HeuristicPageLayoutDetector()
        val layout = detector.detect(strip, "strip-hash", ReadingDirection.LEFT_TO_RIGHT)

        assertEquals(4, layout.panels.size, "Deve detectar exatamente os 4 quadros (ignorando assinatura no rodapé)")
        assertTrue(layout.hasGuidedPanels)
        // Ordem de leitura 1 -> 2 -> 3 -> 4
        assertTrue(layout.panels[0].bounds.centerX < 0.5f && layout.panels[0].bounds.centerY < 0.5f)
        assertTrue(layout.panels[1].bounds.centerX > 0.5f && layout.panels[1].bounds.centerY < 0.5f)
        assertTrue(layout.panels[2].bounds.centerX < 0.5f && layout.panels[2].bounds.centerY > 0.5f)
        assertTrue(layout.panels[3].bounds.centerX > 0.5f && layout.panels[3].bounds.centerY > 0.5f)

        val totalBalloons = layout.allBalloons().size
        assertEquals(4, totalBalloons, "Deve detectar 1 balão de fala em cada um dos 4 quadros")
        for (p in layout.panels) {
            assertEquals(1, p.balloons.size, "Quadro ${p.id} deve conter 1 balão")
            assertNotNull(p.balloons[0].polygon, "Balão deve possuir polígono de contorno aproximado")
        }
    }

    @Test
    fun heuristicHandlesDarkGuttersIrregularPanelsAndFullBleedCover() = runBlocking {
        val detector = HeuristicPageLayoutDetector()

        // 1. Calhas pretas (3 quadros empilhados)
        val darkImg = BufferedImage(600, 900, BufferedImage.TYPE_INT_ARGB)
        darkImg.createGraphics().apply {
            color = Color(14, 14, 18)
            fillRect(0, 0, 600, 900)
            color = Color(210, 175, 130); fillRect(30, 30, 540, 250)
            color = Color(130, 170, 210); fillRect(30, 320, 540, 250)
            color = Color(195, 130, 140); fillRect(30, 610, 540, 260)
            dispose()
        }
        val darkLayout = detector.detect(toPagePixels(darkImg), "dark", ReadingDirection.LEFT_TO_RIGHT)
        assertEquals(3, darkLayout.panels.size, "Deve detectar 3 quadros sobre calhas escuras")

        // 2. Quadros irregulares sem corte reto único (fallback por Componentes Conectados)
        val irregularImg = BufferedImage(600, 600, BufferedImage.TYPE_INT_ARGB)
        irregularImg.createGraphics().apply {
            color = Color.WHITE
            fillRect(0, 0, 600, 600)
            // Layout em cata-vento (pinwheel): nenhuma linha reta horizontal nem vertical atravessa sem cortar um quadro!
            color = Color(230, 160, 90); fillRect(24, 24, 340, 210)
            color = Color(90, 180, 220); fillRect(388, 24, 188, 340)
            color = Color(200, 110, 160); fillRect(24, 258, 188, 318)
            color = Color(120, 200, 130); fillRect(236, 388, 340, 188)
            dispose()
        }
        val irrLayout = detector.detect(toPagePixels(irregularImg), "irr", ReadingDirection.LEFT_TO_RIGHT)
        assertEquals(4, irrLayout.panels.size, "Fallback por componentes conectados deve achar os 4 quadros em cata-vento")

        // 3. Capa full-bleed (sem calhas): não deve fatiar a capa em quadros falsos
        val coverImg = BufferedImage(600, 900, BufferedImage.TYPE_INT_ARGB)
        coverImg.createGraphics().apply {
            color = Color(45, 70, 130); fillRect(0, 0, 600, 900)
            color = Color(220, 180, 70); fillOval(120, 180, 360, 420)
            dispose()
        }
        val coverLayout = detector.detect(toPagePixels(coverImg), "cover", ReadingDirection.LEFT_TO_RIGHT)
        assertFalse(coverLayout.hasGuidedPanels, "Capa full-bleed não deve ativar múltiplos quadros")
    }

    @Test
    fun cameraMathHitTestingAndDiskCacheWorkCorrectly() {
        val imageRect = ScreenRect(50f, 100f, 1050f, 1100f)
        val panel = NormalizedRect(0.05f, 0.05f, 0.49f, 0.49f)
        val cam = ComicCameraMath.computePanelCamera(panel, imageRect, viewportW = 1100f, viewportH = 1200f, margin = 0.92f)
        assertTrue(cam.scale > 1.8f, "Escala deve ampliar o quadro 2x2")

        // O centro do quadro deve ser projetado exatamente no centro da viewport.
        val projected = ComicCameraMath.normalizedToScreen(panel, imageRect, 1100f, 1200f, cam)
        assertEquals(550f, projected.centerX, 1.5f)
        assertEquals(600f, projected.centerY, 1.5f)

        // Inversa exata: screenToNormalized(projected.center) devolve panel.center.
        val back = ComicCameraMath.screenToNormalized(projected.centerX, projected.centerY, imageRect, 1100f, 1200f, cam)
        assertNotNull(back)
        assertTrue(abs(back.first - panel.centerX) < 0.002f)
        assertTrue(abs(back.second - panel.centerY) < 0.002f)

        // Zoom extra dentro do quadro (2.4x + arraste): screenToNormalized e normalizedToScreen continuam inversas exatas.
        val zoomedCam = ComicCameraMath.applyPanelExtraZoom(cam, extraZoom = 2.4f, panX = 120f, panY = -80f, viewportH = 1200f, topInset = 64f, bottomInset = 78f)
        assertEquals(cam.scale * 2.4f, zoomedCam.scale, 1e-3f)
        val balloonRect = NormalizedRect(0.10f, 0.08f, 0.38f, 0.24f)
        val balloonOnScreen = ComicCameraMath.normalizedToScreen(balloonRect, imageRect, 1100f, 1200f, zoomedCam)
        val backZoomed = ComicCameraMath.screenToNormalized(balloonOnScreen.centerX, balloonOnScreen.centerY, imageRect, 1100f, 1200f, zoomedCam)
        assertNotNull(backZoomed)
        assertTrue(abs(backZoomed.first - balloonRect.centerX) < 0.002f)
        assertTrue(abs(backZoomed.second - balloonRect.centerY) < 0.002f)
        val (clampedX, clampedY) = ComicCameraMath.clampPanelPan(panel, imageRect, cam, 2.4f, 50_000f, -50_000f, 1100f, 1200f, 64f, 78f)
        assertTrue(clampedX > 0f && clampedX < 50_000f)
        assertTrue(clampedY < 0f && clampedY > -50_000f)

        // Recorte HD do balão inclui margem de 4% e respeita os limites da imagem.
        val crop = ComicCameraMath.computeBalloonCropPixels(NormalizedRect(0.01f, 0.01f, 0.40f, 0.25f), 2000, 3000, 0.04f)
        assertEquals(0, crop.x)
        assertTrue(crop.width > (0.39f * 2000).toInt())

        // Zonas de toque no modo PanelFocus (ocidental vs mangá).
        assertEquals(PanelTapZone.PREV, ComicCameraMath.classifyPanelTapZone(100f, 1000f, rightToLeft = false))
        assertEquals(PanelTapZone.NEXT, ComicCameraMath.classifyPanelTapZone(100f, 1000f, rightToLeft = true))
        assertEquals(PanelTapZone.CENTER, ComicCameraMath.classifyPanelTapZone(500f, 1000f, rightToLeft = false))

        // Persistência JSON em disco via PageLayoutCache.
        val tmpDir = Files.createTempDirectory("ninive-layout-cache").toFile()
        try {
            val cache = PageLayoutCache(tmpDir)
            val saved = PageLayout(
                pageHash = "abc123",
                panels = listOf(PanelRegion("p1", panel, 0, listOf(BalloonRegion("p1_b1", "p1", NormalizedRect(0.1f, 0.1f, 0.4f, 0.25f), listOf(0.1f to 0.1f, 0.4f to 0.25f), 0)))),
                standaloneBalloons = emptyList(),
                detectorTag = "heuristic-v1",
            )
            assertNull(cache.get("abc123", ReadingDirection.LEFT_TO_RIGHT, "heuristic-v1"))
            cache.put(saved, ReadingDirection.LEFT_TO_RIGHT)
            val loaded = cache.get("abc123", ReadingDirection.LEFT_TO_RIGHT, "heuristic-v1")
            assertEquals(saved, loaded)
            assertNull(cache.get("abc123", ReadingDirection.RIGHT_TO_LEFT, "heuristic-v1"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    private fun synthetic2x2ComicStrip(): PagePixels {
        val img = BufferedImage(800, 840, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color.WHITE
        g.fillRect(0, 0, 800, 840)

        val panels = listOf(
            Triple(intArrayOf(40, 40, 344, 344), Color(252, 200, 118), listOf("HOJE VAMOS", "TESTAR A SUA", "PERCEPÇÃO.")),
            Triple(intArrayOf(416, 40, 344, 344), Color(245, 112, 134), listOf("ESSA É UMA", "OBRA DO", "BASQUIAT.")),
            Triple(intArrayOf(40, 416, 344, 344), Color(138, 66, 26), listOf("O QUE VOCÊ", "PODE FALAR", "SOBRE ELA?")),
            Triple(intArrayOf(416, 416, 344, 344), Color(32, 30, 36), listOf("NÃO SEI,", "DOUTOR,", "ESTOU PERDIDO.")),
        )
        for ((r, bg, lines) in panels) {
            g.color = bg
            g.fillRect(r[0], r[1], r[2], r[3])
            // Moldura preta fechada ao redor do quadro
            g.color = Color.BLACK
            g.stroke = java.awt.BasicStroke(5f)
            g.drawRect(r[0], r[1], r[2], r[3])
            // Balão branco com contorno preto e letras escuras
            val bx = r[0] + 45
            val by = r[1] + 22
            val bw = 250
            val bh = 165
            g.color = Color.WHITE
            g.fillOval(bx, by, bw, bh)
            g.color = Color.BLACK
            g.stroke = java.awt.BasicStroke(3f)
            g.drawOval(bx, by, bw, bh)
            g.font = Font(Font.SANS_SERIF, Font.BOLD, 20)
            lines.forEachIndexed { i, line ->
                g.drawString(line, bx + 38, by + 56 + i * 32)
            }
        }
        // Assinatura no rodapé branco (como @DAIANDRESON / DRA DRA)
        g.color = Color.BLACK
        g.font = Font(Font.SANS_SERIF, Font.BOLD, 18)
        g.drawString("@ARTISTA", 42, 816)
        g.drawString("TIRINHA", 660, 816)
        g.dispose()
        return toPagePixels(img)
    }

    private fun toPagePixels(img: BufferedImage): PagePixels =
        PagePixels(img.width, img.height, img.getRGB(0, 0, img.width, img.height, null, 0, img.width))

    @Test
    fun auditRealComicArchiveWhenProvided() = runBlocking {
        val cbzPath = System.getProperty("ninive.auditCbz")
        assumeTrue("sem -Pninive.auditCbz", !cbzPath.isNullOrBlank() && File(cbzPath).isFile)
        val outDir = File(System.getProperty("ninive.auditOut") ?: "build/audit").apply { mkdirs() }
        val detector = HeuristicPageLayoutDetector()
        val codec = app.ninive.core.SamplesTest.AwtCodec
        val work = Files.createTempDirectory("audit-cbz").toFile()
        try {
            app.ninive.core.docs.ComicDoc(File(cbzPath), codec, work).use { doc ->
                println("=== AUDIT CBZ: ${File(cbzPath).name} (${doc.pageCount} páginas) ===")
                var totalPanels = 0
                var totalBalloons = 0
                var guidedPages = 0
                for (p in 0 until doc.pageCount) {
                    val orig = doc.pageSize(p)
                    val decoded = doc.decodeForLayout(p, 900) ?: continue
                    val t0 = System.nanoTime()
                    val layout = detector.detect(decoded.first, decoded.second, ReadingDirection.LEFT_TO_RIGHT)
                    val ms = (System.nanoTime() - t0) / 1_000_000
                    totalPanels += layout.panels.size
                    totalBalloons += layout.allBalloons().size
                    if (layout.hasGuidedPanels) guidedPages++
                    val ratio = orig.width / orig.height
                    println("P%02d (%dx%d r=%.2f) -> %2d quadros, %2d balões, guided=%-5s (%3d ms) | %s".format(
                        p + 1, orig.width.toInt(), orig.height.toInt(), ratio,
                        layout.panels.size, layout.allBalloons().size, layout.hasGuidedPanels, ms,
                        layout.panels.joinToString(" ") { b -> "[%.2f,%.2f-%.2f,%.2f]".format(b.bounds.left, b.bounds.top, b.bounds.right, b.bounds.bottom) },
                    ))
                    // Salva miniatura anotada (verde=quadros, ciano=balões) para inspeção visual.
                    val px = decoded.first
                    val im = BufferedImage(px.width, px.height, BufferedImage.TYPE_INT_RGB)
                    im.setRGB(0, 0, px.width, px.height, px.argb, 0, px.width)
                    val g = im.createGraphics()
                    g.stroke = BasicStroke(3f)
                    g.font = Font(Font.SANS_SERIF, Font.BOLD, 24)
                    layout.panels.forEachIndexed { idx, panel ->
                        val b = panel.bounds
                        val x = (b.left * px.width).toInt()
                        val y = (b.top * px.height).toInt()
                        val w = (b.width * px.width).toInt()
                        val h = (b.height * px.height).toInt()
                        g.color = Color(0, 220, 80)
                        g.drawRect(x, y, w, h)
                        g.color = Color(0, 140, 40)
                        g.fillRect(x, y, 34, 28)
                        g.color = Color.WHITE
                        g.drawString("${idx + 1}", x + 8, y + 22)
                    }
                    g.stroke = BasicStroke(2.5f)
                    for (bl in layout.allBalloons()) {
                        val b = bl.bounds
                        g.color = Color(0, 210, 255)
                        g.drawRect((b.left * px.width).toInt(), (b.top * px.height).toInt(), (b.width * px.width).toInt(), (b.height * px.height).toInt())
                    }
                    g.dispose()
                    ImageIO.write(im, "jpg", File(outDir, "p%02d.jpg".format(p + 1)))
                }
                println("=== TOTAL: $guidedPages/${doc.pageCount} páginas guiadas, $totalPanels quadros, $totalBalloons balões ===")
            }
        } finally {
            work.deleteRecursively()
        }
    }
}
