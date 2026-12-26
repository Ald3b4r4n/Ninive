package app.ninive.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.NavigateBefore
import androidx.compose.material.icons.automirrored.rounded.NavigateNext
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
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private var lastPanelWheel = 0L

/**
 * Botão direto no topo do leitor (somente CBZ/CBR/CB7/CBT):
 * 1 toque liga ou desliga o modo Quadros e Balões imediatamente.
 */
@Composable
fun ComicModeButton(r: ReaderState, settings: Settings) {
    val active = settings.comicFocus != ComicFocusMode.OFF
    Tool(
        icon = Icons.Rounded.CenterFocusStrong,
        title = if (active) "Desligar modo quadros e balões" else "Ligar modo quadros e balões",
        what = if (active) "Toque para voltar à leitura normal de página inteira." else "Toque para ampliar quadros e balões ao tocar na página.",
        shortcut = "G",
        selected = active,
    ) {
        if (active) {
            r.setComicFocusMode(ComicFocusMode.OFF)
            r.app.message("Modo quadros e balões desligado")
        } else {
            r.setComicFocusMode(ComicFocusMode.GUIDED)
            r.app.message("Modo quadros e balões ligado — toque em um quadro")
        }
    }
}

/**
 * Botão discreto flutuante para trazer as barras de volta quando estiverem ocultas em página inteira de HQ,
 * garantindo que o menu nunca fique inacessível mesmo se a página estiver coberta de quadros.
 */
@Composable
fun BoxScope.ComicShowBarsHandle(r: ReaderState) {
    if (!r.comicGuidedAvailable || r.bars || r.editing || r.inComicFocus) return
    IconButton(
        onClick = { r.bars = true },
        modifier = Modifier.align(Alignment.TopEnd)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End))
            .padding(top = 8.dp, end = 10.dp)
            .size(40.dp)
            .shadow(6.dp, CircleShape)
            .clip(CircleShape)
            .background(pal.card.copy(alpha = 0.88f))
            .border(1.dp, pal.line, CircleShape)
            .hint("Mostrar menu", "Exibe a barra superior e os controles do leitor."),
    ) {
        Icon(Icons.Rounded.KeyboardArrowDown, "Mostrar menu", tint = pal.ink)
    }
}

