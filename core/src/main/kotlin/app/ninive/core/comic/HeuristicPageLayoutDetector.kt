package app.ninive.core.comic

import app.ninive.core.PagePixels
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Estratégia 1 (Offline / Clássica):
 * - Projeção recursiva de calhas (gutter projection X/Y) para tirinhas e HQs tradicionais (< 15 ms).
 * - Fallback por Componentes Conectados para quadros desalinhados, irregulares ou sem calha reta.
 * - Detecção heurística de balões de fala por regiões claras com tinta/caracteres enclausurados.
 */
class HeuristicPageLayoutDetector : PageLayoutDetector {
    override val tag: String = "heuristic-v1"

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

        val bg = buildBackgroundMask(w, h, gray, chroma)
        val panelBoxes = detectPanels(w, h, bg)

        val normPanels = if (panelBoxes.isEmpty()) {
            listOf(NormalizedRect(0f, 0f, 1f, 1f))
        } else {
            panelBoxes.map { it.toNormalized(w, h) }
        }

        val balloons = ArrayList<Pair<NormalizedRect, List<Pair<Float, Float>>?>>()
        val boxesForBalloons = if (panelBoxes.isEmpty()) listOf(IntBox(0, 0, w, h)) else panelBoxes
        for (pb in boxesForBalloons) {
            balloons += detectBalloonsInBox(w, h, argb, gray, chroma, pb)
        }

