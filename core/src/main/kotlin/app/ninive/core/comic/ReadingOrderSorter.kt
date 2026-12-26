package app.ninive.core.comic

/** Ordena quadros e balões na ordem natural de leitura (ocidental ou mangá) e vincula balões aos quadros. */
object ReadingOrderSorter {

    private class Band(var top: Float, var bottom: Float, val items: MutableList<Int>) {
        val height: Float get() = (bottom - top).coerceAtLeast(0.001f)
    }

    /**
     * Agrupa caixas em faixas horizontais com tolerância vertical (sobreposição em Y > 30%),
     * ordena faixas de cima para baixo e cada faixa da esquerda->direita (ou direita->esquerda em mangá).
     */
    fun <T> sort(items: List<T>, direction: ReadingDirection, boundsOf: (T) -> NormalizedRect): List<T> {
        if (items.size <= 1) return items
        val rects = items.map(boundsOf)
        val byTop = items.indices.sortedWith(compareBy<Int> { rects[it].top }.thenBy { rects[it].centerX })
        val bands = ArrayList<Band>()

        for (idx in byTop) {
            val r = rects[idx]
            var bestBand: Band? = null
            var bestOverlap = 0f
            for (b in bands) {
                val overlap = minOf(r.bottom, b.bottom) - maxOf(r.top, b.top)
                val denom = minOf(r.height, b.height).coerceAtLeast(0.001f)
                val ratio = overlap / denom
                if (ratio > 0.30f && ratio > bestOverlap) {
                    bestOverlap = ratio
                    bestBand = b
                }
            }
            if (bestBand != null) {
                bestBand.items += idx
                bestBand.top = minOf(bestBand.top, r.top)
                bestBand.bottom = maxOf(bestBand.bottom, r.bottom)
            } else {
                bands += Band(r.top, r.bottom, mutableListOf(idx))
            }
        }

        bands.sortBy { it.top }
        val ordered = ArrayList<T>(items.size)
        for (band in bands) {
            val sortedIndices = sortBand(band.items, rects, direction)
            for (idx in sortedIndices) ordered += items[idx]
        }
        return ordered
    }

    /**
     * Dentro de uma faixa horizontal, agrupa itens empilhados na mesma coluna horizontal
     * (caso de quadro alto ao lado de dois quadros empilhados) e ordena as colunas na direção de leitura.
     */
    private fun sortBand(indices: List<Int>, rects: List<NormalizedRect>, direction: ReadingDirection): List<Int> {
        if (indices.size <= 1) return indices
        val sortedByX = if (direction == ReadingDirection.LEFT_TO_RIGHT) {
            indices.sortedBy { rects[it].left }
        } else {
            indices.sortedByDescending { rects[it].right }
        }
        val columns = ArrayList<MutableList<Int>>()
        for (idx in sortedByX) {
            val r = rects[idx]
            val targetCol = columns.firstOrNull { col ->
                col.all { other ->
                    val o = rects[other]
                    val xOverlap = minOf(r.right, o.right) - maxOf(r.left, o.left)
                    val yOverlap = minOf(r.bottom, o.bottom) - maxOf(r.top, o.top)
                    val minW = minOf(r.width, o.width).coerceAtLeast(0.001f)
                    xOverlap / minW > 0.45f && yOverlap <= 0.05f * minOf(r.height, o.height)
                }
            }
            if (targetCol != null) targetCol += idx else columns += mutableListOf(idx)
        }
        val orderedCols = if (direction == ReadingDirection.LEFT_TO_RIGHT) {
            columns.sortedBy { col -> col.minOf { rects[it].centerX } }
        } else {
            columns.sortedByDescending { col -> col.maxOf { rects[it].centerX } }
        }
        return orderedCols.flatMap { col -> col.sortedBy { rects[it].centerY } }
    }

    /** Associa balões detectados ao quadro de maior área de interseção e ordena tudo em ordem de leitura. */
    fun assembleLayout(
        pageHash: String,
        rawPanels: List<NormalizedRect>,
        rawBalloons: List<Pair<NormalizedRect, List<Pair<Float, Float>>?>>,
        direction: ReadingDirection,
        detectorTag: String,
        minPanelIntersectionRatio: Float = 0.20f,
    ): PageLayout {
        val sortedPanels = sort(rawPanels.map { it.clamped() }, direction) { it }
        val panelBuckets = Array(sortedPanels.size) { ArrayList<Pair<NormalizedRect, List<Pair<Float, Float>>?>>() }
        val standaloneRaw = ArrayList<Pair<NormalizedRect, List<Pair<Float, Float>>?>>()

        for (item in rawBalloons) {
            val rect = item.first.clamped()
            if (rect.area <= 0f) continue
            var bestIdx = -1
            var bestInter = 0f
            for (i in sortedPanels.indices) {
                val inter = rect.intersectionArea(sortedPanels[i])
                if (inter > bestInter) {
                    bestInter = inter
                    bestIdx = i
                }
            }
            if (bestIdx >= 0 && bestInter / rect.area >= minPanelIntersectionRatio) {
                panelBuckets[bestIdx] += rect to item.second
            } else {
                standaloneRaw += rect to item.second
            }
        }

        val panels = sortedPanels.mapIndexed { pIdx, pBounds ->
            val panelId = "p${pIdx + 1}"
            val orderedBalloons = sort(panelBuckets[pIdx], direction) { it.first }.mapIndexed { bIdx, (bBounds, poly) ->
                BalloonRegion(
                    id = "${panelId}_b${bIdx + 1}",
                    panelId = panelId,
                    bounds = bBounds,
                    polygon = poly,
                    readingOrder = bIdx,
                )
            }
            PanelRegion(id = panelId, bounds = pBounds, readingOrder = pIdx, balloons = orderedBalloons)
        }

        val standalone = sort(standaloneRaw, direction) { it.first }.mapIndexed { bIdx, (bBounds, poly) ->
            BalloonRegion(
                id = "sb${bIdx + 1}",
                panelId = null,
                bounds = bBounds,
                polygon = poly,
                readingOrder = bIdx,
            )
        }
        return PageLayout(pageHash = pageHash, panels = panels, standaloneBalloons = standalone, detectorTag = detectorTag)
    }
}