/**
 * Camadas interativas e HUD simples para PanelFocus e BalloonOverlay (somente arquivos de quadrinhos).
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

    // Dica curta exibida apenas uma vez na sessão e dispensada automaticamente após alguns segundos ou ao interagir.
    var showTip by remember { mutableStateOf(!r.comicHintDismissed) }
    LaunchedEffect(showTip) {
        if (showTip) {
            delay(4500)
            showTip = false
            r.comicHintDismissed = true
        }
    }
    fun dismissTip() {
        if (showTip) showTip = false
        r.comicHintDismissed = true
    }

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
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.86f)), contentAlignment = Alignment.Center) {
                scrollPanelBmp?.let { bmp ->
                    Image(
                        bmp,
                        null,
                        Modifier.fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 72.dp)
                            .graphicsLayer {
                                scaleX = r.panelZoom
                                scaleY = r.panelZoom
                                translationX = r.panelPan.x
                                translationY = r.panelPan.y
                            }
                            .clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
        }

        // Gestos dentro do quadro em foco:
        // - Pinça para abrir ou toque duplo: dá zoom livre dentro do quadro (até 4,5x).
        // - Com zoom > 1x: arrastar com 1 dedo (ou mouse) move pelo quadro em qualquer direção.
        // - Sem zoom (1x): deslize/laterais trocam quadro, pinça para fechar ou toque no centro saem.
        // - Toque em um balão/legenda (com ou sem zoom): amplia o balão em alta resolução.
        Box(
            Modifier.fillMaxSize().pointerInput(pf.page, pf.panelIndex, r.rightToLeft, r.mode) {
                var lastUpTime = 0L
                var lastUpPos = Offset.Zero
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val touch = down.type == PointerType.Touch
                    val start = down.position
                    val rightButton = currentEvent.buttons.isSecondaryPressed
                    val vw = r.readerViewport.first.takeIf { it > 0f } ?: size.width.toFloat()
                    val vh = r.readerViewport.second.takeIf { it > 0f } ?: size.height.toFloat()
                    val safeH = (vh - r.panelHudInsets.first - r.panelHudInsets.second).coerceAtLeast(vh * 0.45f)
                    val anchorCenter = Offset(vw / 2f, r.panelHudInsets.first + safeH / 2f)

                    // Toque duplo: amplia no ponto tocado dentro do quadro ou volta a 1x.
                    if (!rightButton && down.uptimeMillis - lastUpTime < viewConfiguration.doubleTapTimeoutMillis &&
                        (start - lastUpPos).getDistance() < 48.dp.toPx()
                    ) {
                        lastUpTime = 0L
                        down.consume()
                        dismissTip()
                        r.panelDoubleTap(start - anchorCenter)
                        while (true) {
                            val e = awaitPointerEvent()
                            e.changes.forEach { it.consume() }
                            if (e.changes.none { it.pressed }) return@awaitEachGesture
                        }
                    }

                    var totalDx = 0f
                    var totalDy = 0f
                    var moved = false
                    var panning = false
                    var pinched = false
                    var pinchedOut = false
                    var cumZoom = 1f
                    var longTriggered = false
                    val startedZoomed = r.panelZoom > 1.03f

                    fun openBalloonAt(screenPos: Offset, generous: Boolean): Boolean {
                        val lay = r.comicLayouts[pf.page] ?: return false
                        val curPanel = lay.panels.getOrNull(pf.panelIndex) ?: return false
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
                            val cardCx = vw / 2f
                            val cardCy = vh / 2f
                            val unzoomX = (screenPos.x - r.panelPan.x - cardCx) / r.panelZoom + cardCx
                            val unzoomY = (screenPos.y - r.panelPan.y - cardCy) / r.panelZoom + cardCy
                            val cardL = (vw - drawW) / 2f
                            val cardT = (vh - drawH) / 2f
                            val u = ((unzoomX - cardL) / drawW).coerceIn(0f, 1f)
                            val v = ((unzoomY - cardT) / drawH).coerceIn(0f, 1f)
                            norm = (curPanel.bounds.left + u * curPanel.bounds.width) to (curPanel.bounds.top + v * curPanel.bounds.height)
                            originOf = { b ->
                                val bl = cardL + ((b.left - curPanel.bounds.left) / curPanel.bounds.width.coerceAtLeast(0.001f)) * drawW
                                val bt = cardT + ((b.top - curPanel.bounds.top) / curPanel.bounds.height.coerceAtLeast(0.001f)) * drawH
                                val br = cardL + ((b.right - curPanel.bounds.left) / curPanel.bounds.width.coerceAtLeast(0.001f)) * drawW
                                val bb = cardT + ((b.bottom - curPanel.bounds.top) / curPanel.bounds.height.coerceAtLeast(0.001f)) * drawH
                                ScreenRect(
                                    cardCx + (bl - cardCx) * r.panelZoom + r.panelPan.x,
                                    cardCy + (bt - cardCy) * r.panelZoom + r.panelPan.y,
                                    cardCx + (br - cardCx) * r.panelZoom + r.panelPan.x,
                                    cardCy + (bb - cardCy) * r.panelZoom + r.panelPan.y,
                                )
                            }
                        } else {
                            val base = r.pageBaseRects[pf.page] ?: return false
                            norm = ComicCameraMath.screenToNormalized(screenPos.x, screenPos.y, base, vw, vh, r.currentCamera) ?: return false
                            originOf = { b -> ComicCameraMath.normalizedToScreen(b, base, vw, vh, r.currentCamera) }
                        }
                        val tol = if (generous) 0.032f else if (touch) 0.018f else 0.012f
                        val hit = ComicCameraMath.hitTestBalloon(curPanel.balloons, norm.first, norm.second, tol, tol)
                            ?: (if (generous) ComicCameraMath.hitTestBalloon(lay.allBalloons(), norm.first, norm.second, tol, tol) else null)
                            ?: return false
                        dismissTip()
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
                        val e = withTimeoutOrNull(if (!moved && !pinched && totalDx == 0f && totalDy == 0f) viewConfiguration.longPressTimeoutMillis else 60_000L) {
                            awaitPointerEvent()
                        }
                        if (e == null) {
                            if (openBalloonAt(start, generous = true)) longTriggered = true
                            continue
                        }
                        val pressed = e.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            pinched = true
                            moved = true
                            r.panelGestureActive = true
                            val zf = e.calculateZoom()
                            val panStep = e.calculatePan()
                            val centroid = e.calculateCentroid(useCurrent = true)
                            cumZoom *= zf
                            e.changes.forEach { it.consume() }
                            if (r.panelZoom > 1.02f || zf > 1.0f) {
                                dismissTip()
                                r.panelZoomBy(zf, centroid - anchorCenter)
                                r.panelPanBy(panStep)
                            }
                            // Só sai do quadro se já começou em 1x e fechou a pinça de forma clara.
                            if (!startedZoomed && r.panelZoom <= 1.02f && cumZoom < 0.80f && !pinchedOut) {
                                pinchedOut = true
                                dismissTip()
                                r.exitFocus()
                            }
                        } else if (pressed.size == 1) {
                            val c = pressed[0]
                            val step = c.position - c.previousPosition
                            totalDx += step.x
                            totalDy += step.y
                            if (!moved && hypot(totalDx.toDouble(), totalDy.toDouble()) > viewConfiguration.touchSlop) {
                                moved = true
                            }
                            if (r.panelZoom > 1.02f && moved) {
                                panning = true
                                r.panelGestureActive = true
                                dismissTip()
                                r.panelPanBy(step)
                                c.consume()
                            } else if (moved) {
                                c.consume()
                            }
                        }
                        if (pressed.isEmpty()) {
                            r.panelGestureActive = false
                            val up = e.changes.firstOrNull()
                            if (!pinched && !panning && !longTriggered) {
                                if (!startedZoomed && abs(totalDx) > swipePx && abs(totalDx) > abs(totalDy) * 1.15f) {
                                    lastUpTime = 0L
                                    dismissTip()
                                    val goForward = (totalDx < 0f) != r.rightToLeft
                                    r.stepPanel(goForward)
                                } else if (!moved) {
                                    if (up != null && up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                                        lastUpTime = up.uptimeMillis
                                        lastUpPos = up.position
                                    } else {
                                        lastUpTime = 0L
                                    }
                                    val tapsBefore = r.panelDoubleTaps
                                    r.scope.launch {
                                        delay(200L)
                                        if (r.panelDoubleTaps != tapsBefore || r.focus != pf) return@launch
                                        if (r.panelZoom > 1.03f) {
                                            // Com zoom dentro do quadro: tocar num balão amplia o balão; tocar fora mantém o zoom.
                                            openBalloonAt(start, generous = false)
                                        } else {
                                            val edgeZone = ComicCameraMath.classifyPanelTapZone(start.x, size.width.toFloat(), r.rightToLeft, 0.15f)
                                            if (edgeZone == PanelTapZone.PREV) {
                                                dismissTip()
                                                r.stepPanel(false)
                                            } else if (edgeZone == PanelTapZone.NEXT) {
                                                dismissTip()
                                                r.stepPanel(true)
                                            } else if (!openBalloonAt(start, generous = false)) {
                                                dismissTip()
                                                when (ComicCameraMath.classifyPanelTapZone(start.x, size.width.toFloat(), r.rightToLeft, 0.20f)) {
                                                    PanelTapZone.PREV -> r.stepPanel(false)
                                                    PanelTapZone.NEXT -> r.stepPanel(true)
                                                    PanelTapZone.CENTER -> r.exitFocus()
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                lastUpTime = 0L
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
                        val vw = r.readerViewport.first.takeIf { it > 0f } ?: size.width.toFloat()
                        val vh = r.readerViewport.second.takeIf { it > 0f } ?: size.height.toFloat()
                        val safeH = (vh - r.panelHudInsets.first - r.panelHudInsets.second).coerceAtLeast(vh * 0.45f)
                        val anchorCenter = Offset(vw / 2f, r.panelHudInsets.first + safeH / 2f)
                        if (e.keyboardModifiers.isCtrlPressed) {
                            r.panelGestureActive = false
                            r.panelZoomBy(if (dy < 0f) 1.18f else 1f / 1.18f, c.position - anchorCenter)
                        } else if (r.panelZoom > 1.03f) {
                            val dx = if (e.keyboardModifiers.isShiftPressed && c.scrollDelta.x == 0f) dy else c.scrollDelta.x
                            val panY = if (e.keyboardModifiers.isShiftPressed && c.scrollDelta.x == 0f) 0f else dy
                            r.panelGestureActive = true
                            r.panelPanBy(Offset(-dx * 70f, -panY * 70f))
                            r.panelGestureActive = false
                        } else {
                            val now = System.currentTimeMillis()
                            if (dy != 0f && now - lastPanelWheel > 240L) {
                                lastPanelWheel = now
                                dismissTip()
                                r.stepPanel(dy > 0f)
                            }
                        }
                    }
                }
            },
        )

        // Cabeçalho compacto no tema do app (respeita contraste da barra de status no claro e no escuro).
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .background(pal.page.copy(alpha = 0.96f))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tool(Icons.AutoMirrored.Rounded.ArrowBack, "Voltar à página inteira", shortcut = "Esc") { r.exitFocus() }
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text("Quadro ${pf.panelIndex + 1} de $panelTotal", style = MaterialTheme.typography.titleSmall, color = pal.ink, maxLines = 1)
                Text("Página ${pf.page + 1} de ${r.pageCount}", style = MaterialTheme.typography.bodySmall, color = pal.soft, maxLines = 1)
            }
            if (r.panelZoom > 1.05f) {
                OutlinedButton(
                    onClick = { r.resetPanelZoom() },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.padding(end = 6.dp).hint("Voltar ao zoom do quadro", shortcut = "0"),
                ) {
                    Text("%.1f×".format(r.panelZoom), style = MaterialTheme.typography.labelLarge)
                }
            }
            val firstBalloon = panel?.balloons?.firstOrNull()
            if (firstBalloon != null) {
                FilledTonalButton(
                    onClick = {
                        dismissTip()
                        val base = r.pageBaseRects[pf.page]
                        val vw = r.readerViewport.first
                        val vh = r.readerViewport.second
                        val origin = if (base != null && vw > 0f && vh > 0f) {
                            ComicCameraMath.normalizedToScreen(firstBalloon.bounds, base, vw, vh, r.currentCamera)
                        } else null
                        r.openBalloon(pf.page, firstBalloon, pf, origin)
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.padding(end = 6.dp).hint("Ampliar falas", "Destaca o texto dos balões deste quadro.", "B"),
                ) {
                    Icon(Icons.Rounded.ChatBubbleOutline, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Balão", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // Base minimalista: dica rápida na 1ª vez + barra < 1 / N > + botão página inteira.
        Column(
            Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(showTip, enter = fadeIn(), exit = fadeOut()) {
                val msg = if (panel?.balloons?.isNotEmpty() == true) {
                    "Pinça ou toque duplo amplia · Toque em um balão para ler maior"
                } else {
                    "Pinça ou toque duplo amplia o quadro · Deslize para avançar"
                }
                Text(
                    msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xCC111622))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.shadow(10.dp, RoundedCornerShape(999.dp))
                        .clip(RoundedCornerShape(999.dp))
                        .background(pal.card)
                        .border(1.dp, pal.line, RoundedCornerShape(999.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton({ dismissTip(); r.stepPanel(r.rightToLeft) }, modifier = Modifier.size(40.dp).hint("Quadro anterior", shortcut = "←")) {
                        Icon(Icons.AutoMirrored.Rounded.NavigateBefore, "Quadro anterior", tint = pal.ink)
                    }
                    Text(
                        "${pf.panelIndex + 1} / $panelTotal",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = pal.ink,
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                    IconButton({ dismissTip(); r.stepPanel(!r.rightToLeft) }, modifier = Modifier.size(40.dp).hint("Próximo quadro", shortcut = "→")) {
                        Icon(Icons.AutoMirrored.Rounded.NavigateNext, "Próximo quadro", tint = pal.ink)
                    }
                }
                IconButton(
                    onClick = { r.exitFocus() },
                    modifier = Modifier.size(44.dp)
                        .shadow(10.dp, CircleShape)
                        .clip(CircleShape)
                        .background(pal.card)
                        .border(1.dp, pal.line, CircleShape)
                        .hint("Página inteira", "Recolhe a câmera para ver a página completa.", "Esc"),
                ) {
                    Icon(Icons.Rounded.ZoomOut, "Página inteira", tint = pal.ink)
                }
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

    var revealed by remember(overlay.balloon.id) { mutableStateOf(false) }
    LaunchedEffect(overlay.balloon.id) { revealed = true }
    val progress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
        label = "balloonHero",
    )

    val vw = r.readerViewport.first.takeIf { it > 0f } ?: with(d) { 400.dp.toPx() }
    val vh = r.readerViewport.second.takeIf { it > 0f } ?: with(d) { 700.dp.toPx() }
    val topHudPx = with(d) { 80.dp.toPx() }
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
    val cardBorder = if (fromPanel) pal.accent.copy(alpha = 0.85f) else Color.White

    Box(Modifier.fillMaxSize()) {
        // Scrim escurecido: tocar fora fecha o balão imediatamente.
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f * progress))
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

        // Cabeçalho limpo no tema do app (sem botão X duplicado — ← já volta e tocar fora fecha).
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .background(pal.page.copy(alpha = 0.96f))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tool(Icons.AutoMirrored.Rounded.ArrowBack, if (fromPanel) "Voltar ao quadro" else "Fechar balão", shortcut = "Esc") { r.exitBalloon() }
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(
                    if (allBalloons.size > 1) "Balão ${balloonIdx + 1} de ${allBalloons.size}" else "Balão ampliado",
                    style = MaterialTheme.typography.titleSmall,
                    color = pal.ink,
                    maxLines = 1,
                )
                Text("Toque fora para fechar", style = MaterialTheme.typography.bodySmall, color = pal.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = overlay.extraScale > 0.76f) { r.adjustBalloonScale(-0.15f) }
                    .hint("Diminuir", shortcut = "-")
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) { Text("A−", style = MaterialTheme.typography.labelLarge, color = if (overlay.extraScale > 0.76f) pal.ink else pal.soft.copy(alpha = 0.45f), fontWeight = FontWeight.SemiBold) }
            Box(
                Modifier.clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = overlay.extraScale < 1.64f) { r.adjustBalloonScale(+0.15f) }
                    .hint("Aumentar", shortcut = "+")
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) { Text("A+", style = MaterialTheme.typography.labelLarge, color = if (overlay.extraScale < 1.64f) pal.ink else pal.soft.copy(alpha = 0.45f), fontWeight = FontWeight.SemiBold) }
            val ocr = overlay.balloon.ocrText?.takeIf { it.isNotBlank() }
            if (ocr != null && r.app.platform.canSpeak) {
                Tool(Icons.AutoMirrored.Rounded.VolumeUp, "Ouvir fala", "Lê o texto do balão em voz alta.") { r.app.platform.speakText(ocr) }
            }
        }

        // Controle simples na base: navegação < 1 / N > entre falas (quando houver mais de uma) + fechar.
        Row(
            Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(bottom = 18.dp)
                .shadow(10.dp, RoundedCornerShape(999.dp))
                .clip(RoundedCornerShape(999.dp))
                .background(pal.card)
                .border(1.dp, pal.line, RoundedCornerShape(999.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (allBalloons.size > 1) {
                IconButton({ r.stepBalloon(r.rightToLeft) }, modifier = Modifier.size(40.dp).hint("Balão anterior", shortcut = "←")) {
                    Icon(Icons.AutoMirrored.Rounded.NavigateBefore, "Balão anterior", tint = pal.ink)
                }
                Text(
                    "${balloonIdx + 1} / ${allBalloons.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = pal.ink,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                IconButton({ r.stepBalloon(!r.rightToLeft) }, modifier = Modifier.size(40.dp).hint("Próximo balão", shortcut = "→")) {
                    Icon(Icons.AutoMirrored.Rounded.NavigateNext, "Próximo balão", tint = pal.ink)
                }
            }
            IconButton({ r.exitBalloon() }, modifier = Modifier.size(40.dp).hint("Fechar", shortcut = "Esc")) {
                Icon(Icons.Rounded.Close, "Fechar", tint = pal.ink)
            }
        }
    }
}
