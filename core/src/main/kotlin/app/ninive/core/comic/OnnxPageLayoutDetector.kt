package app.ninive.core.comic

import app.ninive.core.PagePixels
import java.io.Closeable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Transformação Letterbox compartilhada (Kotlin puro) para modelos YOLO (ex.: 640x640):
 * redimensiona preservando a proporção original e preenche as faixas sobressalentes com cinza neutro (114, 114, 114).
 */
data class LetterboxTransform(
    val origWidth: Int,
    val origHeight: Int,
    val targetSize: Int,
    val scale: Float,
    val padX: Float,
    val padY: Float,
) {
    val scaledWidth: Int get() = (origWidth * scale).roundToInt().coerceIn(1, targetSize)
    val scaledHeight: Int get() = (origHeight * scale).roundToInt().coerceIn(1, targetSize)

    /** Converte (cx, cy, w, h) no espaço da entrada letterbox [0..targetSize] para NormalizedRect [0..1] na imagem original. */
    fun unmapToNormalizedRect(cx: Float, cy: Float, w: Float, h: Float): NormalizedRect {
        if (origWidth <= 0 || origHeight <= 0 || scale <= 0f) return NormalizedRect(0f, 0f, 0f, 0f)
        val x1 = ((cx - w / 2f) - padX) / scale / origWidth
        val y1 = ((cy - h / 2f) - padY) / scale / origHeight
        val x2 = ((cx + w / 2f) - padX) / scale / origWidth
        val y2 = ((cy + h / 2f) - padY) / scale / origHeight
        return NormalizedRect(x1, y1, x2, y2).clamped()
    }

    companion object {
        const val PAD_GRAY = 114f / 255f

        fun compute(origWidth: Int, origHeight: Int, targetSize: Int = 640): LetterboxTransform {
            val ow = origWidth.coerceAtLeast(1)
            val oh = origHeight.coerceAtLeast(1)
            val ts = targetSize.coerceAtLeast(32)
            val scale = min(ts.toFloat() / ow, ts.toFloat() / oh)
            val sw = (ow * scale).roundToInt().coerceIn(1, ts)
            val sh = (oh * scale).roundToInt().coerceIn(1, ts)
            val padX = (ts - sw) / 2f
            val padY = (ts - sh) / 2f
            return LetterboxTransform(ow, oh, ts, scale, padX, padY)
        }

        /**
         * Monta o tensor NCHW [1, 3, targetSize, targetSize] em float32 [0..1] (planos R, G, B),
         * aplicando letterbox com interpolação bilinear e preenchimento cinza RGB(114, 114, 114).
         */
        fun preprocessToNchw(pixels: PagePixels, targetSize: Int = 640): Pair<FloatArray, LetterboxTransform> {
            val tf = compute(pixels.width, pixels.height, targetSize)
            val plane = targetSize * targetSize
            val out = FloatArray(3 * plane) { PAD_GRAY }
            val sw = tf.scaledWidth
            val sh = tf.scaledHeight
            val ox = tf.padX.toInt()
            val oy = tf.padY.toInt()
            val srcW = pixels.width
            val srcH = pixels.height
            val src = pixels.argb

            for (y in 0 until sh) {
                val fy = (y + 0.5f) / tf.scale - 0.5f
                val y0 = fy.toInt().coerceIn(0, srcH - 1)
                val y1 = (y0 + 1).coerceIn(0, srcH - 1)
                val wy = (fy - y0).coerceIn(0f, 1f)
                val row0 = y0 * srcW
                val row1 = y1 * srcW
                val dstRow = (oy + y) * targetSize + ox

                for (x in 0 until sw) {
                    val fx = (x + 0.5f) / tf.scale - 0.5f
                    val x0 = fx.toInt().coerceIn(0, srcW - 1)
                    val x1 = (x0 + 1).coerceIn(0, srcW - 1)
                    val wx = (fx - x0).coerceIn(0f, 1f)

                    val c00 = src[row0 + x0]
                    val c10 = src[row0 + x1]
                    val c01 = src[row1 + x0]
                    val c11 = src[row1 + x1]

                    val invWx = 1f - wx
                    val invWy = 1f - wy
                    val w00 = invWx * invWy
                    val w10 = wx * invWy
                    val w01 = invWx * wy
                    val w11 = wx * wy

                    val r = (((c00 ushr 16) and 0xFF) * w00 + ((c10 ushr 16) and 0xFF) * w10 + ((c01 ushr 16) and 0xFF) * w01 + ((c11 ushr 16) and 0xFF) * w11) / 255f
                    val g = (((c00 ushr 8) and 0xFF) * w00 + ((c10 ushr 8) and 0xFF) * w10 + ((c01 ushr 8) and 0xFF) * w01 + ((c11 ushr 8) and 0xFF) * w11) / 255f
                    val b = ((c00 and 0xFF) * w00 + (c10 and 0xFF) * w10 + (c01 and 0xFF) * w01 + (c11 and 0xFF) * w11) / 255f

                    val dstIdx = dstRow + x
                    out[dstIdx] = r
                    out[plane + dstIdx] = g
                    out[2 * plane + dstIdx] = b
                }
            }
            return out to tf
        }
    }
}

