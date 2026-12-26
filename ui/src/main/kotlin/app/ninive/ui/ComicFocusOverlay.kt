package app.ninive.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.NavigateBefore
import androidx.compose.material.icons.automirrored.rounded.NavigateNext
import androidx.compose.material.icons.automirrored.rounded.ViewQuilt
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.ninive.core.comic.ComicCameraMath
import app.ninive.core.comic.PanelTapZone
import app.ninive.core.comic.ReaderFocusState
import app.ninive.core.comic.ScreenRect
import app.ninive.core.docs.ComicDoc
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private var lastPanelWheel = 0L

/** Botão no topo do leitor (somente para quadrinhos CBZ/CBR/CB7/CBT) para escolher o modo de foco. */
@Composable
fun ComicModeMenu(r: ReaderState, settings: Settings) {
    var open by remember { mutableStateOf(false) }
    val active = settings.comicFocus != ComicFocusMode.OFF
    val icon = when (settings.comicFocus) {
        ComicFocusMode.BALLOON -> Icons.Rounded.ChatBubbleOutline
        else -> Icons.AutoMirrored.Rounded.ViewQuilt
    }
    Box {
        Tool(
            icon = icon,
            title = "Foco em quadrinhos",
            what = "Ampliar quadros ao tocar ou usar lupa direta nos balões de fala.",
            selected = active,
        ) { open = true }
        DropdownMenu(open, { open = false }) {
            Column(Modifier.width(290.dp).padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Leitura de quadrinhos", style = MaterialTheme.typography.labelLarge, color = pal.soft, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
                ComicFocusMode.entries.forEach { m ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                            open = false
                            r.setComicFocusMode(m)
                        }.padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(settings.comicFocus == m, null)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.label, style = MaterialTheme.typography.bodyMedium)
                            Text(m.what, style = MaterialTheme.typography.bodySmall, color = pal.soft)
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                DropdownMenuItem(
                    text = { Text("Ampliar 1º quadro desta página") },
                    leadingIcon = { Icon(Icons.Rounded.ZoomIn, null) },
                    onClick = {
                        open = false
                        r.startGuidedReading()
                    },
                )
            }
        }
    }
}

/**
 * Camadas interativas e HUD minimalista para PanelFocus e BalloonOverlay (somente arquivos de quadrinhos).
 */
@Composable
fun BoxScope.ComicFocusLayers(r: ReaderState, settings: Settings) {
    if (!r.comicGuidedAvailable) return
    when (val f = r.focus) {
        ReaderFocusState.FullPage -> Unit
        is ReaderFocusState.PanelFocus -> PanelFocusLayer(r, f, settings)
        is ReaderFocusState.BalloonOverlay -> BalloonOverlayLayer(r, f)
    }
}