        return ReadingOrderSorter.assembleLayout(
            pageHash = pageHash,
            rawPanels = normPanels,
            rawBalloons = balloons,
            direction = direction,
            detectorTag = tag,
        )
    }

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

    /** Identifica a cor de fundo predominante nas bordas (branco, preto ou tom neutro) e marca a máscara de calha. */
    private fun buildBackgroundMask(w: Int, h: Int, gray: IntArray, chroma: IntArray): BooleanArray {
        val bins = IntArray(16)
        val borderX = max(2, (w * 0.03f).toInt())
        val borderY = max(2, (h * 0.03f).toInt())
        var borderSamples = 0
        var neutralSamples = 0

        fun sample(idx: Int) {
            borderSamples++
            if (chroma[idx] <= 46) {
                neutralSamples++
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

        val mask = BooleanArray(w * h)
        // Se a borda for toda arte colorida (full-bleed), ainda tentamos detectar calhas brancas puras internas.
        val dominantBin = if (neutralSamples > borderSamples * 0.25f) {
            bins.indices.maxByOrNull { bins[it] } ?: 15
        } else {
            15
        }
        val bgLuma = dominantBin * 16 + 8

        when {
            bgLuma >= 192 -> {
                val thresh = max(175, bgLuma - 38)
                for (i in mask.indices) mask[i] = gray[i] >= thresh && chroma[i] <= 44
            }
            bgLuma <= 56 -> {
                val thresh = min(68, bgLuma + 38)
                for (i in mask.indices) mask[i] = gray[i] <= thresh && chroma[i] <= 44
            }
            else -> {
                for (i in mask.indices) mask[i] = abs(gray[i] - bgLuma) <= 28 && chroma[i] <= 44
            }
        }
        return mask
    }

    private fun detectPanels(w: Int, h: Int, bg: BooleanArray): List<IntBox> {
        val pageArea = w * h
        val minW = (w * 0.10f).toInt().coerceAtLeast(12)
        val minH = (h * 0.08f).toInt().coerceAtLeast(12)
        val minArea = (pageArea * 0.035f).toInt()

        val root = trimBox(IntBox(0, 0, w, h), w, bg) ?: return emptyList()
        val xyPanels = ArrayList<IntBox>()
        xyCut(root, w, h, bg, depth = 0, out = xyPanels)
        val validXy = xyPanels.filter { b ->
            b.width >= minW && b.height >= minH && b.area >= minArea && nonBgFraction(b, w, bg) >= 0.035f
        }

        val xyCoverage = validXy.sumOf { it.area }.toFloat() / pageArea
        if (validXy.size in 2..20 && xyCoverage >= 0.28f) {
            return validXy
        }

        // Fallback: Componentes Conectados (para quadros irregulares, diagonais ou sem calha reta contínua).
        val ccPanels = detectByConnectedComponents(w, h, bg, minW, minH, minArea)
        if (ccPanels.size in 2..20) {
            return ccPanels
        }

        // Caso especial: moldura externa fina envolvendo toda a página impede corte na borda; encolhe 2% e tenta XY-cut.
        if (root.width > w * 0.88f && root.height > h * 0.88f) {
            val insetX = max(4, (w * 0.025f).toInt())
            val insetY = max(4, (h * 0.025f).toInt())
            val inner = trimBox(IntBox(root.x0 + insetX, root.y0 + insetY, root.x1 - insetX, root.y1 - insetY), w, bg)
            if (inner != null && inner.width > minW * 2 && inner.height > minH * 2) {
                val innerXy = ArrayList<IntBox>()
                xyCut(inner, w, h, bg, depth = 0, out = innerXy)
                val validInner = innerXy.filter { b ->
                    b.width >= minW && b.height >= minH && b.area >= minArea && nonBgFraction(b, w, bg) >= 0.035f
                }
                if (validInner.size in 2..20) return validInner
            }
        }

        return if (validXy.isNotEmpty()) validXy else listOf(root)
    }

    private fun trimBox(box: IntBox, w: Int, bg: BooleanArray): IntBox? {
        var x0 = box.x0
        var y0 = box.y0
        var x1 = box.x1
        var y1 = box.y1
        if (x1 - x0 <= 2 || y1 - y0 <= 2) return null

        while (y0 < y1 && rowBgFraction(y0, x0, x1, w, bg) >= 0.965f) y0++
        while (y1 > y0 && rowBgFraction(y1 - 1, x0, x1, w, bg) >= 0.965f) y1--
        if (y1 - y0 <= 2) return null
        while (x0 < x1 && colBgFraction(x0, y0, y1, w, bg) >= 0.965f) x0++
        while (x1 > x0 && colBgFraction(x1 - 1, y0, y1, w, bg) >= 0.965f) x1--
        return if (x1 - x0 > 2 && y1 - y0 > 2) IntBox(x0, y0, x1, y1) else null
    }

    private fun xyCut(box: IntBox, w: Int, h: Int, bg: BooleanArray, depth: Int, out: MutableList<IntBox>) {
        val trimmed = trimBox(box, w, bg) ?: return
        val minW = (w * 0.08f).toInt().coerceAtLeast(10)
        val minH = (h * 0.06f).toInt().coerceAtLeast(10)
        if (depth >= 6 || trimmed.width < minW || trimmed.height < minH) {
            out += trimmed
            return
        }

        val minGutter = max(2, (min(w, h) * 0.0045f).toInt())
        val hBands = findHorizontalGutters(trimmed, w, bg, minGutter)
        val vBands = findVerticalGutters(trimmed, w, bg, minGutter)

        if (hBands.isEmpty() && vBands.isEmpty()) {
            out += trimmed
            return
        }

        val bestHScore = hBands.maxOfOrNull { it.second - it.first } ?: 0
        val bestVScore = vBands.maxOfOrNull { it.second - it.first } ?: 0

        // Prefere o eixo com calha mais nítida/larga (em empate, corta primeiro horizontalmente para criar faixas de leitura).
        val splitHorizontal = hBands.isNotEmpty() && (vBands.isEmpty() || bestHScore >= bestVScore)
        if (splitHorizontal) {
            var cur = trimmed.y0
            for ((gy0, gy1) in hBands) {
                if (gy0 > cur) xyCut(IntBox(trimmed.x0, cur, trimmed.x1, gy0), w, h, bg, depth + 1, out)
                cur = gy1
            }
            if (trimmed.y1 > cur) xyCut(IntBox(trimmed.x0, cur, trimmed.x1, trimmed.y1), w, h, bg, depth + 1, out)
        } else {
            var cur = trimmed.x0
            for ((gx0, gx1) in vBands) {
                if (gx0 > cur) xyCut(IntBox(cur, trimmed.y0, gx0, trimmed.y1), w, h, bg, depth + 1, out)
                cur = gx1
            }
            if (trimmed.x1 > cur) xyCut(IntBox(cur, trimmed.y0, trimmed.x1, trimmed.y1), w, h, bg, depth + 1, out)
        }
    }

    private fun findHorizontalGutters(box: IntBox, w: Int, bg: BooleanArray, minGutter: Int): List<Pair<Int, Int>> {
        val margin = max(minGutter * 2, (box.height * 0.04f).toInt())
        if (box.height <= margin * 2 + minGutter) return emptyList()
        val endSpan = max(3, (box.width * 0.04f).toInt())
        val bands = ArrayList<Pair<Int, Int>>()
        var start = -1
        for (y in (box.y0 + margin) until (box.y1 - margin)) {
            val full = rowBgFraction(y, box.x0, box.x1, w, bg)
            val leftEnd = rowBgFraction(y, box.x0, min(box.x1, box.x0 + endSpan), w, bg)
            val rightEnd = rowBgFraction(y, max(box.x0, box.x1 - endSpan), box.x1, w, bg)
            val isGutter = full >= 0.945f && leftEnd >= 0.70f && rightEnd >= 0.70f
            if (isGutter) {
                if (start < 0) start = y
            } else if (start >= 0) {
                if (y - start >= minGutter) bands += start to y
                start = -1
            }
        }
        if (start >= 0 && (box.y1 - margin) - start >= minGutter) bands += start to (box.y1 - margin)
        return bands
    }

    private fun findVerticalGutters(box: IntBox, w: Int, bg: BooleanArray, minGutter: Int): List<Pair<Int, Int>> {
        val margin = max(minGutter * 2, (box.width * 0.04f).toInt())
        if (box.width <= margin * 2 + minGutter) return emptyList()
        val endSpan = max(3, (box.height * 0.04f).toInt())
        val bands = ArrayList<Pair<Int, Int>>()
        var start = -1
        for (x in (box.x0 + margin) until (box.x1 - margin)) {
            val full = colBgFraction(x, box.y0, box.y1, w, bg)
            val topEnd = colBgFraction(x, box.y0, min(box.y1, box.y0 + endSpan), w, bg)
            val botEnd = colBgFraction(x, max(box.y0, box.y1 - endSpan), box.y1, w, bg)
            val isGutter = full >= 0.945f && topEnd >= 0.70f && botEnd >= 0.70f
            if (isGutter) {
                if (start < 0) start = x
            } else if (start >= 0) {
                if (x - start >= minGutter) bands += start to x
                start = -1
            }
        }
        if (start >= 0 && (box.x1 - margin) - start >= minGutter) bands += start to (box.x1 - margin)
        return bands
    }

    private fun detectByConnectedComponents(
        w: Int,
        h: Int,
        bg: BooleanArray,
        minW: Int,
        minH: Int,
        minArea: Int,
    ): List<IntBox> {
        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        val boxes = ArrayList<IntBox>()

        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val start = row + x
                if (bg[start] || visited[start]) continue
                var head = 0
                var tail = 0
                queue[tail++] = start
                visited[start] = true
                var bx0 = x
                var by0 = y
                var bx1 = x
                var by1 = y
                var count = 0

                while (head < tail) {
                    val idx = queue[head++]
                    val cx = idx % w
                    val cy = idx / w
                    count++
                    if (cx < bx0) bx0 = cx
                    if (cx > bx1) bx1 = cx
                    if (cy < by0) by0 = cy
                    if (cy > by1) by1 = cy

                    if (cx > 0) {
                        val n = idx - 1
                        if (!bg[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                    }
                    if (cx + 1 < w) {
                        val n = idx + 1
                        if (!bg[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                    }
                    if (cy > 0) {
                        val n = idx - w
                        if (!bg[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                    }
                    if (cy + 1 < h) {
                        val n = idx + w
                        if (!bg[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                    }
                }

                val b = IntBox(bx0, by0, bx1 + 1, by1 + 1)
                if (b.width >= minW && b.height >= minH && b.area >= minArea && count >= b.area * 0.03f) {
                    boxes += b
                }
            }
        }

        // Remove caixas contidas dentro de outras caixas (mantendo as externas), mas descarta moldura de página inteira (>90%) se houver internas.
        val pageArea = (w * h).toFloat()
        val sorted = boxes.sortedByDescending { it.area }
        val filtered = ArrayList<IntBox>()
        for (cand in sorted) {
            val isPageFrame = cand.area / pageArea > 0.90f && sorted.count { it !== cand && containment(it, cand) > 0.85f } >= 2
            if (isPageFrame) continue
            if (filtered.none { containment(cand, it) > 0.85f }) {
                filtered += cand
            }
        }
        return filtered
    }

    private fun containment(inner: IntBox, outer: IntBox): Float {
        val ix0 = max(inner.x0, outer.x0)
        val iy0 = max(inner.y0, outer.y0)
        val ix1 = min(inner.x1, outer.x1)
        val iy1 = min(inner.y1, outer.y1)
        if (ix1 <= ix0 || iy1 <= iy0 || inner.area <= 0) return 0f
        return ((ix1 - ix0) * (iy1 - iy0)).toFloat() / inner.area
    }

    /**
     * Detecta balões de fala claros (brancos ou creme suaves) dentro de um quadro,
     * confirmando que há traços de texto escuros enclausurados dentro da região clara.
     */
    private fun detectBalloonsInBox(
        w: Int,
        h: Int,
        argb: IntArray,
        gray: IntArray,
        chroma: IntArray,
        panel: IntBox,
    ): List<Pair<NormalizedRect, List<Pair<Float, Float>>?>> {
        val pw = panel.width
        val ph = panel.height
        val panelArea = pw * ph
        if (pw < 32 || ph < 24) return emptyList()

        val bright = BooleanArray(panelArea)
        for (py in 0 until ph) {
            val srcRow = (panel.y0 + py) * w + panel.x0
            val dstRow = py * pw
            for (px in 0 until pw) {
                val idx = srcRow + px
                val g = gray[idx]
                val ch = chroma[idx]
                if (g >= 200 && ch <= 42) {
                    bright[dstRow + px] = true
                } else if (g >= 198 && ch <= 64) {
                    val c = argb[idx]
                    val r = (c ushr 16) and 0xFF
                    val gr = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    // Balões creme/amarelo-claro típicos de HQs clássicas.
                    if (r >= 210 && gr >= 200 && b >= 165 && (r - b) <= 62) {
                        bright[dstRow + px] = true
                    }
                }
            }
        }

        val visited = BooleanArray(panelArea)
        val queue = IntArray(panelArea)
        val minCompPx = (panelArea * 0.012f).toInt().coerceAtLeast(80)
        val maxCompPx = (panelArea * 0.68f).toInt()
        val found = ArrayList<Pair<NormalizedRect, List<Pair<Float, Float>>?>>()

        for (py in 0 until ph) {
            for (px in 0 until pw) {
                val start = py * pw + px
                if (!bright[start] || visited[start]) continue

                var head = 0
                var tail = 0
                queue[tail++] = start
                visited[start] = true
                var bx0 = px
                var by0 = py
                var bx1 = px
                var by1 = py

                while (head < tail) {
                    val idx = queue[head++]
                    val cx = idx % pw
                    val cy = idx / pw
                    if (cx < bx0) bx0 = cx
                    if (cx > bx1) bx1 = cx
                    if (cy < by0) by0 = cy
                    if (cy > by1) by1 = cy

                    if (cx > 0 && bright[idx - 1] && !visited[idx - 1]) { visited[idx - 1] = true; queue[tail++] = idx - 1 }
                    if (cx + 1 < pw && bright[idx + 1] && !visited[idx + 1]) { visited[idx + 1] = true; queue[tail++] = idx + 1 }
                    if (cy > 0 && bright[idx - pw] && !visited[idx - pw]) { visited[idx - pw] = true; queue[tail++] = idx - pw }
                    if (cy + 1 < ph && bright[idx + pw] && !visited[idx + pw]) { visited[idx + pw] = true; queue[tail++] = idx + pw }
                }

                val compCount = tail
                val bw = bx1 - bx0 + 1
                val bh = by1 - by0 + 1
                if (compCount < minCompPx || compCount > maxCompPx) continue
                if (bw < pw * 0.12f || bh < ph * 0.08f) continue
                if (bw > pw * 0.96f && bh > ph * 0.88f) continue
                if (bw.toFloat() / w < 0.045f || bh.toFloat() / h < 0.028f) continue
                val aspect = bw.toFloat() / bh.toFloat()
                if (aspect < 0.25f || aspect > 5.5f) continue

                // Preenche buracos internos (flood-fill a partir da borda externa de 1px) para localizar letras enclausuradas.
                val mw = bw + 2
                val mh = bh + 2
                val local = ByteArray(mw * mh) // 0 = não visitado (potencial buraco), 1 = componente branco, 2 = exterior
                for (i in 0 until tail) {
                    val idx = queue[i]
                    val lx = (idx % pw) - bx0 + 1
                    val ly = (idx / pw) - by0 + 1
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
                val darkHoleMask = BooleanArray(bw * bh)

                for (ly in 1..bh) {
                    val imgY = panel.y0 + by0 + (ly - 1)
                    var prevDark = false
                    for (lx in 1..bw) {
                        val st = local[ly * mw + lx].toInt()
                        if (st == 2) {
                            prevDark = false
                            continue
                        }
                        val imgIdx = imgY * w + (panel.x0 + bx0 + (lx - 1))
                        val isDark = st == 0 && gray[imgIdx] < 155
                        if (st == 0) {
                            holePixels++
                            if (isDark) {
                                darkHolePixels++
                                darkHoleMask[(ly - 1) * bw + (lx - 1)] = true
                            }
                        }
                        if (lx > 1 && isDark != prevDark) transitions++
                        prevDark = isDark
                    }
                }

                val filledArea = compCount + holePixels
                val solidity = filledArea.toFloat() / (bw * bh)
                if (solidity < 0.42f) continue

                val inkRatio = darkHolePixels.toFloat() / filledArea
                if (inkRatio < 0.022f || inkRatio > 0.48f) continue
                if (transitions < 10) continue

                val glyphCount = countGlyphComponents(darkHoleMask, bw, bh, filledArea)
                if (glyphCount < 3) continue

                // Expande levemente (~2.5%) para abraçar o contorno preto ao redor do preenchimento branco do balão.
                val padX = max(2, (bw * 0.025f).roundToInt())
                val padY = max(2, (bh * 0.025f).roundToInt())
                val gx0 = max(panel.x0, panel.x0 + bx0 - padX)
                val gy0 = max(panel.y0, panel.y0 + by0 - padY)
                val gx1 = min(panel.x1, panel.x0 + bx1 + 1 + padX)
                val gy1 = min(panel.y1, panel.y0 + by1 + 1 + padY)

                val normBounds = NormalizedRect(
                    left = gx0.toFloat() / w,
                    top = gy0.toFloat() / h,
                    right = gx1.toFloat() / w,
                    bottom = gy1.toFloat() / h,
                ).clamped()

                val polygon = extractRadialPolygon(local, mw, bw, bh, panel.x0 + bx0, panel.y0 + by0, w, h)
                found += normBounds to polygon
            }
        }
        return found
    }

    private fun countGlyphComponents(mask: BooleanArray, bw: Int, bh: Int, filledArea: Int): Int {
        val visited = BooleanArray(bw * bh)
        val q = IntArray(bw * bh)
        val maxGlyphArea = max(12, (filledArea * 0.14f).toInt())
        val maxGlyphH = max(8, (bh * 0.45f).toInt())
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

    /** Traça um polígono aproximado de 24 vértices ao redor da região preenchida do balão. */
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
        val maxDist = kotlin.math.hypot(bw.toDouble(), bh.toDouble()).toFloat() * 0.55f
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
            val r = (lastInside * 1.03f + 1.5f)
            val px = (originX + cx + dx * r).coerceIn(0f, pageW.toFloat()) / pageW
            val py = (originY + cy + dy * r).coerceIn(0f, pageH.toFloat()) / pageH
            pts += px to py
        }
        return pts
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
        private const val MAX_WORK_DIM = 800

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

            // Amostra o tom dominante claro perto do centro (ignorando traços escuros de texto).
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
            val maxD = kotlin.math.hypot(bw.toDouble(), bh.toDouble()).toFloat() * 0.55f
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