/** Configuração de inferência e mapeamento de classes para modelos YOLOv8/YOLOv11 (inclusive -seg futuro). */
data class YoloConfig(
    val inputSize: Int = 640,
    val panelClassId: Int = 0,
    val balloonClassId: Int = 1,
    val textBlockClassId: Int? = null,
    val panelThreshold: Float = 0.40f,
    val balloonThreshold: Float = 0.30f,
    val iouThreshold: Float = 0.45f,
    val maskChannels: Int = 0,
)

data class YoloDetection(
    val classId: Int,
    val score: Float,
    val bounds: NormalizedRect,
    val maskCoeffs: FloatArray? = null,
)

/** Saída bruta da sessão ONNX (tensor principal `[1, 4 + C (+ M), N]` e protótipos opcionais de `-seg`). */
class OnnxTensorOutput(
    val data: FloatArray,
    val shape: LongArray,
    val maskProto: FloatArray? = null,
    val maskProtoShape: LongArray? = null,
)

/** Contrato multiplataforma executado no Android (onnxruntime-android) e Desktop (onnxruntime JVM). */
interface OnnxSessionRunner : Closeable {
    val isModelAvailable: Boolean
    val modelTag: String get() = "onnx-v1"
    suspend fun run(inputNchw: FloatArray, inputSize: Int): OnnxTensorOutput?
}

/** Pós-processamento YOLO em Kotlin puro: decodificação `[1, 4 + C, N]`, filtro por limiar, NMS por classe e associação. */
object YoloPostProcessor {

    fun decode(output: OnnxTensorOutput, letterbox: LetterboxTransform, config: YoloConfig): List<YoloDetection> {
        val shape = output.shape
        if (shape.size != 3 || shape[0] <= 0L) return emptyList()
        val dim1 = shape[1].toInt()
        val dim2 = shape[2].toInt()
        if (dim1 <= 4 || dim2 <= 0) return emptyList()

        // Padrão YOLOv8/v11: [1, 4 + C + M, N] onde dim1 << dim2; aceita também transposto [1, N, 4 + C + M].
        val channelsFirst = dim1 <= dim2
        val channels = if (channelsFirst) dim1 else dim2
        val anchors = if (channelsFirst) dim2 else dim1
        val numClasses = channels - 4 - config.maskChannels
        if (numClasses <= 0) return emptyList()
        if (output.data.size < channels * anchors) return emptyList()

        fun value(ch: Int, anchor: Int): Float =
            if (channelsFirst) output.data[ch * anchors + anchor] else output.data[anchor * channels + ch]

        val raw = ArrayList<YoloDetection>()
        for (a in 0 until anchors) {
            var bestClass = -1
            var bestScore = 0f
            for (c in 0 until numClasses) {
                val s = value(4 + c, a)
                if (s > bestScore) {
                    bestScore = s
                    bestClass = c
                }
            }
            val threshold = when (bestClass) {
                config.panelClassId -> config.panelThreshold
                config.balloonClassId, config.textBlockClassId -> config.balloonThreshold
                else -> continue
            }
            if (bestScore < threshold) continue

            var cx = value(0, a)
            var cy = value(1, a)
            var bw = value(2, a)
            var bh = value(3, a)
            // Alguns modelos exportados devolvem coordenadas normalizadas [0..1] em vez de [0..inputSize].
            if (bw <= 1.0f && bh <= 1.0f && cx <= 1.0f && cy <= 1.0f) {
                cx *= letterbox.targetSize
                cy *= letterbox.targetSize
                bw *= letterbox.targetSize
                bh *= letterbox.targetSize
            }
            if (bw <= 1f || bh <= 1f) continue
            val rect = letterbox.unmapToNormalizedRect(cx, cy, bw, bh)
            if (rect.width < 0.01f || rect.height < 0.01f) continue

            val coeffs = if (config.maskChannels > 0) {
                FloatArray(config.maskChannels) { m -> value(4 + numClasses + m, a) }
            } else {
                null
            }
            raw += YoloDetection(bestClass, bestScore, rect, coeffs)
        }
        return nms(raw, config.iouThreshold)
    }

