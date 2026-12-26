package app.ninive.core.comic

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Retângulo em pixels na tela/viewport. */
data class ScreenRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

/** Transformação de câmera aplicada em torno do centro da viewport (compatível com graphicsLayer). */
data class CameraTransform(val scale: Float = 1f, val offsetX: Float = 0f, val offsetY: Float = 0f) {
    companion object {
        val Identity = CameraTransform(1f, 0f, 0f)
    }
}

/** Sub-região em pixels absolutos da imagem original para recorte nítido. */
data class PixelCrop(val x: Int, val y: Int, val width: Int, val height: Int)

enum class PanelTapZone { PREV, CENTER, NEXT }

/** Matemática de câmera, conversão tela <-> página normalizada, hit-testing e cálculo de recorte HD. */
object ComicCameraMath {

    /**
     * Converte um toque/clique na tela (screenX, screenY) para coordenadas normalizadas [0..1] da página,
     * desfazendo a transformação da câmera centrada na viewport (pivot = viewport/2).
     */
    fun screenToNormalized(
        screenX: Float,
        screenY: Float,
        imageRect: ScreenRect,
        viewportW: Float,
        viewportH: Float,
        camera: CameraTransform = CameraTransform.Identity,
    ): Pair<Float, Float>? {
        if (imageRect.width <= 0f || imageRect.height <= 0f || camera.scale <= 0f) return null
        val pivotX = viewportW / 2f
        val pivotY = viewportH / 2f
        val baseX = (screenX - camera.offsetX - pivotX) / camera.scale + pivotX
        val baseY = (screenY - camera.offsetY - pivotY) / camera.scale + pivotY
        val nx = (baseX - imageRect.left) / imageRect.width
        val ny = (baseY - imageRect.top) / imageRect.height
        return nx to ny
    }

    /** Projeta um retângulo normalizado da página para coordenadas de tela considerando a câmera atual. */
    fun normalizedToScreen(
        rect: NormalizedRect,
        imageRect: ScreenRect,
        viewportW: Float,
        viewportH: Float,
        camera: CameraTransform = CameraTransform.Identity,
    ): ScreenRect {
        val pivotX = viewportW / 2f
        val pivotY = viewportH / 2f
        fun mapX(nx: Float) = pivotX + ((imageRect.left + nx * imageRect.width) - pivotX) * camera.scale + camera.offsetX
        fun mapY(ny: Float) = pivotY + ((imageRect.top + ny * imageRect.height) - pivotY) * camera.scale + camera.offsetY
        return ScreenRect(mapX(rect.left), mapY(rect.top), mapX(rect.right), mapY(rect.bottom))
    }

    /**
     * Calcula escala e translação para enquadrar [panel] dentro da viewport com margem de respiro [margin]
     * (padrão 0.92), respeitando [topInset] e [bottomInset] das barras/controles.
     */
    fun computePanelCamera(
        panel: NormalizedRect,
        imageRect: ScreenRect,
        viewportW: Float,
        viewportH: Float,
        margin: Float = 0.92f,
        topInset: Float = 0f,
        bottomInset: Float = 0f,
        minScale: Float = 1.0f,
        maxScale: Float = 6.0f,
    ): CameraTransform {
        val pw = panel.width * imageRect.width
        val ph = panel.height * imageRect.height
        if (pw <= 1f || ph <= 1f || viewportW <= 1f || viewportH <= 1f) return CameraTransform.Identity
        val safeH = (viewportH - topInset - bottomInset).coerceAtLeast(viewportH * 0.45f)
        val targetScale = minOf((viewportW * margin) / pw, (safeH * margin) / ph).coerceIn(minScale, maxScale)

        val panelCenterX = imageRect.left + panel.centerX * imageRect.width
        val panelCenterY = imageRect.top + panel.centerY * imageRect.height
        val targetCenterX = viewportW / 2f
        val targetCenterY = topInset + safeH / 2f

        val pivotX = viewportW / 2f
        val pivotY = viewportH / 2f
        val offsetX = (targetCenterX - pivotX) - (panelCenterX - pivotX) * targetScale
        val offsetY = (targetCenterY - pivotY) - (panelCenterY - pivotY) * targetScale
        return CameraTransform(targetScale, offsetX, offsetY)
    }

