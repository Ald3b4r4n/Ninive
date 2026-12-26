package app.ninive.core.comic

import app.ninive.core.PagePixels
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Estratégia 1 (Offline / Clássica v2):
 * - Avalia múltiplas hipóteses de calha (branca pura, preta pura e cor dominante de borda),
 *   resistindo a páginas full-bleed onde a arte encosta nas 4 margens.
 * - Projeção recursiva X/Y tolerante a pontes (balões ou personagens cruzando até ~30% da calha)
 *   com verificação de contraste nas bordas adjacentes dos quadros.
 * - Extração de quadros internos/encaixados (inset) e fallback por Componentes Conectados.
 * - Divisão automática de páginas duplas splash (landscape) em metade esquerda/direita.
 * - Detector de balões e caixas de legenda (brancos, creme, pêssego, amarelos, azuis claros)
 *   delimitado por contorno escuro + coerência de cor + variância uniforme + glifos enclausurados.
 */
class HeuristicPageLayoutDetector : PageLayoutDetector {
    override val tag: String = "heuristic-v2"

    override suspend fun detect(
        pixels: PagePixels,
        pageHash: String,
        direction: ReadingDirection,
    ): PageLayout = detectSync(pixels, pageHash, direction)

    fun detectSync(
        pixels: PagePixels,
        pageHash: String,
        direction: ReadingDirection = ReadingDirection.LEFT_TO_RIGHT,
    ): PageLayout {
        val work = downsampleIfNeeded(pixels, MAX_WORK_DIM)
        val w = work.width
        val h = work.height
        if (w < 16 || h < 16) {
            return PageLayout(pageHash, listOf(PanelRegion("p1", NormalizedRect(0f, 0f, 1f, 1f), 0)), emptyList(), tag)
        }

        val n = w * h
        val gray = IntArray(n)
        val chroma = IntArray(n)
        val argb = work.argb
        for (i in 0 until n) {
            val c = argb[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            gray[i] = (77 * r + 150 * g + 29 * b) ushr 8
            chroma[i] = maxOf(r, g, b) - minOf(r, g, b)
        }

        // 1. Detecta quadros testando calha branca, calha preta e cor dominante da borda.
        val panelBoxes = detectBestPanels(w, h, gray, chroma)
        val normPanels = when {
            panelBoxes.size >= 2 -> panelBoxes.map { it.toNormalized(w, h) }
            w.toFloat() / h > 1.15f -> {
                // Página dupla splash (landscape) sem calha: divide em esquerda e direita para facilitar leitura no celular.
                listOf(NormalizedRect(0f, 0f, 0.50f, 1f), NormalizedRect(0.50f, 0f, 1f, 1f))
            }
            panelBoxes.size == 1 -> listOf(panelBoxes[0].toNormalized(w, h))
            else -> listOf(NormalizedRect(0f, 0f, 1f, 1f))
        }

        // 2. Detecta balões e caixas de legenda na página inteira (evitando perder balões que cruzam a borda do quadro).
        val edge = computeGradient(w, h, gray)
        val balloons = detectBalloons(w, h, argb, gray, chroma, edge, requireDarkBorder = false)

        return ReadingOrderSorter.assembleLayout(
            pageHash = pageHash,
            rawPanels = normPanels,
            rawBalloons = balloons,
            direction = direction,
            detectorTag = tag,
        )
    }

    override suspend fun detectBalloonsInPanel(
        panelPixels: PagePixels,
        panelBounds: NormalizedRect,
    ): List<Pair<NormalizedRect, List<Pair<Float, Float>>?>> {
        val local = detectStrictBalloons(panelPixels)
        return local.map { (r, poly) ->
            mapLocalToPage(r, panelBounds) to poly?.map { (x, y) ->
                (panelBounds.left + x * panelBounds.width).coerceIn(0f, 1f) to
                    (panelBounds.top + y * panelBounds.height).coerceIn(0f, 1f)
            }
        }
    }

    /**
     * Detecta balões e caixas de legenda (inclusive pêssego/creme/amarelos com contorno preto) com exigência
     * de borda escura ao redor para evitar falsos positivos ao complementar o modelo ONNX.
     */
    fun detectStrictBalloons(pixels: PagePixels): List<Pair<NormalizedRect, List<Pair<Float, Float>>?>> {
        val work = downsampleIfNeeded(pixels, MAX_WORK_DIM)
        val w = work.width
        val h = work.height
        if (w < 24 || h < 24) return emptyList()
        val n = w * h
        val gray = IntArray(n)
        val chroma = IntArray(n)
        val argb = work.argb
        for (i in 0 until n) {
            val c = argb[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            gray[i] = (77 * r + 150 * g + 29 * b) ushr 8
            chroma[i] = maxOf(r, g, b) - minOf(r, g, b)
        }
        val edge = computeGradient(w, h, gray)
        return detectBalloons(w, h, argb, gray, chroma, edge, requireDarkBorder = true)
    }

    private fun mapLocalToPage(local: NormalizedRect, panel: NormalizedRect): NormalizedRect = NormalizedRect(
        left = panel.left + local.left * panel.width,
        top = panel.top + local.top * panel.height,
        right = panel.left + local.right * panel.width,
        bottom = panel.top + local.bottom * panel.height,
    ).clamped()

    private data class IntBox(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
        val width: Int get() = (x1 - x0).coerceAtLeast(0)
        val height: Int get() = (y1 - y0).coerceAtLeast(0)
        val area: Int get() = width * height
        fun toNormalized(w: Int, h: Int) = NormalizedRect(
            left = (x0.toFloat() / w).coerceIn(0f, 1f),
            top = (y0.toFloat() / h).coerceIn(0f, 1f),
            right = (x1.toFloat() / w).coerceIn(0f, 1f),
            bottom = (y1.toFloat() / h).coerceIn(0f, 1f),
        )
    }

    private fun downsampleIfNeeded(src: PagePixels, maxDim: Int): PagePixels {
        val m = max(src.width, src.height)
        if (m <= maxDim) return src
        val scale = maxDim.toFloat() / m
        val w = (src.width * scale).roundToInt().coerceAtLeast(16)
        val h = (src.height * scale).roundToInt().coerceAtLeast(16)
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val sy = min(src.height - 1, (y * src.height) / h)
            val sRow = sy * src.width
            val dRow = y * w
            for (x in 0 until w) {
                val sx = min(src.width - 1, (x * src.width) / w)
                out[dRow + x] = src.argb[sRow + sx]
            }
        }
        return PagePixels(w, h, out)
    }

    private fun computeGradient(w: Int, h: Int, gray: IntArray): IntArray {
        val edge = IntArray(w * h)
        for (y in 1 until (h - 1)) {
            val row = y * w
            for (x in 1 until (w - 1)) {
                val i = row + x
                edge[i] = abs(gray[i + 1] - gray[i - 1]) + abs(gray[i + w] - gray[i - w])
            }
        }
        return edge
    }

    private fun buildWhiteGutterMask(gray: IntArray, chroma: IntArray): BooleanArray =
        BooleanArray(gray.size) { i -> gray[i] >= 224 && chroma[i] <= 30 }

    private fun buildBlackGutterMask(gray: IntArray, chroma: IntArray): BooleanArray =
        BooleanArray(gray.size) { i -> gray[i] <= 30 && chroma[i] <= 30 }

    private fun buildBorderGutterMask(w: Int, h: Int, gray: IntArray, chroma: IntArray): Pair<BooleanArray, Int>? {
        val bins = IntArray(16)
        val borderX = max(2, (w * 0.03f).toInt())
        val borderY = max(2, (h * 0.03f).toInt())
        var total = 0
        var neutral = 0
        fun sample(idx: Int) {
            total++
            if (chroma[idx] <= 46) {
                neutral++
                bins[(gray[idx] ushr 4).coerceIn(0, 15)]++
            }
        }
        for (y in 0 until h) {
            val row = y * w
            if (y < borderY || y >= h - borderY) {
                for (x in 0 until w) sample(row + x)
            } else {
                for (x in 0 until borderX) sample(row + x)
                for (x in (w - borderX) until w) sample(row + x)
            }
        }
        if (neutral < total * 0.25f) return null
        val domBin = bins.indices.maxByOrNull { bins[it] } ?: return null
        val bgLuma = domBin * 16 + 8
        val mask = BooleanArray(w * h)
        when {
            bgLuma >= 192 -> {
                val thresh = max(178, bgLuma - 36)
                for (i in mask.indices) mask[i] = gray[i] >= thresh && chroma[i] <= 42
            }
            bgLuma <= 56 -> {
                val thresh = min(66, bgLuma + 36)
                for (i in mask.indices) mask[i] = gray[i] <= thresh && chroma[i] <= 42
            }
            else -> {
                for (i in mask.indices) mask[i] = abs(gray[i] - bgLuma) <= 26 && chroma[i] <= 42
            }
        }
        return mask to bgLuma
    }

    /**
     * Tenta primeiro a cor real da borda da página; se a página for full-bleed (bordas coloridas sem calha)
     * e retornar < 2 quadros, testa calha branca pura e preta pura como fallback.
     */
    private fun detectBestPanels(w: Int, h: Int, gray: IntArray, chroma: IntArray): List<IntBox> {
        val pageArea = (w * h).toFloat()

        fun tryMask(mask: BooleanArray): List<IntBox> {
            var maskPx = 0
            for (v in mask) if (v) maskPx++
            val maskFrac = maskPx / pageArea
            if (maskFrac < 0.008f || maskFrac > 0.92f) return emptyList()
            return detectPanelsForMask(w, h, mask)
        }

        val border = buildBorderGutterMask(w, h, gray, chroma)
        val borderResult = border?.let { tryMask(it.first) }.orEmpty()
        if (borderResult.size in 2..16 && unionCoverage(borderResult, w, h) >= 0.35f) {
            return borderResult
        }

        val fallbacks = listOf(buildWhiteGutterMask(gray, chroma), buildBlackGutterMask(gray, chroma))
        var best = borderResult
        var bestScore = if (best.size in 2..16) unionCoverage(best, w, h) else -1f
        for (mask in fallbacks) {
            val found = tryMask(mask)
            if (found.size in 2..14) {
                val cov = unionCoverage(found, w, h)
                if (cov >= 0.40f && cov > bestScore) {
                    bestScore = cov
                    best = found
                }
            }
        }
        return best
    }

    private fun unionCoverage(boxes: List<IntBox>, w: Int, h: Int): Float {
        // Amostragem em grade 40x40 para estimar cobertura sem contar áreas sobrepostas duas vezes.
        var hit = 0
        val steps = 40
        for (gy in 0 until steps) {
            val y = (gy + 0.5f) * h / steps
            for (gx in 0 until steps) {
                val x = (gx + 0.5f) * w / steps
                if (boxes.any { x >= it.x0 && x < it.x1 && y >= it.y0 && y < it.y1 }) hit++
            }
        }
        return hit.toFloat() / (steps * steps)
    }

    private fun detectPanelsForMask(w: Int, h: Int, bg: BooleanArray): List<IntBox> {
        val pageArea = w * h
        val minW = (w * 0.10f).toInt().coerceAtLeast(16)
        val minH = (h * 0.08f).toInt().coerceAtLeast(14)
        val minArea = (pageArea * 0.035f).toInt()

        val root = trimBox(IntBox(0, 0, w, h), w, bg) ?: return emptyList()
        val xyPanels = ArrayList<IntBox>()
        xyCut(root, w, h, bg, depth = 0, out = xyPanels)
        val validXy = xyPanels.filter { b ->
            b.width >= minW && b.height >= minH && b.area >= minArea && nonBgFraction(b, w, bg) >= 0.05f
        }

        // Extrai também quadros encaixados (inset) separados por calha dentro de qualquer quadro grande (ex.: splash + inset).
        val withInsets = ArrayList<IntBox>()
        for (p in validXy) {
            if (p.area >= pageArea * 0.35f) {
                val sub = extractConnectedSubPanels(p, w, bg, minW, minH, minArea)
                if (sub.size >= 2) {
                    withInsets += sub
                } else {
                    withInsets += p
                }
            } else {
                withInsets += p
            }
        }
        val refined = deduplicatePanels(withInsets)
        if (refined.size in 2..16 && unionCoverage(refined, w, h) >= 0.35f) {
            return refined
        }

        // Fallback global por Componentes Conectados (layout em cata-vento / irregular / diagonal).
        val ccPanels = extractConnectedSubPanels(IntBox(0, 0, w, h), w, bg, minW, minH, minArea)
        if (ccPanels.size in 2..16 && unionCoverage(ccPanels, w, h) >= 0.35f) {
            return ccPanels
        }

        // Moldura externa fina ao redor da página inteira: encolhe 2.5% e tenta XY-Cut novamente.
        if (root.width > w * 0.88f && root.height > h * 0.88f) {
            val insetX = max(4, (w * 0.025f).toInt())
            val insetY = max(4, (h * 0.025f).toInt())
            val inner = trimBox(IntBox(root.x0 + insetX, root.y0 + insetY, root.x1 - insetX, root.y1 - insetY), w, bg)
            if (inner != null && inner.width > minW * 2 && inner.height > minH * 2) {
                val innerXy = ArrayList<IntBox>()
                xyCut(inner, w, h, bg, depth = 0, out = innerXy)
                val validInner = innerXy.filter { b ->
                    b.width >= minW && b.height >= minH && b.area >= minArea && nonBgFraction(b, w, bg) >= 0.05f
                }
                if (validInner.size in 2..16) return validInner
            }
        }

        return if (refined.isNotEmpty()) refined else listOf(root)
    }

    private fun trimBox(box: IntBox, w: Int, bg: BooleanArray): IntBox? {
        var x0 = box.x0
        var y0 = box.y0
        var x1 = box.x1
        var y1 = box.y1
        if (x1 - x0 <= 2 || y1 - y0 <= 2) return null

        while (y0 < y1 && rowBgFraction(y0, x0, x1, w, bg) >= 0.955f) y0++
        while (y1 > y0 && rowBgFraction(y1 - 1, x0, x1, w, bg) >= 0.955f) y1--
        if (y1 - y0 <= 2) return null
        while (x0 < x1 && colBgFraction(x0, y0, y1, w, bg) >= 0.955f) x0++
        while (x1 > x0 && colBgFraction(x1 - 1, y0, y1, w, bg) >= 0.955f) x1--
        return if (x1 - x0 > 2 && y1 - y0 > 2) IntBox(x0, y0, x1, y1) else null
    }

    private data class GutterBand(val start: Int, val end: Int, val quality: Float, val clean: Boolean)

    private fun xyCut(box: IntBox, w: Int, h: Int, bg: BooleanArray, depth: Int, out: MutableList<IntBox>) {
        val trimmed = trimBox(box, w, bg) ?: return
        val minW = (w * 0.10f).toInt().coerceAtLeast(14)
        val minH = (h * 0.07f).toInt().coerceAtLeast(12)
        if (depth >= 6 || trimmed.width < minW || trimmed.height < minH) {
            out += trimmed
            return
        }

        val minGutter = max(2, (min(w, h) * 0.004f).toInt())
        val maxGutter = max(10, (min(w, h) * 0.08f).toInt())
        val hBands = findHorizontalGutters(trimmed, w, bg, minGutter, maxGutter)
        val vBands = findVerticalGutters(trimmed, w, bg, minGutter, maxGutter)

        if (hBands.isEmpty() && vBands.isEmpty()) {
            out += trimmed
            return
        }

        val hClean = hBands.any { it.clean }
        val vClean = vBands.any { it.clean }
        val hBest = hBands.maxOfOrNull { it.quality } ?: 0f
        val vBest = vBands.maxOfOrNull { it.quality } ?: 0f

        val splitHorizontal = when {
            hBands.isEmpty() -> false
            vBands.isEmpty() -> true
            hClean != vClean -> hClean
            else -> hBest >= vBest - 0.02f
        }

        if (splitHorizontal) {
            val chosen = if (hClean) hBands.filter { it.clean } else hBands
            var cur = trimmed.y0
            for (b in chosen) {
                if (b.start > cur) xyCut(IntBox(trimmed.x0, cur, trimmed.x1, b.start), w, h, bg, depth + 1, out)
                cur = b.end
            }
            if (trimmed.y1 > cur) xyCut(IntBox(trimmed.x0, cur, trimmed.x1, trimmed.y1), w, h, bg, depth + 1, out)
        } else {
            val chosen = if (vClean) vBands.filter { it.clean } else vBands
            var cur = trimmed.x0
            for (b in chosen) {
                if (b.start > cur) xyCut(IntBox(cur, trimmed.y0, b.start, trimmed.y1), w, h, bg, depth + 1, out)
                cur = b.end
            }
            if (trimmed.x1 > cur) xyCut(IntBox(cur, trimmed.y0, trimmed.x1, trimmed.y1), w, h, bg, depth + 1, out)
        }
    }

    /**
     * Localiza faixas horizontais de calha:
     * - Calha limpa: >= 93% de fundo e pontas livres (não corta moldura fechada de quadrinho em branco).
     * - Calha com ponte (balão/personagem cruzando até ~30%): >= 68% de fundo, maior trecho contínuo >= 45%,
     *   e bordas sólidas de quadros imediatamente acima e abaixo.
     */
    private fun findHorizontalGutters(box: IntBox, w: Int, bg: BooleanArray, minGutter: Int, maxGutter: Int): List<GutterBand> {
        val margin = max(minGutter * 2, (box.height * 0.05f).toInt())
        if (box.height <= margin * 2 + minGutter) return emptyList()
        val endSpan = max(3, (box.width * 0.04f).toInt())

        val yFrom = box.y0 + margin
        val yTo = box.y1 - margin
        val frac = FloatArray(box.height)
        val cleanRow = BooleanArray(box.height)
        val bridgedRow = BooleanArray(box.height)

        for (y in yFrom until yTo) {
            val localY = y - box.y0
            val (f, maxRun) = rowBgStats(y, box.x0, box.x1, w, bg)
            frac[localY] = f
            val leftEnd = rowBgFraction(y, box.x0, min(box.x1, box.x0 + endSpan), w, bg)
            val rightEnd = rowBgFraction(y, max(box.x0, box.x1 - endSpan), box.x1, w, bg)
            if (f >= 0.93f && leftEnd >= 0.65f && rightEnd >= 0.65f) {
                cleanRow[localY] = true
                bridgedRow[localY] = true
            } else if (f >= 0.74f && maxRun >= box.width * 0.45f && (leftEnd >= 0.60f || rightEnd >= 0.60f)) {
                bridgedRow[localY] = true
            }
        }

        val bands = ArrayList<GutterBand>()
        var start = -1
        for (y in yFrom..yTo) {
            val active = y < yTo && bridgedRow[y - box.y0]
            if (active) {
                if (start < 0) start = y
            } else if (start >= 0) {
                val len = y - start
                if (len in minGutter..maxGutter) {
                    var sumF = 0f
                    var cleanCount = 0
                    for (yy in start until y) {
                        sumF += frac[yy - box.y0]
                        if (cleanRow[yy - box.y0]) cleanCount++
                    }
                    val avgF = sumF / len
                    val isClean = cleanCount >= minGutter
                    // Confirma que há arte/moldura real flanqueando IMEDIATAMENTE acima e abaixo da calha.
                    val flankSpan = max(4, min(14, len * 2))
                    val aboveBg = bandHorizontalBg(max(box.y0, start - flankSpan), start, box.x0, box.x1, w, bg)
                    val belowBg = bandHorizontalBg(y, min(box.y1, y + flankSpan), box.x0, box.x1, w, bg)
                    val strongFlanks = aboveBg <= 0.45f && belowBg <= 0.45f
                    if (isClean || (strongFlanks && aboveBg <= 0.36f && belowBg <= 0.36f)) {
                        val sharpness = 1f - (aboveBg + belowBg) * 0.5f
                        bands += GutterBand(start, y, avgF * 0.7f + sharpness * 0.3f, isClean)
                    }
                }
                start = -1
            }
        }
        return bands
    }

    private fun findVerticalGutters(box: IntBox, w: Int, bg: BooleanArray, minGutter: Int, maxGutter: Int): List<GutterBand> {
        val margin = max(minGutter * 2, (box.width * 0.05f).toInt())
        if (box.width <= margin * 2 + minGutter) return emptyList()
        val endSpan = max(3, (box.height * 0.04f).toInt())

        val xFrom = box.x0 + margin
        val xTo = box.x1 - margin
        val frac = FloatArray(box.width)
        val cleanCol = BooleanArray(box.width)
        val bridgedCol = BooleanArray(box.width)

        for (x in xFrom until xTo) {
            val localX = x - box.x0
            val (f, maxRun) = colBgStats(x, box.y0, box.y1, w, bg)
            frac[localX] = f
            val topEnd = colBgFraction(x, box.y0, min(box.y1, box.y0 + endSpan), w, bg)
            val botEnd = colBgFraction(x, max(box.y0, box.y1 - endSpan), box.y1, w, bg)
            if (f >= 0.93f && topEnd >= 0.65f && botEnd >= 0.65f) {
                cleanCol[localX] = true
                bridgedCol[localX] = true
            } else if (f >= 0.74f && maxRun >= box.height * 0.45f && (topEnd >= 0.60f || botEnd >= 0.60f)) {
                bridgedCol[localX] = true
            }
        }

        val bands = ArrayList<GutterBand>()
        var start = -1
        for (x in xFrom..xTo) {
            val active = x < xTo && bridgedCol[x - box.x0]
            if (active) {
                if (start < 0) start = x
            } else if (start >= 0) {
                val len = x - start
                if (len in minGutter..maxGutter) {
                    var sumF = 0f
                    var cleanCount = 0
                    for (xx in start until x) {
                        sumF += frac[xx - box.x0]
                        if (cleanCol[xx - box.x0]) cleanCount++
                    }
                    val avgF = sumF / len
                    val isClean = cleanCount >= minGutter
                    val flankSpan = max(4, min(14, len * 2))
                    val leftBg = bandVerticalBg(max(box.x0, start - flankSpan), start, box.y0, box.y1, w, bg)
                    val rightBg = bandVerticalBg(x, min(box.x1, x + flankSpan), box.y0, box.y1, w, bg)
                    val strongFlanks = leftBg <= 0.45f && rightBg <= 0.45f
                    if (isClean || (strongFlanks && leftBg <= 0.36f && rightBg <= 0.36f)) {
                        val sharpness = 1f - (leftBg + rightBg) * 0.5f
                        bands += GutterBand(start, x, avgF * 0.7f + sharpness * 0.3f, isClean)
                    }
                }
                start = -1
            }
        }
        return bands
    }

    /** Extrai componentes conectados dentro de [region] (captura layouts em cata-vento e quadros inset sobre splash). */
    private fun extractConnectedSubPanels(
        region: IntBox,
        w: Int,
        bg: BooleanArray,
        minW: Int,
        minH: Int,
        minArea: Int,
    ): List<IntBox> {
        val rw = region.width
        val rh = region.height
        if (rw < minW || rh < minH) return emptyList()
        val visited = BooleanArray(rw * rh)
        val queue = IntArray(rw * rh)
        val found = ArrayList<Pair<IntBox, Float>>()

        for (ry in 0 until rh) {
            val imgRow = (region.y0 + ry) * w + region.x0
            for (rx in 0 until rw) {
                val start = ry * rw + rx
                if (bg[imgRow + rx] || visited[start]) continue
                var head = 0
                var tail = 0
                queue[tail++] = start
                visited[start] = true
                var bx0 = rx
                var by0 = ry
                var bx1 = rx
                var by1 = ry

                while (head < tail) {
                    val idx = queue[head++]
                    val cx = idx % rw
                    val cy = idx / rw
                    if (cx < bx0) bx0 = cx
                    if (cx > bx1) bx1 = cx
                    if (cy < by0) by0 = cy
                    if (cy > by1) by1 = cy

                    val iRow = (region.y0 + cy) * w + region.x0
                    if (cx > 0 && !bg[iRow + cx - 1] && !visited[idx - 1]) { visited[idx - 1] = true; queue[tail++] = idx - 1 }
                    if (cx + 1 < rw && !bg[iRow + cx + 1] && !visited[idx + 1]) { visited[idx + 1] = true; queue[tail++] = idx + 1 }
                    if (cy > 0 && !bg[iRow - w + cx] && !visited[idx - rw]) { visited[idx - rw] = true; queue[tail++] = idx - rw }
                    if (cy + 1 < rh && !bg[iRow + w + cx] && !visited[idx + rw]) { visited[idx + rw] = true; queue[tail++] = idx + rw }
                }

                val b = IntBox(region.x0 + bx0, region.y0 + by0, region.x0 + bx1 + 1, region.y0 + by1 + 1)
                val fillRatio = tail.toFloat() / b.area.coerceAtLeast(1)
                if (b.width >= minW && b.height >= minH && b.area >= minArea && fillRatio >= 0.04f) {
                    found += b to fillRatio
                }
            }
        }

        if (found.size <= 1) return found.map { it.first }

        // Mantém quadros inset mesmo quando ficam sobrepostos à bounding box de um splash grande atrás,
        // mas descarta molduras finas ocos (fillRatio < 0.18) que só envolvem outros quadros.
        val sorted = found.sortedByDescending { it.first.area }
        val kept = ArrayList<IntBox>()
        for ((cand, fillRatio) in sorted) {
            val containsOthers = sorted.count { it.first !== cand && containment(it.first, cand) > 0.85f }
            val isHollowFrame = containsOthers >= 2 && fillRatio < 0.22f
            if (isHollowFrame) continue

            // Se está quase idêntico a um quadro já aceito (mesma região), ignora duplicata.
            if (kept.any { iou(cand, it) > 0.80f }) continue

            // Se é um quadro pequeno bem definido (inset!) dentro de um splash grande (> 2.2x maior), MANTÉM ambos!
            val swallowedBySimilar = kept.any { outer -> containment(cand, outer) > 0.88f && outer.area < cand.area * 2.2f }
            if (!swallowedBySimilar) {
                kept += cand
            }
        }
        return kept
    }

    private fun deduplicatePanels(boxes: List<IntBox>): List<IntBox> {
        val out = ArrayList<IntBox>()
        for (b in boxes.sortedByDescending { it.area }) {
            if (out.none { iou(b, it) > 0.75f }) out += b
        }
        return out
    }

    private fun containment(inner: IntBox, outer: IntBox): Float {
        val ix0 = max(inner.x0, outer.x0)
        val iy0 = max(inner.y0, outer.y0)
        val ix1 = min(inner.x1, outer.x1)
        val iy1 = min(inner.y1, outer.y1)
        if (ix1 <= ix0 || iy1 <= iy0 || inner.area <= 0) return 0f
        return ((ix1 - ix0) * (iy1 - iy0)).toFloat() / inner.area
    }

    private fun iou(a: IntBox, b: IntBox): Float {
        val ix0 = max(a.x0, b.x0)
        val iy0 = max(a.y0, b.y0)
        val ix1 = min(a.x1, b.x1)
        val iy1 = min(a.y1, b.y1)
        if (ix1 <= ix0 || iy1 <= iy0) return 0f
        val inter = ((ix1 - ix0) * (iy1 - iy0)).toFloat()
        val union = a.area + b.area - inter
        return if (union <= 0f) 0f else inter / union
    }

    /**
     * Detector v2 de balões de fala e caixas de legenda (brancos, creme, pêssego/salmão, amarelos, azuis claros):
     * usa barreiras de contorno escuro + coerência de cor (evitando vazar para calhas ou explosões)
     * e exige preenchimento plano (baixa variância) + múltiplos glifos escuros enclausurados.
     */
    private fun detectBalloons(
        w: Int,
        h: Int,
        argb: IntArray,
        gray: IntArray,
        chroma: IntArray,
        edge: IntArray,
        requireDarkBorder: Boolean = false,
    ): List<Pair<NormalizedRect, List<Pair<Float, Float>>?>> {
        val n = w * h
        val pageArea = n.toFloat()
        val fillCandidate = BooleanArray(n)
        for (i in 0 until n) {
            val g = gray[i]
            if (g < 150 || edge[i] >= 68) continue
            val ch = chroma[i]
            if (g >= 195 && ch <= 44) {
                fillCandidate[i] = true
            } else if (ch <= 128) {
                val c = argb[i]
                val r = (c ushr 16) and 0xFF
                val gr = (c ushr 8) and 0xFF
                val b = c and 0xFF
                // Caixas de legenda/balões pêssego, creme, amarelos, salmão ou azul-gelo típicos de HQs Marvel/DC.
                val warmPastel = r >= 175 && gr >= 135 && b >= 95 && g >= 152 && (r - b) <= 125
                val coolPastel = b >= 185 && gr >= 170 && r >= 145 && g >= 172 && ch <= 75
                if (warmPastel || coolPastel) fillCandidate[i] = true
            }
        }

        val visited = BooleanArray(n)
        val queue = IntArray(n)
        val minCompPx = max(45, (pageArea * 0.00035f).toInt())
        val maxCompPx = (pageArea * 0.22f).toInt()
        val rawFound = ArrayList<Triple<NormalizedRect, List<Pair<Float, Float>>?, Float>>()

        for (y in 2 until (h - 2)) {
            val row = y * w
            for (x in 2 until (w - 2)) {
                val start = row + x
                if (!fillCandidate[start] || visited[start]) continue

                val sc = argb[start]
                val sr = (sc ushr 16) and 0xFF
                val sg = (sc ushr 8) and 0xFF
                val sb = sc and 0xFF

                var head = 0
                var tail = 0
                queue[tail++] = start
                visited[start] = true
                var bx0 = x
                var by0 = y
                var bx1 = x
                var by1 = y
                var sumL = 0.0
                var sumL2 = 0.0
                var sumC = 0.0
                var sumC2 = 0.0
                var aborted = false

                while (head < tail) {
                    val idx = queue[head++]
                    val cx = idx % w
                    val cy = idx / w
                    if (cx < bx0) bx0 = cx
                    if (cx > bx1) bx1 = cx
                    if (cy < by0) by0 = cy
                    if (cy > by1) by1 = cy

                    val gl = gray[idx].toDouble()
                    val ch = chroma[idx].toDouble()
                    sumL += gl; sumL2 += gl * gl
                    sumC += ch; sumC2 += ch * ch

                    if (tail > maxCompPx) {
                        aborted = true
                        // Continua drenando apenas para marcar a região grande como visitada.
                    }

                    val cc = argb[idx]
                    val cr = (cc ushr 16) and 0xFF
                    val cg = (cc ushr 8) and 0xFF
                    val cb = cc and 0xFF

                    fun tryPush(ni: Int) {
                        if (!fillCandidate[ni] || visited[ni]) return
                        val nc = argb[ni]
                        val nr = (nc ushr 16) and 0xFF
                        val ng = (nc ushr 8) and 0xFF
                        val nb = nc and 0xFF
                        if (abs(nr - cr) + abs(ng - cg) + abs(nb - cb) <= 34 &&
                            abs(nr - sr) + abs(ng - sg) + abs(nb - sb) <= 52
                        ) {
                            visited[ni] = true
                            if (tail < queue.size) queue[tail++] = ni
                        }
                    }

                    if (cx > 0) tryPush(idx - 1)
                    if (cx + 1 < w) tryPush(idx + 1)
                    if (cy > 0) tryPush(idx - w)
                    if (cy + 1 < h) tryPush(idx + w)
                }

                if (aborted) continue
                val compCount = tail
                val bw = bx1 - bx0 + 1
                val bh = by1 - by0 + 1
                if (compCount < minCompPx) continue
                if (bw < w * 0.022f || bh < h * 0.015f) continue
                if (bw > w * 0.88f || bh > h * 0.55f) continue
                val aspect = bw.toFloat() / bh.toFloat()
                if (aspect < 0.22f || aspect > 9.5f) continue

                // Balões e caixas de legenda têm fundo plano/uniforme (rejeita explosões, raios de gelo e nuvens).
                val meanL = sumL / compCount
                val varL = (sumL2 / compCount) - meanL * meanL
                val stdL = sqrt(max(0.0, varL))
                val meanC = sumC / compCount
                val varC = (sumC2 / compCount) - meanC * meanC
                val stdC = sqrt(max(0.0, varC))
                val maxStdL = if (requireDarkBorder) 14.5 else 20.0
                val maxStdC = if (requireDarkBorder) 13.0 else 18.0
                if (stdL > maxStdL || stdC > maxStdC) continue

                // Preenche buracos internos para localizar as letras escuras dentro do balão/legenda.
                val mw = bw + 2
                val mh = bh + 2
                val local = ByteArray(mw * mh)
                for (i in 0 until tail) {
                    val idx = queue[i]
                    val lx = (idx % w) - bx0 + 1
                    val ly = (idx / w) - by0 + 1
                    local[ly * mw + lx] = 1
                }
                val extQueue = IntArray(mw * mh)
                var eHead = 0
                var eTail = 0
                extQueue[eTail++] = 0
                local[0] = 2
                while (eHead < eTail) {
                    val idx = extQueue[eHead++]
                    val lx = idx % mw
                    val ly = idx / mw
                    if (lx > 0 && local[idx - 1].toInt() == 0) { local[idx - 1] = 2; extQueue[eTail++] = idx - 1 }
                    if (lx + 1 < mw && local[idx + 1].toInt() == 0) { local[idx + 1] = 2; extQueue[eTail++] = idx + 1 }
                    if (ly > 0 && local[idx - mw].toInt() == 0) { local[idx - mw] = 2; extQueue[eTail++] = idx - mw }
                    if (ly + 1 < mh && local[idx + mw].toInt() == 0) { local[idx + mw] = 2; extQueue[eTail++] = idx + mw }
                }

                var holePixels = 0
                var darkHolePixels = 0
                var transitions = 0
                var darkMinX = bw
                var darkMaxX = 0
                val darkHoleMask = BooleanArray(bw * bh)

                for (ly in 1..bh) {
                    val imgY = by0 + (ly - 1)
                    var prevDark = false
                    for (lx in 1..bw) {
                        val st = local[ly * mw + lx].toInt()
                        if (st == 2) {
                            prevDark = false
                            continue
                        }
                        val imgIdx = imgY * w + (bx0 + (lx - 1))
                        val isDark = st == 0 && gray[imgIdx] < 150
                        if (st == 0) {
                            holePixels++
                            if (isDark) {
                                darkHolePixels++
                                val dx = lx - 1
                                if (dx < darkMinX) darkMinX = dx
                                if (dx > darkMaxX) darkMaxX = dx
                                darkHoleMask[(ly - 1) * bw + dx] = true
                            }
                        }
                        if (lx > 1 && isDark != prevDark) transitions++
                        prevDark = isDark
                    }
                }

                val filledArea = compCount + holePixels
                val solidity = filledArea.toFloat() / (bw * bh)
                val minSolidity = if (requireDarkBorder) 0.56f else 0.46f
                if (solidity < minSolidity) continue

                val inkRatio = darkHolePixels.toFloat() / filledArea
                if (inkRatio < 0.022f || inkRatio > 0.50f) continue
                if (transitions < 10) continue
                if (darkMaxX <= darkMinX || (darkMaxX - darkMinX) < bw * 0.22f) continue

                val glyphCount = countGlyphComponents(darkHoleMask, bw, bh, filledArea)
                if (glyphCount < (if (requireDarkBorder) 4 else 3)) continue

                // No modo estrito (suplemento de legendas/balões para o ONNX), exige contorno escuro/nítido ao redor da caixa.
                if (requireDarkBorder) {
                    var borderTotal = 0
                    var borderStrong = 0
                    for (ly in 1..bh) {
                        val imgY = by0 + (ly - 1)
                        for (lx in 1..bw) {
                            if (local[ly * mw + lx].toInt() != 1) continue
                            val isEdgeOfComp =
                                local[ly * mw + (lx - 1)].toInt() == 2 ||
                                    local[ly * mw + (lx + 1)].toInt() == 2 ||
                                    local[(ly - 1) * mw + lx].toInt() == 2 ||
                                    local[(ly + 1) * mw + lx].toInt() == 2
                            if (!isEdgeOfComp) continue
                            borderTotal++
                            var strong = false
                            for (oy in -2..2) {
                                val sy = imgY + oy
                                if (sy !in 0 until h) continue
                                for (ox in -2..2) {
                                    val sx = bx0 + (lx - 1) + ox
                                    if (sx !in 0 until w) continue
                                    val idx = sy * w + sx
                                    if (gray[idx] < 130 || edge[idx] >= 65) {
                                        strong = true
                                        break
                                    }
                                }
                                if (strong) break
                            }
                            if (strong) borderStrong++
                        }
                    }
                    if (borderTotal == 0 || borderStrong.toFloat() / borderTotal < 0.55f) continue
                }

                val padX = max(2, (bw * 0.03f).roundToInt())
                val padY = max(2, (bh * 0.03f).roundToInt())
                val gx0 = max(0, bx0 - padX)
                val gy0 = max(0, by0 - padY)
                val gx1 = min(w, bx1 + 1 + padX)
                val gy1 = min(h, by1 + 1 + padY)

                val normBounds = NormalizedRect(
                    left = gx0.toFloat() / w,
                    top = gy0.toFloat() / h,
                    right = gx1.toFloat() / w,
                    bottom = gy1.toFloat() / h,
                ).clamped()
                val poly = extractRadialPolygon(local, mw, bw, bh, bx0, by0, w, h)
                val score = solidity * glyphCount.coerceAtMost(40)
                rawFound += Triple(normBounds, poly, score)
            }
        }

        // Remove sobreposições duplicadas mantendo os balões mais limpos.
        val kept = ArrayList<Pair<NormalizedRect, List<Pair<Float, Float>>?>>()
        for ((rect, poly, _) in rawFound.sortedByDescending { it.third }) {
            if (kept.none { it.first.iou(rect) > 0.45f }) kept += rect to poly
        }
        return kept
    }

    private fun countGlyphComponents(mask: BooleanArray, bw: Int, bh: Int, filledArea: Int): Int {
        val visited = BooleanArray(bw * bh)
        val q = IntArray(bw * bh)
        val maxGlyphArea = max(14, (filledArea * 0.16f).toInt())
        val maxGlyphH = max(8, (bh * 0.55f).toInt())
        var glyphs = 0

        for (y in 0 until bh) {
            val row = y * bw
            for (x in 0 until bw) {
                val start = row + x
                if (!mask[start] || visited[start]) continue
                var head = 0
                var tail = 0
                q[tail++] = start
                visited[start] = true
                var minY = y
                var maxY = y
                while (head < tail) {
                    val idx = q[head++]
                    val cx = idx % bw
                    val cy = idx / bw
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy
                    if (cx > 0 && mask[idx - 1] && !visited[idx - 1]) { visited[idx - 1] = true; q[tail++] = idx - 1 }
                    if (cx + 1 < bw && mask[idx + 1] && !visited[idx + 1]) { visited[idx + 1] = true; q[tail++] = idx + 1 }
                    if (cy > 0 && mask[idx - bw] && !visited[idx - bw]) { visited[idx - bw] = true; q[tail++] = idx - bw }
                    if (cy + 1 < bh && mask[idx + bw] && !visited[idx + bw]) { visited[idx + bw] = true; q[tail++] = idx + bw }
                }
                val gh = maxY - minY + 1
                if (tail in 2..maxGlyphArea && gh <= maxGlyphH) glyphs++
            }
        }
        return glyphs
    }

    private fun extractRadialPolygon(
        local: ByteArray,
        mw: Int,
        bw: Int,
        bh: Int,
        originX: Int,
        originY: Int,
        pageW: Int,
        pageH: Int,
        rays: Int = 24,
    ): List<Pair<Float, Float>> {
        val cx = bw / 2f
        val cy = bh / 2f
        val maxDist = hypot(bw.toDouble(), bh.toDouble()).toFloat() * 0.55f
        val pts = ArrayList<Pair<Float, Float>>(rays)
        for (i in 0 until rays) {
            val angle = (2.0 * PI * i) / rays
            val dx = cos(angle).toFloat()
            val dy = sin(angle).toFloat()
            var lastInside = 0f
            var d = 1f
            while (d <= maxDist) {
                val lx = (cx + dx * d).roundToInt()
                val ly = (cy + dy * d).roundToInt()
                if (lx !in 0 until bw || ly !in 0 until bh) break
                if (local[(ly + 1) * mw + (lx + 1)].toInt() != 2) lastInside = d
                d += 1.5f
            }
            val r = lastInside * 1.03f + 1.5f
            val px = (originX + cx + dx * r).coerceIn(0f, pageW.toFloat()) / pageW
            val py = (originY + cy + dy * r).coerceIn(0f, pageH.toFloat()) / pageH
            pts += px to py
        }
        return pts
    }

    private fun rowBgStats(y: Int, x0: Int, x1: Int, w: Int, bg: BooleanArray): Pair<Float, Int> {
        val len = x1 - x0
        if (len <= 0) return 1f to 0
        val row = y * w
        var count = 0
        var run = 0
        var maxRun = 0
        for (x in x0 until x1) {
            if (bg[row + x]) {
                count++
                run++
                if (run > maxRun) maxRun = run
            } else {
                run = 0
            }
        }
        return (count.toFloat() / len) to maxRun
    }

    private fun colBgStats(x: Int, y0: Int, y1: Int, w: Int, bg: BooleanArray): Pair<Float, Int> {
        val len = y1 - y0
        if (len <= 0) return 1f to 0
        var count = 0
        var run = 0
        var maxRun = 0
        for (y in y0 until y1) {
            if (bg[y * w + x]) {
                count++
                run++
                if (run > maxRun) maxRun = run
            } else {
                run = 0
            }
        }
        return (count.toFloat() / len) to maxRun
    }

    private fun rowBgFraction(y: Int, x0: Int, x1: Int, w: Int, bg: BooleanArray): Float {
        val len = x1 - x0
        if (len <= 0) return 1f
        val row = y * w
        var count = 0
        for (x in x0 until x1) if (bg[row + x]) count++
        return count.toFloat() / len
    }

    private fun colBgFraction(x: Int, y0: Int, y1: Int, w: Int, bg: BooleanArray): Float {
        val len = y1 - y0
        if (len <= 0) return 1f
        var count = 0
        for (y in y0 until y1) if (bg[y * w + x]) count++
        return count.toFloat() / len
    }

    private fun bandHorizontalBg(y0: Int, y1: Int, x0: Int, x1: Int, w: Int, bg: BooleanArray): Float {
        if (y1 <= y0 || x1 <= x0) return 1f
        var count = 0
        val total = (y1 - y0) * (x1 - x0)
        for (y in y0 until y1) {
            val row = y * w
            for (x in x0 until x1) if (bg[row + x]) count++
        }
        return count.toFloat() / total
    }

    private fun bandVerticalBg(x0: Int, x1: Int, y0: Int, y1: Int, w: Int, bg: BooleanArray): Float {
        if (x1 <= x0 || y1 <= y0) return 1f
        var count = 0
        val total = (x1 - x0) * (y1 - y0)
        for (y in y0 until y1) {
            val row = y * w
            for (x in x0 until x1) if (bg[row + x]) count++
        }
        return count.toFloat() / total
    }

    private fun nonBgFraction(box: IntBox, w: Int, bg: BooleanArray): Float {
        if (box.area <= 0) return 0f
        var count = 0
        for (y in box.y0 until box.y1) {
            val row = y * w
            for (x in box.x0 until box.x1) if (!bg[row + x]) count++
        }
        return count.toFloat() / box.area
    }

    companion object {
        private const val MAX_WORK_DIM = 840

        /**
         * Refinamento de contorno a partir de uma bounding box (ex.: saída do modelo ONNX):
         * executa flood-fill rápido a partir do centro do balão para gerar um polígono aproximado.
         */
        fun refineBalloonPolygon(pixels: PagePixels, bounds: NormalizedRect, rays: Int = 24): List<Pair<Float, Float>>? {
            val b = bounds.clamped()
            val w = pixels.width
            val h = pixels.height
            val x0 = (b.left * w).roundToInt().coerceIn(0, w - 1)
            val y0 = (b.top * h).roundToInt().coerceIn(0, h - 1)
            val x1 = (b.right * w).roundToInt().coerceIn(x0 + 1, w)
            val y1 = (b.bottom * h).roundToInt().coerceIn(y0 + 1, h)
            val bw = x1 - x0
            val bh = y1 - y0
            if (bw < 12 || bh < 12) return null

            var seedX = bw / 2
            var seedY = bh / 2
            var bestLuma = -1
            for (dy in -bh / 6..bh / 6 step max(1, bh / 12)) {
                for (dx in -bw / 6..bw / 6 step max(1, bw / 12)) {
                    val sx = (bw / 2 + dx).coerceIn(0, bw - 1)
                    val sy = (bh / 2 + dy).coerceIn(0, bh - 1)
                    val c = pixels.argb[(y0 + sy) * w + (x0 + sx)]
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val bl = c and 0xFF
                    val luma = (77 * r + 150 * g + 29 * bl) ushr 8
                    if (luma > bestLuma) {
                        bestLuma = luma
                        seedX = sx
                        seedY = sy
                    }
                }
            }
            if (bestLuma < 140) return null

            val seedC = pixels.argb[(y0 + seedY) * w + (x0 + seedX)]
            val sr = (seedC ushr 16) and 0xFF
            val sg = (seedC ushr 8) and 0xFF
            val sb = seedC and 0xFF

            val visited = BooleanArray(bw * bh)
            val q = IntArray(bw * bh)
            var head = 0
            var tail = 0
            val start = seedY * bw + seedX
            q[tail++] = start
            visited[start] = true

            fun matches(px: Int, py: Int): Boolean {
                val c = pixels.argb[(y0 + py) * w + (x0 + px)]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val bl = c and 0xFF
                return abs(r - sr) + abs(g - sg) + abs(bl - sb) <= 105
            }

            while (head < tail) {
                val idx = q[head++]
                val cx = idx % bw
                val cy = idx / bw
                if (cx > 0 && !visited[idx - 1] && matches(cx - 1, cy)) { visited[idx - 1] = true; q[tail++] = idx - 1 }
                if (cx + 1 < bw && !visited[idx + 1] && matches(cx + 1, cy)) { visited[idx + 1] = true; q[tail++] = idx + 1 }
                if (cy > 0 && !visited[idx - bw] && matches(cx, cy - 1)) { visited[idx - bw] = true; q[tail++] = idx - bw }
                if (cy + 1 < bh && !visited[idx + bw] && matches(cx, cy + 1)) { visited[idx + bw] = true; q[tail++] = idx + bw }
            }
            if (tail < bw * bh * 0.15f) return null

            val cx = bw / 2f
            val cy = bh / 2f
            val maxD = hypot(bw.toDouble(), bh.toDouble()).toFloat() * 0.55f
            val poly = ArrayList<Pair<Float, Float>>(rays)
            for (i in 0 until rays) {
                val angle = (2.0 * PI * i) / rays
                val dx = cos(angle).toFloat()
                val dy = sin(angle).toFloat()
                var last = 0f
                var d = 1f
                while (d <= maxD) {
                    val lx = (cx + dx * d).roundToInt()
                    val ly = (cy + dy * d).roundToInt()
                    if (lx !in 0 until bw || ly !in 0 until bh) break
                    if (visited[ly * bw + lx]) last = d
                    d += 1.5f
                }
                val r = last * 1.03f + 1.5f
                poly += ((x0 + cx + dx * r).coerceIn(0f, w.toFloat()) / w) to ((y0 + cy + dy * r).coerceIn(0f, h.toFloat()) / h)
            }
            return poly
        }
    }
}