    /** Non-Maximum Suppression por classe em Kotlin puro (< 1 ms). */
    fun nms(detections: List<YoloDetection>, iouThreshold: Float = 0.45f): List<YoloDetection> {
        if (detections.size <= 1) return detections
        val kept = ArrayList<YoloDetection>(detections.size)
        for ((_, group) in detections.groupBy { it.classId }) {
            val ordered = group.sortedByDescending { it.score }
            val suppressed = BooleanArray(ordered.size)
            for (i in ordered.indices) {
                if (suppressed[i]) continue
                val current = ordered[i]
                kept += current
                for (j in (i + 1) until ordered.size) {
                    if (!suppressed[j] && current.bounds.iou(ordered[j].bounds) > iouThreshold) {
                        suppressed[j] = true
                    }
                }
            }
        }
        return kept
    }

    fun buildLayout(
        detections: List<YoloDetection>,
        pageHash: String,
        direction: ReadingDirection,
        config: YoloConfig,
        detectorTag: String,
        polygonRefiner: ((NormalizedRect) -> List<Pair<Float, Float>>?)? = null,
    ): PageLayout {
        val panels = detections
            .filter { it.classId == config.panelClassId && it.bounds.area >= 0.02f }
            .map { it.bounds }
        val balloons = detections
            .filter { it.classId == config.balloonClassId || (config.textBlockClassId != null && it.classId == config.textBlockClassId) }
            .map { d -> d.bounds to polygonRefiner?.invoke(d.bounds) }
        return ReadingOrderSorter.assembleLayout(
            pageHash = pageHash,
            rawPanels = panels,
            rawBalloons = balloons,
            direction = direction,
            detectorTag = detectorTag,
        )
    }
}

/**
 * Estratégia 2 (Fase 2 — ONNX Runtime):
 * Executa inferência YOLOv8/YOLOv11 quando o modelo `.onnx` está disponível e delega automaticamente
 * para [HeuristicPageLayoutDetector] caso o arquivo ainda não exista ou não retorne quadros válidos.
 */