    /**
     * Combina a câmera base do quadro focado com zoom extra ([extraZoom] >= 1f) e deslocamento ([panX], [panY])
     * dentro do quadro, mantendo a mesma representação [CameraTransform] (pivot no centro da viewport)
     * para que [screenToNormalized] e [normalizedToScreen] continuem exatos.
     */
    fun applyPanelExtraZoom(
        baseCam: CameraTransform,
        extraZoom: Float,
        panX: Float,
        panY: Float,
        viewportH: Float,
        topInset: Float = 0f,
        bottomInset: Float = 0f,
    ): CameraTransform {
        val z = extraZoom.coerceIn(1f, 5f)
        if (z <= 1.001f && abs(panX) < 0.5f && abs(panY) < 0.5f) return baseCam
        val safeH = (viewportH - topInset - bottomInset).coerceAtLeast(viewportH * 0.45f)
        val anchorY = topInset + safeH / 2f
        val pivotY = viewportH / 2f
        val dy = pivotY - anchorY
        return CameraTransform(
            scale = baseCam.scale * z,
            offsetX = baseCam.offsetX * z + panX,
            offsetY = (baseCam.offsetY + dy) * z - dy + panY,
        )
    }

    /** Limita o deslocamento [panX]/[panY] dentro de um quadro ampliado para não perder o quadro fora da tela. */
    fun clampPanelPan(
        panel: NormalizedRect,
        imageRect: ScreenRect,
        baseCam: CameraTransform,
        extraZoom: Float,
        panX: Float,
        panY: Float,
        viewportW: Float,
        viewportH: Float,
        topInset: Float = 0f,
        bottomInset: Float = 0f,
    ): Pair<Float, Float> {
        val z = extraZoom.coerceIn(1f, 5f)
        if (z <= 1.001f) return 0f to 0f
        val safeH = (viewportH - topInset - bottomInset).coerceAtLeast(viewportH * 0.45f)
        val scaledW = panel.width * imageRect.width * baseCam.scale * z
        val scaledH = panel.height * imageRect.height * baseCam.scale * z
        val maxX = maxOf(0f, (scaledW - viewportW * 0.92f) / 2f)
        val maxY = maxOf(0f, (scaledH - safeH * 0.92f) / 2f)
        return panX.coerceIn(-maxX, maxX) to panY.coerceIn(-maxY, maxY)
    }

    /**
     * Calcula o recorte em pixels absolutos da imagem original com margem de segurança (~4%)
     * para não cortar a borda nem a ponta do rabicho do balão.
     */
    fun computeBalloonCropPixels(
        bounds: NormalizedRect,
        origWidth: Int,
        origHeight: Int,
        paddingFraction: Float = 0.04f,
    ): PixelCrop {
        if (origWidth <= 0 || origHeight <= 0) return PixelCrop(0, 0, 0, 0)
        val b = bounds.clamped()
        val bw = b.width * origWidth
        val bh = b.height * origHeight
        val padX = maxOf(bw * paddingFraction, minOf(origWidth * 0.008f, 12f))
        val padY = maxOf(bh * paddingFraction, minOf(origHeight * 0.008f, 12f))
        val x0 = (b.left * origWidth - padX).roundToInt().coerceIn(0, origWidth - 1)
        val y0 = (b.top * origHeight - padY).roundToInt().coerceIn(0, origHeight - 1)
        val x1 = (b.right * origWidth + padX).roundToInt().coerceIn(x0 + 1, origWidth)
        val y1 = (b.bottom * origHeight + padY).roundToInt().coerceIn(y0 + 1, origHeight)
        return PixelCrop(x0, y0, x1 - x0, y1 - y0)
    }