@Composable
private fun BoxScope.PanelFocusLayer(r: ReaderState, pf: ReaderFocusState.PanelFocus, settings: Settings) {
    val layout = r.comicLayouts[pf.page]
    val panel = layout?.panels?.getOrNull(pf.panelIndex)
    val panelTotal = layout?.panels?.size ?: 1
    val d = LocalDensity.current
    val swipePx = with(d) { 48.dp.toPx() }

    // No modo Rolagem Contínua, exibe o quadro focado recortado em alta resolução sobre fundo escurecido.
    var scrollPanelBmp by remember(pf.page, pf.panelIndex, r.mode, settings.tint) { mutableStateOf<ImageBitmap?>(null) }
    if (r.mode == ViewMode.SCROLL && panel != null) {
        LaunchedEffect(pf.page, pf.panelIndex, settings.tint) {
            val px = r.use { doc -> (doc as? ComicDoc)?.decodeRegion(pf.page, panel.bounds, maxDim = 2000, tint = settings.tint, padding = 0.01f) }
            if (px != null) scrollPanelBmp = withContext(Dispatchers.Default) { r.app.platform.bitmap(px) }
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (r.mode == ViewMode.SCROLL) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.78f)), contentAlignment = Alignment.Center) {
                scrollPanelBmp?.let { bmp ->
                    Image(
                        bmp,
                        null,
                        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 72.dp).clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
        }

        // Camada transparente de gestos do PanelFocus (toque no balão, laterais 20%, centro recolhe, swipe e pinça).
        Box(
            Modifier.fillMaxSize().pointerInput(pf.page, pf.panelIndex, r.rightToLeft, r.mode) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val touch = down.type == PointerType.Touch
                    val start = down.position
                    val rightButton = currentEvent.buttons.isSecondaryPressed
                    var totalDx = 0f
                    var totalDy = 0f
                    var swiped = false
                    var pinchedOut = false
                    var cumZoom = 1f
                    var longTriggered = false

                    fun openBalloonAt(screenPos: Offset, generous: Boolean): Boolean {
                        val lay = r.comicLayouts[pf.page] ?: return false
                        val curPanel = lay.panels.getOrNull(pf.panelIndex) ?: return false
                        val vw = r.readerViewport.first.takeIf { it > 0f } ?: size.width.toFloat()
                        val vh = r.readerViewport.second.takeIf { it > 0f } ?: size.height.toFloat()
                        val norm: Pair<Float, Float>
                        val originOf: (app.ninive.core.comic.NormalizedRect) -> ScreenRect
                        if (r.mode == ViewMode.SCROLL) {
                            val padX = with(d) { 16.dp.toPx() }
                            val padY = with(d) { 72.dp.toPx() }
                            val availW = (vw - 2 * padX).coerceAtLeast(1f)
                            val availH = (vh - 2 * padY).coerceAtLeast(1f)
                            val pageSz = r.size(pf.page)
                            val panelAspect = ((curPanel.bounds.width * pageSz.width) / (curPanel.bounds.height * pageSz.height).coerceAtLeast(1f)).coerceAtLeast(0.1f)
                            var drawW = availW
                            var drawH = drawW / panelAspect
                            if (drawH > availH) {
                                drawH = availH
                                drawW = drawH * panelAspect
                            }
                            val cardL = (vw - drawW) / 2f
                            val cardT = (vh - drawH) / 2f
                            val u = ((screenPos.x - cardL) / drawW).coerceIn(0f, 1f)
                            val v = ((screenPos.y - cardT) / drawH).coerceIn(0f, 1f)
                            norm = (curPanel.bounds.left + u * curPanel.bounds.width) to (curPanel.bounds.top + v * curPanel.bounds.height)
                            originOf = { b ->
                                val bl = cardL + ((b.left - curPanel.bounds.left) / curPanel.bounds.width.coerceAtLeast(0.001f)) * drawW
                                val bt = cardT + ((b.top - curPanel.bounds.top) / curPanel.bounds.height.coerceAtLeast(0.001f)) * drawH
                                val br = cardL + ((b.right - curPanel.bounds.left) / curPanel.bounds.width.coerceAtLeast(0.001f)) * drawW
                                val bb = cardT + ((b.bottom - curPanel.bounds.top) / curPanel.bounds.height.coerceAtLeast(0.001f)) * drawH
                                ScreenRect(bl, bt, br, bb)
                            }
                        } else {
                            val base = r.pageBaseRects[pf.page] ?: return false
                            norm = ComicCameraMath.screenToNormalized(screenPos.x, screenPos.y, base, vw, vh, r.currentCamera) ?: return false
                            originOf = { b -> ComicCameraMath.normalizedToScreen(b, base, vw, vh, r.currentCamera) }
                        }
                        val tol = if (generous) 0.030f else if (touch) 0.015f else 0.010f
                        val hit = ComicCameraMath.hitTestBalloon(curPanel.balloons, norm.first, norm.second, tol, tol)
                            ?: (if (generous) ComicCameraMath.hitTestBalloon(lay.allBalloons(), norm.first, norm.second, tol, tol) else null)
                            ?: return false
                        r.openBalloon(pf.page, hit, pf, originOf(hit.bounds))
                        return true
                    }

                    if (rightButton) {
                        openBalloonAt(start, generous = true)
                        while (true) {
                            val e = awaitPointerEvent()
                            e.changes.forEach { it.consume() }
                            if (e.changes.none { it.pressed }) return@awaitEachGesture
                        }
                    }

                    while (true) {
                        val e = withTimeoutOrNull(if (!swiped && totalDx == 0f && totalDy == 0f) viewConfiguration.longPressTimeoutMillis else 60_000L) {
                            awaitPointerEvent()
                        }
                        if (e == null) {
                            // Toque longo dentro do quadro: tenta ampliar o balão diretamente.
                            if (openBalloonAt(start, generous = true)) longTriggered = true
                            continue
                        }
                        val pressed = e.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            cumZoom *= e.calculateZoom()
                            e.changes.forEach { it.consume() }
                            if (cumZoom < 0.84f && !pinchedOut) {
                                pinchedOut = true
                                r.exitFocus()
                            }
                        } else if (pressed.size == 1) {
                            val c = pressed[0]
                            val step = c.position - c.previousPosition
                            totalDx += step.x
                            totalDy += step.y
                            if (!swiped && abs(totalDx) > viewConfiguration.touchSlop) {
                                c.consume()
                            }
                        }
                        if (pressed.isEmpty()) {
                            if (!pinchedOut && !longTriggered) {
                                if (abs(totalDx) > swipePx && abs(totalDx) > abs(totalDy) * 1.15f) {
                                    swiped = true
                                    val goForward = (totalDx < 0f) != r.rightToLeft
                                    r.stepPanel(goForward)
                                } else if (abs(totalDx) <= viewConfiguration.touchSlop && abs(totalDy) <= viewConfiguration.touchSlop) {
                                    // Faixa extrema lateral (15%) navega quadros de forma confiável mesmo com balão encostado na borda.
                                    val edgeZone = ComicCameraMath.classifyPanelTapZone(start.x, size.width.toFloat(), r.rightToLeft, 0.15f)
                                    if (edgeZone == PanelTapZone.PREV) {
                                        r.stepPanel(false)
                                    } else if (edgeZone == PanelTapZone.NEXT) {
                                        r.stepPanel(true)
                                    } else if (!openBalloonAt(start, generous = false)) {
                                        // Fora de balões: laterais (20%) navegam; centro recolhe para página inteira.
                                        when (ComicCameraMath.classifyPanelTapZone(start.x, size.width.toFloat(), r.rightToLeft, 0.20f)) {
                                            PanelTapZone.PREV -> r.stepPanel(false)
                                            PanelTapZone.NEXT -> r.stepPanel(true)
                                            PanelTapZone.CENTER -> r.exitFocus()
                                        }
                                    }
                                }
                            }
                            break
                        }
                    }
                }
            }.pointerInput(pf.page, pf.panelIndex) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.type != PointerEventType.Scroll) continue
                        val c = e.changes.first()
                        val dy = c.scrollDelta.y
                        c.consume()
                        val now = System.currentTimeMillis()
                        if (dy != 0f && now - lastPanelWheel > 240L) {
                            lastPanelWheel = now
                            r.stepPanel(dy > 0f)
                        }
                    }
                }
            },
        )

        // Cabeçalho compacto escuro (como no protótipo: ← Nínive / Quadro 1 / 4).
        val hudBg = Color(0xD9121722)
        val hudFg = Color(0xFFF2F5FA)
        val hudSoft = Color(0xFFA8B3C7)
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().background(hudBg)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton({ r.exitFocus() }, modifier = Modifier.hint("Voltar à página inteira", shortcut = "Esc")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Voltar à página inteira", tint = hudFg)
            }
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(r.book.title, style = MaterialTheme.typography.titleSmall, color = hudFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Quadro ${pf.panelIndex + 1} / $panelTotal · Página ${pf.page + 1}", style = MaterialTheme.typography.bodySmall, color = hudSoft, maxLines = 1)
            }
            val firstBalloon = panel?.balloons?.firstOrNull()
            if (firstBalloon != null) {
                IconButton(
                    onClick = {
                        val base = r.pageBaseRects[pf.page]
                        val vw = r.readerViewport.first
                        val vh = r.readerViewport.second
                        val origin = if (base != null && vw > 0f && vh > 0f) {
                            ComicCameraMath.normalizedToScreen(firstBalloon.bounds, base, vw, vh, r.currentCamera)
                        } else null
                        r.openBalloon(pf.page, firstBalloon, pf, origin)
                    },
                    modifier = Modifier.hint("Ampliar balão", "Destaca o texto do balão deste quadro.", "B"),
                ) {
                    Icon(Icons.Rounded.ChatBubbleOutline, "Ampliar balão", tint = hudFg)
                }
            }
            IconButton({ r.exitFocus() }, modifier = Modifier.hint("Sair do foco", shortcut = "Esc")) {
                Icon(Icons.Rounded.Close, "Sair do foco", tint = hudFg)
            }
        }

        // Barra flutuante minimalista na base (< 1 / 4 > + botão recolher).
        Row(
            Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(bottom = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.shadow(10.dp, RoundedCornerShape(999.dp))
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xE8161C29))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton({ r.stepPanel(r.rightToLeft) }, modifier = Modifier.size(40.dp).hint("Quadro anterior", shortcut = "←")) {
                    Icon(Icons.AutoMirrored.Rounded.NavigateBefore, "Quadro anterior", tint = hudFg)
                }
                Text(
                    "${pf.panelIndex + 1} / $panelTotal",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = hudFg,
                    modifier = Modifier.padding(horizontal = 10.dp),
                )
                IconButton({ r.stepPanel(!r.rightToLeft) }, modifier = Modifier.size(40.dp).hint("Próximo quadro", shortcut = "→")) {
                    Icon(Icons.AutoMirrored.Rounded.NavigateNext, "Próximo quadro", tint = hudFg)
                }
            }
            IconButton(
                onClick = { r.exitFocus() },
                modifier = Modifier.size(44.dp)
                    .shadow(10.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Color(0xE8161C29))
                    .border(1.dp, Color(0x33FFFFFF), CircleShape)
                    .hint("Página inteira", "Recolhe a câmera para ver a página completa.", "Esc"),
            ) {
                Icon(Icons.Rounded.ZoomOut, "Página inteira", tint = hudFg)
            }
        }
    }
}

