package app.ninive.core.comic

import kotlinx.serialization.Serializable

/** Retângulo em coordenadas normalizadas da página (0f..1f). */
@Serializable
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val area: Float get() = width * height
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun contains(nx: Float, ny: Float): Boolean = nx in left..right && ny in top..bottom

    fun contains(nx: Float, ny: Float, marginX: Float, marginY: Float): Boolean =
        nx in (left - marginX)..(right + marginX) && ny in (top - marginY)..(bottom + marginY)

    fun clamped(): NormalizedRect {
        val l = left.coerceIn(0f, 1f)
        val t = top.coerceIn(0f, 1f)
        val r = right.coerceIn(l, 1f)
        val b = bottom.coerceIn(t, 1f)
        return NormalizedRect(l, t, r, b)
    }

    fun padded(fraction: Float): NormalizedRect {
        val px = width * fraction
        val py = height * fraction
        return NormalizedRect(left - px, top - py, right + px, bottom + py).clamped()
    }

    fun intersectionArea(other: NormalizedRect): Float {
        val ix0 = maxOf(left, other.left)
        val iy0 = maxOf(top, other.top)
        val ix1 = minOf(right, other.right)
        val iy1 = minOf(bottom, other.bottom)
        if (ix1 <= ix0 || iy1 <= iy0) return 0f
        return (ix1 - ix0) * (iy1 - iy0)
    }

    fun iou(other: NormalizedRect): Float {
        val inter = intersectionArea(other)
        if (inter <= 0f) return 0f
        val union = area + other.area - inter
        return if (union <= 0f) 0f else inter / union
    }
}

@Serializable
data class BalloonRegion(
    val id: String,
    val panelId: String?,
    val bounds: NormalizedRect,
    val polygon: List<Pair<Float, Float>>? = null,
    val readingOrder: Int,
    val ocrText: String? = null,
)

@Serializable
data class PanelRegion(
    val id: String,
    val bounds: NormalizedRect,
    val readingOrder: Int,
    val balloons: List<BalloonRegion> = emptyList(),
)

@Serializable
data class PageLayout(
    val pageHash: String,
    val panels: List<PanelRegion>,
    val standaloneBalloons: List<BalloonRegion> = emptyList(),
    val detectorTag: String = "heuristic",
) {
    /** Só ativa foco automático de quadros quando há mais de um quadro ou um quadro menor que a página inteira. */
    val hasGuidedPanels: Boolean
        get() = panels.size >= 2 || (panels.size == 1 && panels[0].bounds.area < 0.85f)

    fun allBalloons(): List<BalloonRegion> {
        val out = ArrayList<BalloonRegion>()
        val seen = HashSet<String>()
        for (p in panels) {
            for (b in p.balloons) if (seen.add(b.id)) out += b
        }
        for (b in standaloneBalloons) if (seen.add(b.id)) out += b
        return out
    }
}

enum class ReadingDirection { LEFT_TO_RIGHT, RIGHT_TO_LEFT }

sealed interface ReaderFocusState {
    data object FullPage : ReaderFocusState
    data class PanelFocus(val page: Int, val panelIndex: Int) : ReaderFocusState
    data class BalloonOverlay(
        val page: Int,
        val balloon: BalloonRegion,
        val returnState: ReaderFocusState,
        val extraScale: Float = 1.0f,
    ) : ReaderFocusState
}