    /**
     * Calcula o retângulo final do card de balão magnificado na tela, respeitando retrato/paisagem,
     * margem segura, escala A-/A+ e limite máximo de ampliação (3.5x) contra serrilhado extremo.
     */
    fun computeBalloonTargetRect(
        cropWidthPx: Int,
        cropHeightPx: Int,
        viewportW: Float,
        viewportH: Float,
        topInset: Float,
        bottomInset: Float,
        isDesktop: Boolean,
        density: Float,
        extraScale: Float = 1.0f,
        maxNativeUpscale: Float = 3.5f,
    ): ScreenRect {
        val safeW = (viewportW * 0.94f).coerceAtLeast(100f)
        val safeH = ((viewportH - topInset - bottomInset) * 0.78f).coerceAtLeast(100f)
        val cw = cropWidthPx.coerceAtLeast(1).toFloat()
        val ch = cropHeightPx.coerceAtLeast(1).toFloat()
        val aspect = cw / ch

        val baseMaxW = if (isDesktop || viewportW > viewportH * 1.15f) {
            minOf(540f * density * extraScale, minOf(680f * density, viewportW * 0.84f))
        } else {
            minOf(viewportW * 0.86f * extraScale, viewportW * 0.94f)
        }
        val capW = minOf(baseMaxW, maxOf(cw * maxNativeUpscale, 180f * density))
        val capH = minOf(safeH, maxOf(ch * maxNativeUpscale, 120f * density))

        var w = minOf(capW, safeW)
        var h = w / aspect
        if (h > capH) {
            h = capH
            w = h * aspect
        }
        val cx = viewportW / 2f
        val cy = topInset + (viewportH - topInset - bottomInset) / 2f
        return ScreenRect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    /** Hit-test de balões: prioriza acerto direto (menor área se sobrepostos), depois tolerância de toque. */
    fun hitTestBalloon(
        balloons: List<BalloonRegion>,
        nx: Float,
        ny: Float,
        toleranceX: Float = 0.025f,
        toleranceY: Float = 0.025f,
    ): BalloonRegion? {
        if (balloons.isEmpty()) return null
        val direct = balloons.filter { it.bounds.contains(nx, ny) }
        if (direct.isNotEmpty()) return direct.minByOrNull { it.bounds.area }
        if (toleranceX <= 0f && toleranceY <= 0f) return null
        val near = balloons.filter { it.bounds.contains(nx, ny, toleranceX, toleranceY) }
        return near.minByOrNull { hypot((it.bounds.centerX - nx).toDouble(), (it.bounds.centerY - ny).toDouble()) }
    }

    /** Hit-test de quadros: retorna o índice em [panels] ou null. */
    fun hitTestPanel(
        panels: List<PanelRegion>,
        nx: Float,
        ny: Float,
        tolerance: Float = 0.012f,
    ): Int? {
        if (panels.isEmpty()) return null
        val direct = panels.withIndex().filter { it.value.bounds.contains(nx, ny) }
        if (direct.isNotEmpty()) return direct.minByOrNull { it.value.bounds.area }?.index
        val near = panels.withIndex().filter { it.value.bounds.contains(nx, ny, tolerance, tolerance) }
        return near.minByOrNull {
            val b = it.value.bounds
            abs(b.centerX - nx) + abs(b.centerY - ny)
        }?.index
    }

    /** Classifica toque fora de balões no modo PanelFocus: 20% laterais navegam, centro recolhe. */
    fun classifyPanelTapZone(
        screenX: Float,
        viewportW: Float,
        rightToLeft: Boolean,
        edgeFraction: Float = 0.20f,
    ): PanelTapZone {
        if (viewportW <= 0f) return PanelTapZone.CENTER
        val ratio = screenX / viewportW
        return when {
            ratio < edgeFraction -> if (rightToLeft) PanelTapZone.NEXT else PanelTapZone.PREV
            ratio > 1f - edgeFraction -> if (rightToLeft) PanelTapZone.PREV else PanelTapZone.NEXT
            else -> PanelTapZone.CENTER
        }
    }
}