@Composable
private fun BoxScope.BalloonOverlayLayer(r: ReaderState, overlay: ReaderFocusState.BalloonOverlay) {
    val d = LocalDensity.current
    val layout = r.comicLayouts[overlay.page]
    val allBalloons = remember(layout) { layout?.allBalloons().orEmpty() }
    val balloonIdx = remember(allBalloons, overlay.balloon.id) { allBalloons.indexOfFirst { it.id == overlay.balloon.id }.coerceAtLeast(0) }
    val fromPanel = overlay.returnState is ReaderFocusState.PanelFocus

    // Animação Hero (Shared-Bounds): nasce na posição do balão na tela e expande com mola suave.
    var revealed by remember(overlay.balloon.id) { mutableStateOf(false) }
    LaunchedEffect(overlay.balloon.id) { revealed = true }
    val progress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
        label = "balloonHero",
    )

    val vw = r.readerViewport.first.takeIf { it > 0f } ?: with(d) { 400.dp.toPx() }
    val vh = r.readerViewport.second.takeIf { it > 0f } ?: with(d) { 700.dp.toPx() }
    val topHudPx = with(d) { 78.dp.toPx() }
    val bottomHudPx = with(d) { 96.dp.toPx() }

    val (cw, ch) = r.balloonCropSize.let { (w, h) ->
        if (w > 0 && h > 0) w to h
        else {
            val ps = r.size(overlay.page)
            (overlay.balloon.bounds.width * ps.width).roundToInt().coerceAtLeast(100) to
                (overlay.balloon.bounds.height * ps.height).roundToInt().coerceAtLeast(80)
        }
    }

    val targetRect = ComicCameraMath.computeBalloonTargetRect(
        cropWidthPx = cw,
        cropHeightPx = ch,
        viewportW = vw,
        viewportH = vh,
        topInset = topHudPx,
        bottomInset = bottomHudPx,
        isDesktop = r.app.platform.isDesktop,
        density = d.density,
        extraScale = overlay.extraScale,
        maxNativeUpscale = 3.5f,
    )
    val startRect = r.balloonOriginScreen ?: ScreenRect(
        targetRect.centerX - targetRect.width * 0.35f,
        targetRect.centerY - targetRect.height * 0.35f,
        targetRect.centerX + targetRect.width * 0.35f,
        targetRect.centerY + targetRect.height * 0.35f,
    )

    val animTargetW by animateFloatAsState(targetRect.width, spring(0.85f, 420f), label = "balloonW")
    val animTargetH by animateFloatAsState(targetRect.height, spring(0.85f, 420f), label = "balloonH")
    val animTargetL = targetRect.centerX - animTargetW / 2f
    val animTargetT = targetRect.centerY - animTargetH / 2f

    val curL = startRect.left + (animTargetL - startRect.left) * progress
    val curT = startRect.top + (animTargetT - startRect.top) * progress
    val curW = (startRect.width + (animTargetW - startRect.width) * progress).coerceAtLeast(32f)
    val curH = (startRect.height + (animTargetH - startRect.height) * progress).coerceAtLeast(32f)

    val swipePx = with(d) { 48.dp.toPx() }
    val shape = RoundedCornerShape(18.dp)
    val cardBorder = if (fromPanel) Color(0xCC7AD7F0) else Color(0xF2FFFFFF)
    val hudBg = Color(0xE0121722)
    val hudFg = Color(0xFFF2F5FA)
    val hudSoft = Color(0xFFA8B3C7)

    Box(Modifier.fillMaxSize()) {
        // Scrim escurecido: tocar fora fecha o destaque do balão.
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.58f * progress))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { r.exitBalloon() },
                ),
        )

        // Card flutuante nítido com o recorte HD do balão.
        Box(
            Modifier
                .offset { IntOffset(curL.roundToInt(), curT.roundToInt()) }
                .size(with(d) { curW.toDp() }, with(d) { curH.toDp() })
                .shadow(24.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
                .clip(shape)
                .background(Color.White)
                .border(2.dp, cardBorder, shape)
                .pointerInput(overlay.balloon.id, r.rightToLeft) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var totalDx = 0f
                        var totalDy = 0f
                        while (true) {
                            val e = awaitPointerEvent()
                            val p = e.changes.firstOrNull { it.id == down.id } ?: break
                            if (!p.pressed) {
                                if (abs(totalDx) > swipePx && abs(totalDx) > abs(totalDy) * 1.15f) {
                                    r.stepBalloon((totalDx < 0f) != r.rightToLeft)
                                }
                                break
                            }
                            val step = p.position - p.previousPosition
                            totalDx += step.x
                            totalDy += step.y
                            p.consume()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val bmp = r.balloonImage
            if (bmp != null) {
                Image(bmp, "Balão ampliado", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } else {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
            }
        }

        // Etiqueta discreta "Balão Ampliado" quando vindo do modo Quadro em Foco (como no protótipo 3).
        if (fromPanel && progress > 0.7f) {
            Row(
                Modifier
                    .offset { IntOffset((curL + curW - with(d) { 142.dp.toPx() }).coerceAtLeast(with(d) { 12.dp.toPx() }).roundToInt(), (curT + curH + with(d) { 8.dp.toPx() }).roundToInt()) }
                    .shadow(8.dp, RoundedCornerShape(999.dp))
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xE6222B3B))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(Icons.Rounded.ZoomIn, null, Modifier.size(14.dp), tint = hudFg)
                Text("Balão Ampliado", style = MaterialTheme.typography.labelSmall, color = hudFg)
            }
        }

        // Cabeçalho superior com A- / A+, TTS opcional (quando houver OCR) e Fechar.
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().background(hudBg)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton({ r.exitBalloon() }, modifier = Modifier.hint("Fechar balão", shortcut = "Esc")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Fechar balão", tint = hudFg)
            }
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(r.book.title, style = MaterialTheme.typography.titleSmall, color = hudFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = if (fromPanel) "Zoom do balão · Texto ampliado" else "Página ${overlay.page + 1} / ${r.pageCount}"
                Text(sub, style = MaterialTheme.typography.bodySmall, color = hudSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = overlay.extraScale > 0.76f) { r.adjustBalloonScale(-0.15f) }
                    .hint("Diminuir balão", shortcut = "-")
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) { Text("A−", style = MaterialTheme.typography.labelLarge, color = if (overlay.extraScale > 0.76f) hudFg else hudSoft, fontWeight = FontWeight.SemiBold) }
            Box(
                Modifier.clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = overlay.extraScale < 1.64f) { r.adjustBalloonScale(+0.15f) }
                    .hint("Aumentar balão", shortcut = "+")
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) { Text("A+", style = MaterialTheme.typography.labelLarge, color = if (overlay.extraScale < 1.64f) hudFg else hudSoft, fontWeight = FontWeight.SemiBold) }
            val ocr = overlay.balloon.ocrText?.takeIf { it.isNotBlank() }
            if (ocr != null && r.app.platform.canSpeak) {
                IconButton({ r.app.platform.speakText(ocr) }, modifier = Modifier.hint("Ouvir fala", "Lê o texto do balão em voz alta.")) {
                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Ouvir fala", tint = hudFg)
                }
            }
            IconButton({ r.exitBalloon() }, modifier = Modifier.hint("Fechar", shortcut = "Esc")) {
                Icon(Icons.Rounded.Close, "Fechar", tint = hudFg)
            }
        }

        // Controles rápidos na base para alternar entre balões ou voltar ao quadro / página inteira.
        Row(
            Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(bottom = 18.dp)
                .shadow(10.dp, RoundedCornerShape(999.dp))
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xEB161C29))
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (allBalloons.size > 1) {
                IconButton({ r.stepBalloon(r.rightToLeft) }, modifier = Modifier.size(40.dp).hint("Balão anterior", shortcut = "←")) {
                    Icon(Icons.AutoMirrored.Rounded.NavigateBefore, "Balão anterior", tint = hudFg)
                }
                Text(
                    "${balloonIdx + 1} / ${allBalloons.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = hudFg,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                IconButton({ r.stepBalloon(!r.rightToLeft) }, modifier = Modifier.size(40.dp).hint("Próximo balão", shortcut = "→")) {
                    Icon(Icons.AutoMirrored.Rounded.NavigateNext, "Próximo balão", tint = hudFg)
                }
            }
            if (fromPanel) {
                IconButton({ r.exitBalloon() }, modifier = Modifier.size(40.dp).hint("Voltar ao quadro")) {
                    Icon(Icons.Rounded.CropFree, "Voltar ao quadro", tint = hudFg)
                }
                IconButton({ r.exitFocus() }, modifier = Modifier.size(40.dp).hint("Voltar à página inteira")) {
                    Icon(Icons.Rounded.Close, "Página inteira", tint = hudFg)
                }
            } else {
                IconButton({ r.exitBalloon() }, modifier = Modifier.size(40.dp).hint("Fechar", shortcut = "Esc")) {
                    Icon(Icons.Rounded.Close, "Fechar", tint = hudFg)
                }
            }
        }
    }
}