class OnnxPageLayoutDetector(
    private val runner: OnnxSessionRunner?,
    private val config: YoloConfig = YoloConfig(),
    private val fallback: HeuristicPageLayoutDetector = HeuristicPageLayoutDetector(),
) : PageLayoutDetector {

    override val tag: String
        get() = if (runner?.isModelAvailable == true) "${runner.modelTag}+${fallback.tag}-r2" else fallback.tag

    override suspend fun detect(
        pixels: PagePixels,
        pageHash: String,
        direction: ReadingDirection,
    ): PageLayout {
        val activeRunner = runner?.takeIf { it.isModelAvailable }
            ?: return fallback.detect(pixels, pageHash, direction)

        val (nchw, letterbox) = LetterboxTransform.preprocessToNchw(pixels, config.inputSize)
        val output = runCatching { activeRunner.run(nchw, config.inputSize) }.getOrNull()
            ?: return fallback.detect(pixels, pageHash, direction)

        val detections = YoloPostProcessor.decode(output, letterbox, config)
        val layout = YoloPostProcessor.buildLayout(
            detections = detections,
            pageHash = pageHash,
            direction = direction,
            config = config,
            detectorTag = tag,
            polygonRefiner = { rect -> HeuristicPageLayoutDetector.refineBalloonPolygon(pixels, rect) },
        )

        if (layout.panels.isNotEmpty()) {
            val aspect = pixels.width.toFloat() / pixels.height.coerceAtLeast(1)
            // Página dupla splash (landscape) com apenas 1 quadro inteiro: divide em metade esquerda/direita para leitura confortável no celular.
            val finalPanels = if (layout.panels.size == 1 && !layout.hasGuidedPanels && aspect > 1.15f) {
                listOf(NormalizedRect(0f, 0f, 0.50f, 1f), NormalizedRect(0.50f, 0f, 1f, 1f))
            } else {
                layout.panels.map { it.bounds }
            }
            val onnxBalloons = layout.allBalloons().map { it.bounds to it.polygon }
            // Complementa com legendas retangulares/balões pequenos de borda nítida que o modelo 640x640 possa ter pulado.
            val supplements = fallback.detectStrictBalloons(pixels)
            val mergedBalloons = mergeBalloons(onnxBalloons, supplements)
            return ReadingOrderSorter.assembleLayout(
                pageHash = pageHash,
                rawPanels = finalPanels,
                rawBalloons = mergedBalloons,
                direction = direction,
                detectorTag = tag,
            )
        }

        // Fallback automático se o ONNX não retornou quadros: mantém eventuais balões detectados pelo ONNX.
        val heuristic = fallback.detect(pixels, pageHash, direction)
        val onnxBalloons = layout.allBalloons().map { it.bounds to it.polygon }
        return if (onnxBalloons.isNotEmpty()) {
            ReadingOrderSorter.assembleLayout(
                pageHash = pageHash,
                rawPanels = heuristic.panels.map { it.bounds },
                rawBalloons = mergeBalloons(onnxBalloons, heuristic.allBalloons().map { it.bounds to it.polygon }),
                direction = direction,
                detectorTag = tag,
            )
        } else {
            heuristic
        }
    }

    /**
     * Passada em alta resolução diretamente sobre o recorte do quadro focado:
     * recupera balões e legendas pequenos que ficavam minúsculos na página inteira 640x640.
     */
    override suspend fun detectBalloonsInPanel(
        panelPixels: PagePixels,
        panelBounds: NormalizedRect,
    ): List<Pair<NormalizedRect, List<Pair<Float, Float>>?>> {
        val localBalloons = ArrayList<Pair<NormalizedRect, List<Pair<Float, Float>>?>>()
        val activeRunner = runner?.takeIf { it.isModelAvailable }
        if (activeRunner != null) {
            val (nchw, letterbox) = LetterboxTransform.preprocessToNchw(panelPixels, config.inputSize)
            val output = runCatching { activeRunner.run(nchw, config.inputSize) }.getOrNull()
            if (output != null) {
                val cropConfig = config.copy(balloonThreshold = minOf(config.balloonThreshold, 0.25f))
                val dets = YoloPostProcessor.decode(output, letterbox, cropConfig)
                for (d in dets) {
                    if (d.classId == config.balloonClassId || (config.textBlockClassId != null && d.classId == config.textBlockClassId)) {
                        // Descarta caixa degenerada quase do tamanho do quadro inteiro (falso positivo de recorte).
                        if (d.bounds.area <= 0.72f) {
                            localBalloons += d.bounds to HeuristicPageLayoutDetector.refineBalloonPolygon(panelPixels, d.bounds)
                        }
                    }
                }
            }
        }
        val strict = fallback.detectStrictBalloons(panelPixels)
        val merged = mergeBalloons(localBalloons, strict)
        return merged.map { (r, poly) ->
            val mappedRect = NormalizedRect(
                left = panelBounds.left + r.left * panelBounds.width,
                top = panelBounds.top + r.top * panelBounds.height,
                right = panelBounds.left + r.right * panelBounds.width,
                bottom = panelBounds.top + r.bottom * panelBounds.height,
            ).clamped()
            val mappedPoly = poly?.map { (x, y) ->
                (panelBounds.left + x * panelBounds.width).coerceIn(0f, 1f) to
                    (panelBounds.top + y * panelBounds.height).coerceIn(0f, 1f)
            }
            mappedRect to mappedPoly
        }
    }

    private fun mergeBalloons(
        primary: List<Pair<NormalizedRect, List<Pair<Float, Float>>?>>,
        extra: List<Pair<NormalizedRect, List<Pair<Float, Float>>?>>,
    ): List<Pair<NormalizedRect, List<Pair<Float, Float>>?>> {
        if (extra.isEmpty()) return primary
        val out = ArrayList(primary)
        for (cand in extra) {
            val r = cand.first
            val overlaps = out.any { (ex, _) ->
                ex.iou(r) > 0.22f ||
                    (r.area > 0f && r.intersectionArea(ex) / r.area > 0.55f) ||
                    (ex.area > 0f && ex.intersectionArea(r) / ex.area > 0.55f)
            }
            if (!overlaps) out += cand
        }
        return out
    }
}
