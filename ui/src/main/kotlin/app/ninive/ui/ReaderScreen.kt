package app.ninive.ui

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.Job
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ninive.core.Box as PageBox
import app.ninive.core.PageTint
import app.ninive.core.comic.CameraTransform
import app.ninive.core.comic.ComicCameraMath
import app.ninive.core.comic.ReaderFocusState
import app.ninive.core.comic.ScreenRect
import app.ninive.core.docs.FormField
import app.ninive.core.docs.MarkKind
import app.ninive.core.docs.Note
import app.ninive.core.docs.ShapeKind
import app.ninive.core.docs.Tints
import app.ninive.core.docs.Vec
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withTimeoutOrNull

/** Traço em andamento de uma ferramenta, em unidades da página. */
class Draft(val page: Int, val tool: EditTool, val points: List<Vec>)

private var draft by mutableStateOf<Draft?>(null)
private var areaWidth = 1f
private var lastTurn = 0L
private const val DOUBLE_TAP_WAIT = 320L
private const val COMIC_TAP_WAIT = 180L

@Composable
fun ReaderScreen(r: ReaderState) {
    val settings by r.app.settings.flow.collectAsState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val paper = Color(0xFF000000.toInt() or Tints.paper(settings.tint))
    val desk = if (r.reflow) paper else pal.desk
    Box(
        Modifier.fillMaxSize().background(desk).focusRequester(focus).focusable().onKeyEvent { readerKey(r, it) },
    ) {
        when (val ph = r.phase) {
            Phase.Loading -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(14.dp))
                Text("Abrindo ${r.book.title}…", color = pal.soft)
            }
            is Phase.Failed -> Problem(r, ph.message)
            is Phase.Password -> PasswordAsk(r, ph.wrong)
            Phase.Open -> {
                Row(Modifier.fillMaxSize()) {
                    val wide = r.app.platform.isDesktop
                    if (r.panel != SidePanel.NONE && wide) SidePanelView(r, Modifier.width(320.dp).fillMaxHeight())
                    val top = with(LocalDensity.current) { (if (r.editing) r.topBar else 0).toDp() }
                    Box(Modifier.weight(1f).fillMaxHeight().padding(top = top)) {
                        Pages(r, settings)
                        if (r.panel != SidePanel.NONE && !wide) SidePanelView(r, Modifier.fillMaxSize())
                    }
                }
                if ((r.bars || r.editing) && !r.inComicFocus) Bars(r, settings)
                ComicShowBarsHandle(r)
                ComicFocusLayers(r, settings)
                SelectionActions(r)
                ReaderAsks(r)
            }
        }
    }
}

@Composable
private fun Problem(r: ReaderState, message: String) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(48.dp), tint = pal.soft)
        Spacer(Modifier.height(14.dp))
        Text(r.book.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(message, Modifier.widthIn(max = 460.dp), color = pal.soft, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Button({ r.app.closeReader() }) { Text("Voltar para a biblioteca") }
    }
}

@Composable
private fun PasswordAsk(r: ReaderState, wrong: Boolean) {
    AskText(
        "Arquivo protegido", "", "Abrir", if (wrong) "Senha incorreta. Tente de novo." else "Digite a senha de “${r.book.title}”.", secret = true,
        close = { r.app.closeReader() },
    ) { r.load(it) }
}

// ---- Atalhos de teclado

private fun readerKey(r: ReaderState, e: KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val ctrl = e.isCtrlPressed || e.isMetaPressed
    val fwd = if (r.rightToLeft && r.mode != ViewMode.SCROLL) Key.DirectionLeft else Key.DirectionRight
    val back = if (fwd == Key.DirectionLeft) Key.DirectionRight else Key.DirectionLeft

    // Atalhos dedicados durante foco de quadro ou balão (somente arquivos de quadrinhos).
    if (r.comicGuidedAvailable) {
        when (val f = r.focus) {
            is ReaderFocusState.BalloonOverlay -> {
                when {
                    e.key == Key.Escape -> r.exitBalloon()
                    e.key == fwd || e.key == Key.PageDown || e.key == Key.Spacebar -> r.stepBalloon(true)
                    e.key == back || e.key == Key.PageUp -> r.stepBalloon(false)
                    e.key == Key.Equals || e.key == Key.Plus || e.key == Key.NumPadAdd -> r.adjustBalloonScale(+0.15f)
                    e.key == Key.Minus || e.key == Key.NumPadSubtract -> r.adjustBalloonScale(-0.15f)
                    else -> return false
                }
                return true
            }
            is ReaderFocusState.PanelFocus -> {
                when {
                    e.key == Key.Escape -> if (r.panelZoom > 1.05f) r.resetPanelZoom() else r.exitFocus()
                    e.key == Key.Equals || e.key == Key.Plus || e.key == Key.NumPadAdd -> r.panelZoomBy(1.3f, Offset.Zero)
                    e.key == Key.Minus || e.key == Key.NumPadSubtract -> r.panelZoomBy(1f / 1.3f, Offset.Zero)
                    e.key == Key.Zero || e.key == Key.NumPad0 -> r.resetPanelZoom()
                    e.key == fwd || e.key == Key.PageDown || e.key == Key.Spacebar || e.key == Key.DirectionDown -> r.stepPanel(true)
                    e.key == back || e.key == Key.PageUp || e.key == Key.DirectionUp -> r.stepPanel(false)
                    e.key == Key.B || e.key == Key.Enter -> {
                        val b = r.comicLayouts[f.page]?.panels?.getOrNull(f.panelIndex)?.balloons?.firstOrNull()
                        if (b != null) {
                            val base = r.pageBaseRects[f.page]
                            val origin = if (base != null && r.readerViewport.first > 0f && r.readerViewport.second > 0f) {
                                ComicCameraMath.normalizedToScreen(b.bounds, base, r.readerViewport.first, r.readerViewport.second, r.currentCamera)
                            } else null
                            r.openBalloon(f.page, b, f, origin)
                        }
                    }
                    else -> return false
                }
                return true
            }
            ReaderFocusState.FullPage -> {
                if (!ctrl && e.key == Key.G && r.app.settings.now.comicFocus != ComicFocusMode.OFF) {
                    r.startGuidedReading()
                    return true
                }
            }
        }
    }

    when {
        ctrl && e.key == Key.F -> r.panel = SidePanel.SEARCH
        ctrl && e.key == Key.S && r.editable -> r.save()
        ctrl && e.key == Key.Z -> r.undo(redo = e.isShiftPressed)
        ctrl && e.key == Key.Y -> r.undo(redo = true)
        ctrl && e.key == Key.C -> r.copySelection()
        ctrl && (e.key == Key.Equals || e.key == Key.Plus || e.key == Key.NumPadAdd) -> r.zoomBy(1.25f)
        ctrl && (e.key == Key.Minus || e.key == Key.NumPadSubtract) -> r.zoomBy(0.8f)
        ctrl && (e.key == Key.Zero || e.key == Key.NumPad0) -> { r.zoom = 1f; r.pan = Offset.Zero }
        ctrl && e.key == Key.G -> r.ask = Ask.GoTo
        ctrl && e.key == Key.D -> r.toggleMark()
        ctrl -> return false
        e.key == fwd || e.key == Key.PageDown || e.key == Key.Spacebar || (e.key == Key.DirectionDown && r.mode != ViewMode.SCROLL) -> r.turn(true)
        e.key == back || e.key == Key.PageUp || (e.key == Key.DirectionUp && r.mode != ViewMode.SCROLL) -> r.turn(false)
        e.key == Key.MoveHome -> r.goTo(0)
        e.key == Key.MoveEnd -> r.goTo(r.pageCount - 1)
        e.key == Key.F11 -> r.app.platform.fullscreen = !r.app.platform.fullscreen
        e.key == Key.Escape -> r.onBack()
        e.key == Key.Delete && r.picked != null -> r.picked?.let { (p, n) -> r.picked = null; r.edit(p) { it.deleteNote(p, n.index) } }
        else -> return false
    }
    return true
}

// ---- Páginas

@Composable
private fun Pages(r: ReaderState, settings: Settings) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().zoomGestures(r)) {
        val d = LocalDensity.current
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        areaWidth = w
        r.readerViewport = w to h
        if (r.reflow) {
            val cols = if (r.mode == ViewMode.DOUBLE) 2 else 1
            val pw = minOf(w / cols, with(d) { (if (cols == 2) 640.dp else 820.dp).toPx() })
            val ph = if (r.mode == ViewMode.SCROLL) h else h
            LaunchedEffect(pw, ph, settings.textSize, settings.margin, settings.lineHeight, settings.font, settings.justify, settings.publisherStyles) {
                r.viewport(with(d) { pw.toDp().value }, with(d) { ph.toDp().value })
            }
        }
        if (r.mode == ViewMode.SCROLL) Scrolling(r, w, h) else Paged(r, w, h)
    }
}

/** Pinça, toque duplo, Ctrl + roda e arrastar a página ampliada. */
private fun Modifier.zoomGestures(r: ReaderState) = pointerInput(r) {
    var lastUp = 0L
    var lastUpAt = Offset.Zero
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (r.inComicFocus) return@awaitEachGesture
        val center = Offset(size.width / 2f, size.height / 2f)
        val reading = !(r.editing && r.tool != EditTool.READ)
        // Segundo toque logo depois do primeiro, no mesmo lugar: liga ou desliga o zoom.
        if (reading && first.uptimeMillis - lastUp < viewConfiguration.doubleTapTimeoutMillis &&
            (first.position - lastUpAt).getDistance() < 48.dp.toPx()
        ) {
            lastUp = 0L
            first.consume()
            r.doubleTap(first.position - center)
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                e.changes.forEach { it.consume() }
                if (e.changes.none { it.pressed }) return@awaitEachGesture
            }
        }
        var moved = false
        var panning = false
        var selecting = false
        val speed = VelocityTracker()
        r.scrollFling?.invoke(Offset.Zero)
        var travel = Offset.Zero
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val down = e.changes.filter { it.pressed }
            if (down.size >= 2) {
                moved = true
                r.zoomBy(e.calculateZoom(), e.calculateCentroid(useCurrent = true) - center)
                r.panBy(e.calculatePan())
                e.changes.forEach { it.consume() }
            } else if (down.size == 1 && r.dragsPage && !selecting) {
                // Um dedo (ou o mouse) move a página ampliada, inclusive o que sobrou depois da pinça.
                val c = down[0]
                // Toque longo sobre texto: o arrasto aumenta a seleção.
                if (!panning && !moved && r.selection != null && c.uptimeMillis - first.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) {
                    selecting = true
                    moved = true
                    continue
                }
                speed.addPosition(c.uptimeMillis, c.position)
                val step = c.position - c.previousPosition
                travel += step
                if (panning || travel.getDistance() > viewConfiguration.touchSlop) {
                    panning = true
                    moved = true
                    r.panBy(step)
                }
                if (panning) c.consume()
            } else if (down.size == 1 && (down[0].position - first.position).getDistance() > viewConfiguration.touchSlop) {
                moved = true
            }
            if (down.isEmpty()) {
                if (panning && r.mode == ViewMode.SCROLL) speed.calculateVelocity().let { r.scrollFling?.invoke(Offset(it.x, it.y)) }
                val up = e.changes.firstOrNull()
                if (!moved && up != null && up.uptimeMillis - first.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                    lastUp = up.uptimeMillis
                    lastUpAt = up.position
                } else lastUp = 0L
                break
            }
        }
    }
}.pointerInput(r) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (r.inComicFocus) continue
            if (e.type != PointerEventType.Scroll) continue
            val c = e.changes.first()
            val dy = c.scrollDelta.y
            val center = Offset(size.width / 2f, size.height / 2f)
            if (e.keyboardModifiers.isCtrlPressed) {
                r.zoomBy(if (dy < 0) 1.15f else 1 / 1.15f, c.position - center)
                c.consume()
            } else if (r.mode == ViewMode.SCROLL) {
                // Shift + roda (ou roda horizontal) anda para os lados.
                val dx = if (e.keyboardModifiers.isShiftPressed && c.scrollDelta.x == 0f) dy else c.scrollDelta.x
                if (r.zoom > 1.01f && dx != 0f) {
                    r.panBy(Offset(-dx * 70f, 0f))
                    c.consume()
                }
            } else {
                c.consume()
                if (r.zoom > 1.01f && !r.atEdge(dy > 0)) {
                    r.pan -= Offset(c.scrollDelta.x, dy) * 70f
                } else if (System.currentTimeMillis() - lastTurn > 260 && dy != 0f) {
                    lastTurn = System.currentTimeMillis()
                    r.turn(dy > 0)
                }
            }
        }
    }
}

@Composable
private fun Paged(r: ReaderState, w: Float, h: Float) {
    key(r.layoutVersion, r.mode) {
        val state = rememberPagerState(r.spreadOf(r.page)) { r.spreads.size }
        LaunchedEffect(state) {
            snapshotFlow { state.currentPage }.collect { i -> r.spreads.getOrNull(i)?.let { if (r.page !in it) r.onPage(it.first()) } }
        }
        LaunchedEffect(state) {
            r.jumps.collectLatest { p -> val i = r.spreadOf(p); if (i != state.currentPage) state.animateScrollToPage(i) }
        }
        HorizontalPager(
            state, Modifier.fillMaxSize(), beyondViewportPageCount = 1, reverseLayout = r.rightToLeft,
            userScrollEnabled = r.zoom <= 1.01f && !r.inComicFocus && !(r.editing && r.tool != EditTool.READ), key = { it },
        ) { i ->
            val spread = r.spreads.getOrNull(i) ?: return@HorizontalPager
            Spread(r, if (r.rightToLeft) spread.reversed() else spread, w, h, i == state.currentPage)
        }
    }
}

@Composable
private fun Spread(r: ReaderState, pages: List<Int>, w: Float, h: Float, current: Boolean) {
    val gap = if (r.reflow) 0f else 6f
    val ratios = pages.map { r.size(it).ratio }
    val fitH = minOf(h * if (r.reflow) 1f else 0.985f, (w - gap * (pages.size - 1)) / ratios.sum())
    val z = if (current) r.zoom else 1f
    val ph = fitH * z
    val total = ratios.sum() * ph + gap * (pages.size - 1)
    val mx = maxOf(0f, (total - w) / 2)
    val my = maxOf(0f, (ph - h) / 2)
    // As barras ficam por cima da página: com zoom, deixa empurrar a página para fora delas e ver o topo e o fundo.
    val under = r.bars && !r.editing && z > 1.01f
    val topRoom = if (under) r.topBar.toFloat() else 0f
    val bottomRoom = if (under) r.bottomBar.toFloat() else 0f
    if (current) {
        val clamped = Offset(r.pan.x.coerceIn(-mx, mx), r.pan.y.coerceIn(-(my + bottomRoom), my + topRoom))
        r.edges = (clamped.y <= -(my + bottomRoom) + 1f) to (clamped.y >= my + topRoom - 1f)
        if (clamped != r.pan) SideEffect { r.pan = clamped }
    }
    val off = if (current) r.pan else Offset.Zero
    val d = LocalDensity.current

    // Retângulos base (escala 1.0) exatos de cada página no spread (usados pela câmera quadro-a-quadro e Hero do balão).
    val totalBase = ratios.sum() * fitH + gap * (pages.size - 1)
    val rowLeft = (w - totalBase) / 2f
    val rowTop = (h - fitH) / 2f
    val baseRects = remember(pages, ratios, w, h, gap) {
        var curX = rowLeft
        pages.mapIndexed { k, p ->
            val pw = ratios[k] * fitH
            val rect = ScreenRect(curX, rowTop, curX + pw, rowTop + fitH)
            curX += pw + gap
            p to rect
        }.toMap()
    }
    if (current && r.comicGuidedAvailable) {
        SideEffect { baseRects.forEach { (p, rect) -> r.pageBaseRects[p] = rect } }
    }

    val pf = if (current && r.comicGuidedAvailable) r.activePanelFocus?.takeIf { it.page in pages } else null
    val focusedPanel = pf?.let { r.comicLayouts[it.page]?.panels?.getOrNull(it.panelIndex) }
    val focusedBaseRect = pf?.let { baseRects[it.page] }
    val hudTopPx = with(d) { 64.dp.toPx() }
    val hudBottomPx = with(d) { 78.dp.toPx() }

    val baseTargetCam = if (focusedPanel != null && focusedBaseRect != null) {
        ComicCameraMath.computePanelCamera(
            panel = focusedPanel.bounds,
            imageRect = focusedBaseRect,
            viewportW = w,
            viewportH = h,
            margin = 0.92f,
            topInset = hudTopPx,
            bottomInset = hudBottomPx,
        )
    } else {
        CameraTransform.Identity
    }
    if (current && r.comicGuidedAvailable) {
        SideEffect {
            r.panelHudInsets = hudTopPx to hudBottomPx
            r.currentBaseCamera = baseTargetCam
        }
    }

    val camSpec = spring<Float>(dampingRatio = 0.85f, stiffness = 400f)
    val baseScale by animateFloatAsState(baseTargetCam.scale, camSpec, label = "panelScale")
    val baseOffX by animateFloatAsState(baseTargetCam.offsetX, camSpec, label = "panelOffX")
    val baseOffY by animateFloatAsState(baseTargetCam.offsetY, camSpec, label = "panelOffY")
    val scrimAlpha by animateFloatAsState(if (focusedPanel != null) 0.90f else 0f, camSpec, label = "panelScrim")

    // Zoom extra dentro do quadro: acompanha 1:1 durante pinça/arraste e anima suavemente no toque duplo ou reset.
    val zoomSpec = spring<Float>(dampingRatio = 0.88f, stiffness = 500f)
    val animExtraZoom by animateFloatAsState(if (focusedPanel != null) r.panelZoom else 1f, zoomSpec, label = "extraZoom")
    val animExtraPanX by animateFloatAsState(if (focusedPanel != null) r.panelPan.x else 0f, zoomSpec, label = "extraPanX")
    val animExtraPanY by animateFloatAsState(if (focusedPanel != null) r.panelPan.y else 0f, zoomSpec, label = "extraPanY")

    val extraZ = if (focusedPanel != null && r.panelGestureActive) r.panelZoom else animExtraZoom
    val extraPX = if (focusedPanel != null && r.panelGestureActive) r.panelPan.x else animExtraPanX
    val extraPY = if (focusedPanel != null && r.panelGestureActive) r.panelPan.y else animExtraPanY

    val liveCam = if (r.comicGuidedAvailable && current) {
        ComicCameraMath.applyPanelExtraZoom(
            baseCam = CameraTransform(baseScale, baseOffX, baseOffY),
            extraZoom = extraZ,
            panX = extraPX,
            panY = extraPY,
            viewportH = h,
            topInset = hudTopPx,
            bottomInset = hudBottomPx,
        )
    } else {
        CameraTransform.Identity
    }
    if (current && r.comicGuidedAvailable) {
        SideEffect { r.currentCamera = liveCam }
    }
    val targetTotalScale = baseTargetCam.scale * (if (focusedPanel != null) r.panelZoom else 1f)

    // Guarda o último quadro em foco para que o recorte iluminado acompanhe a câmera sem atraso ao abrir, trocar ou sair.
    var lastPanelBase by remember { mutableStateOf<ScreenRect?>(null) }
    val activeBasePanel = if (focusedPanel != null && focusedBaseRect != null) {
        ScreenRect(
            focusedBaseRect.left + focusedPanel.bounds.left * focusedBaseRect.width,
            focusedBaseRect.top + focusedPanel.bounds.top * focusedBaseRect.height,
            focusedBaseRect.left + focusedPanel.bounds.right * focusedBaseRect.width,
            focusedBaseRect.top + focusedPanel.bounds.bottom * focusedBaseRect.height,
        ).also { lastPanelBase = it }
    } else {
        lastPanelBase ?: ScreenRect(0f, 0f, w, h)
    }
    val animBaseL by animateFloatAsState(activeBasePanel.left, camSpec, label = "baseL")
    val animBaseT by animateFloatAsState(activeBasePanel.top, camSpec, label = "baseT")
    val animBaseR by animateFloatAsState(activeBasePanel.right, camSpec, label = "baseR")
    val animBaseB by animateFloatAsState(activeBasePanel.bottom, camSpec, label = "baseB")

    Box(
        Modifier.fillMaxSize().then(
            if (r.comicGuidedAvailable && current && !r.inComicFocus && r.zoom <= 1.01f) {
                Modifier.pointerInput(r, pages) {
                    detectTapGestures { r.bars = !r.bars }
                }
            } else Modifier,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.wrapContentSize(unbounded = true)
                .graphicsLayer {
                    scaleX = liveCam.scale
                    scaleY = liveCam.scale
                    translationX = liveCam.offsetX
                    translationY = liveCam.offsetY
                }
                .offset { androidx.compose.ui.unit.IntOffset(off.x.roundToInt(), off.y.roundToInt()) },
            horizontalArrangement = Arrangement.spacedBy(with(d) { gap.toDp() }), verticalAlignment = Alignment.CenterVertically,
        ) {
            pages.forEachIndexed { k, p ->
                val fZoom = if (pf != null && pf.page == p) targetTotalScale else 1f
                PageView(r, p, ratios[k] * ph, ph, focusZoom = fZoom)
            }
        }
        // Scrim escurecendo o restante da página fora do quadro em foco (recorte limpo via ClipOp.Difference).
        if (r.comicGuidedAvailable && current && scrimAlpha > 0.01f) {
            Canvas(Modifier.fillMaxSize()) {
                val px = size.width / 2f
                val py = size.height / 2f
                val sl = (px + (animBaseL - px) * liveCam.scale + liveCam.offsetX).coerceIn(0f, size.width)
                val st = (py + (animBaseT - py) * liveCam.scale + liveCam.offsetY).coerceIn(0f, size.height)
                val sr = (px + (animBaseR - px) * liveCam.scale + liveCam.offsetX).coerceIn(sl, size.width)
                val sb = (py + (animBaseB - py) * liveCam.scale + liveCam.offsetY).coerceIn(st, size.height)
                clipRect(sl, st, sr, sb, ClipOp.Difference) {
                    drawRect(Color.Black.copy(alpha = scrimAlpha))
                }
                drawRect(
                    Color.White.copy(alpha = 0.28f * (scrimAlpha / 0.90f)),
                    topLeft = Offset(sl, st),
                    size = Size((sr - sl).coerceAtLeast(0f), (sb - st).coerceAtLeast(0f)),
                    style = Stroke(1.5.dp.toPx()),
                )
            }
        }
    }
}

@Composable
private fun Scrolling(r: ReaderState, w: Float, h: Float) {
    val d = LocalDensity.current
    val max = with(d) { (if (r.reflow) 820.dp else if (r.comic) 860.dp else 980.dp).toPx() }
    val pad = with(d) { 12.dp.toPx() }
    val base = if (r.reflow) minOf(w, max) else minOf(w - 2 * pad, max) * r.zoom
    // A largura rolável acompanha o zoom; a posição lateral é nossa, para mover em diagonal e ampliar no ponto tocado.
    val content = maxOf(w, base + 2 * pad)
    val x = r.scrollX.coerceIn(0f, content - w)
    if (x != r.scrollX) SideEffect { r.scrollX = x }
    // As barras ficam por cima: sobra espaço no começo e no fim para nada ficar escondido atrás delas.
    val edge = with(d) { (if (r.comic || r.reflow) 0.dp else 12.dp).toPx() }
    val before = edge + if (r.reflow || r.editing) 0f else r.topBar.toFloat()
    val after = edge + if (r.reflow || r.editing) 0f else r.bottomBar.toFloat()
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Offset>()
    key(r.layoutVersion) {
        val list = rememberLazyListState(r.page)
        LaunchedEffect(list) {
            snapshotFlow {
                val info = list.layoutInfo
                // A página que ocupa o meio da tela.
                val mid = info.viewportStartOffset + info.viewportSize.height / 2
                info.visibleItemsInfo.firstOrNull { it.offset <= mid && it.offset + it.size > mid }?.index ?: list.firstVisibleItemIndex
            }.collect { r.onPage(it) }
        }
        LaunchedEffect(list) { r.jumps.collectLatest { list.scrollToItem(it) } }
        val fit = if (r.reflow) base else base / r.zoom
        DisposableEffect(list, w, h, fit) {
            fun widthAt(z: Float) = if (r.reflow) fit else fit * z
            fun contentAt(z: Float) = maxOf(w, widthAt(z) + 2 * pad)
            fun move(by: Offset) {
                r.scrollX = (r.scrollX - by.x).coerceIn(0f, contentAt(r.zoom) - w)
                list.dispatchRawDelta(-by.y)
            }
            var fling: Job? = null
            r.scrollPan = ::move
            r.scrollFling = { v ->
                fling?.cancel()
                if (v.getDistance() > 50f) fling = scope.launch {
                    var last = Offset.Zero
                    AnimationState(Offset.VectorConverter, Offset.Zero, v).animateDecay(decay) { move(value - last); last = value }
                }
            }
            r.scrollZoom = { z, center ->
                // O ponto entre os dedos continua no mesmo lugar da tela.
                val cx = w / 2 + center.x
                val old = widthAt(r.zoom)
                val new = widthAt(z)
                val at = (cx + r.scrollX - (contentAt(r.zoom) - old) / 2) / old
                r.scrollX = (at * new + (contentAt(z) - new) / 2 - cx).coerceIn(0f, contentAt(z) - w)
                val info = list.layoutInfo
                val cy = h / 2 + center.y + info.viewportStartOffset
                (info.visibleItemsInfo.lastOrNull { it.offset <= cy } ?: info.visibleItemsInfo.firstOrNull())?.let { i ->
                    val size = new / r.size(i.index).ratio
                    list.requestScrollToItem(i.index, ((cy - i.offset) / i.size * size - cy).roundToInt())
                }
            }
            onDispose { fling?.cancel(); r.scrollPan = null; r.scrollFling = null; r.scrollZoom = null }
        }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.wrapContentWidth(Alignment.Start, unbounded = true).offset { androidx.compose.ui.unit.IntOffset(-x.roundToInt(), 0) }
                    .width(with(d) { content.toDp() }).fillMaxHeight(),
                state = list, horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (r.comic || r.reflow) 0.dp else 10.dp),
                contentPadding = with(d) { PaddingValues(top = before.toDp(), bottom = after.toDp()) },
            ) {
                items(r.pageCount, key = { it }) { p ->
                    val ph = if (r.reflow) h else base / r.size(p).ratio
                    PageView(r, p, base, ph)
                }
            }
        }
    }
}

@Composable
fun PageView(r: ReaderState, p: Int, w: Float, h: Float, focusZoom: Float = 1f) {
    val d = LocalDensity.current
    val settings by r.app.settings.flow.collectAsState()
    var image by remember(p) { mutableStateOf<ImageBitmap?>(r.cachedPage(p)) }
    // Largura arredondada: a pinça não pede um desenho novo a cada quadro; no foco de quadro, decodifica nítido.
    val want = (w * maxOf(1f, focusZoom) / 96f).roundToInt().coerceAtLeast(1) * 96
    LaunchedEffect(p, want, r.version(p), settings.tint, r.pageCount) {
        if (image != null) delay(110)
        r.draw(p, want)?.let { image = it }
        r.readPage(p)
    }
    Box(Modifier.size(with(d) { w.toDp() }, with(d) { h.toDp() }).background(Color.White)) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        Overlay(r, p, w / r.size(p).width, w, h)
    }
}

// ---- Camada de interação de cada página

@Composable
private fun Overlay(r: ReaderState, p: Int, scale: Float, pageW: Float, pageH: Float) {
    val uri = LocalUriHandler.current
    val accent = pal.accent
    val settings by r.app.settings.flow.collectAsState()
    var origin by remember { mutableStateOf(Offset.Zero) }
    val touchState = remember { mutableStateOf(false) }

    fun u(o: Offset) = Vec(o.x / scale, o.y / scale)

    fun balloonOriginInScreen(bounds: app.ninive.core.comic.NormalizedRect): ScreenRect {
        val base = r.pageBaseRects[p] ?: ScreenRect(origin.x, origin.y, origin.x + pageW, origin.y + pageH)
        return ScreenRect(
            base.left + bounds.left * base.width,
            base.top + bounds.top * base.height,
            base.left + bounds.right * base.width,
            base.top + bounds.bottom * base.height,
        )
    }

    /** Tenta abrir lupa de balão diretamente em FullPage (toque longo, botão direito, Shift+clique ou modo Lupa). */
    fun tryOpenBalloonFromFullPage(at: Offset, touch: Boolean, generous: Boolean) {
        if (!r.comicGuidedAvailable || pageW <= 1f || pageH <= 1f) return
        val nx = (at.x / pageW).coerceIn(0f, 1f)
        val ny = (at.y / pageH).coerceIn(0f, 1f)
        val tol = when {
            generous -> 0.042f
            touch -> 0.032f
            else -> 0.016f
        }
        r.scope.launch {
            val layout = r.requireComicLayout(p) ?: return@launch
            val hit = ComicCameraMath.hitTestBalloon(layout.allBalloons(), nx, ny, tol, tol) ?: return@launch
            r.openBalloon(p, hit, ReaderFocusState.FullPage, balloonOriginInScreen(hit.bounds))
        }
    }

    fun tap(at: Offset, touch: Boolean, shiftHeld: Boolean = false) {
        val v = u(at)
        val tool = if (r.editing) r.tool else EditTool.READ
        when (tool) {
            EditTool.MOVE -> r.picked = r.notes[p].orEmpty().lastOrNull { it.movable && it.box.grow(4f).contains(v.x, v.y) }?.let { p to it }
            EditTool.TEXT -> r.ask = Ask.FreeText(p, v)
            EditTool.NOTE -> r.ask = Ask.NewNote(p, v)
            EditTool.EDIT_TEXT -> r.scope.launch {
                val line = r.use { d -> (d as? app.ninive.core.docs.PdfEditor)?.lineAt(p, v.x, v.y) }
                if (line != null) r.ask = Ask.Line(p, line) else r.app.message("Nenhuma linha de texto aí. Use a caixa de texto para escrever algo novo.")
            }
            EditTool.READ -> {
                if (r.selection != null) { r.selection = null; return }
                r.links[p].orEmpty().firstOrNull { it.box.contains(v.x, v.y) }?.let { l ->
                    if (l.page != null) r.goTo(l.page!!) else l.uri?.let { runCatching { uri.openUri(it) } }
                    return
                }
                r.fields[p].orEmpty().firstOrNull { it.box.contains(v.x, v.y) }?.let { f ->
                    if (f.kind == FormField.Kind.CHECK || f.kind == FormField.Kind.RADIO) r.edit(p) { it.setField(p, f.index, null) } else r.ask = Ask.Field(p, f)
                    return
                }
                r.notes[p].orEmpty().lastOrNull { it.kind == Note.Kind.TEXT && it.box.contains(v.x, v.y) && it.contents.isNotBlank() }?.let { r.ask = Ask.ShowNote(it.contents); return }

                // Leitura inteligente de quadrinhos (somente CBZ/CBR/CB7/CBT) sem interferir nos outros formatos.
                val comicFocus = settings.comicFocus
                if (r.comicGuidedAvailable && r.zoom <= 1.01f && comicFocus != ComicFocusMode.OFF && pageW > 1f && pageH > 1f) {
                    if (shiftHeld) {
                        tryOpenBalloonFromFullPage(at, touch, generous = true)
                        return
                    }
                    // Se as barras estiverem ocultas, tocar na faixa superior ou inferior traz o menu de volta imediatamente.
                    val screenY = origin.y + at.y
                    val vh = r.readerViewport.second
                    if (!r.bars && vh > 0f && (screenY < vh * 0.11f || screenY > vh * 0.89f)) {
                        r.bars = true
                        return
                    }
                    val nx = (at.x / pageW).coerceIn(0f, 1f)
                    val ny = (at.y / pageH).coerceIn(0f, 1f)
                    val x = (origin.x + at.x) / areaWidth
                    val turn = r.mode != ViewMode.SCROLL && (x < 0.28f || x > 0.72f)
                    val taps = r.doubleTaps
                    r.scope.launch {
                        delay(COMIC_TAP_WAIT)
                        if (r.doubleTaps != taps || r.inComicFocus || r.zoom > 1.01f) return@launch
                        val layout = r.requireComicLayout(p)
                        if (comicFocus == ComicFocusMode.BALLOON && layout != null) {
                            val tol = if (touch) 0.032f else 0.016f
                            val bHit = ComicCameraMath.hitTestBalloon(layout.allBalloons(), nx, ny, tol, tol)
                            if (bHit != null) {
                                r.openBalloon(p, bHit, ReaderFocusState.FullPage, balloonOriginInScreen(bHit.bounds))
                                return@launch
                            }
                        } else if (comicFocus == ComicFocusMode.GUIDED && layout != null) {
                            if (layout.hasGuidedPanels) {
                                val pIdx = ComicCameraMath.hitTestPanel(layout.panels, nx, ny)
                                if (pIdx != null) {
                                    r.enterPanelFocus(p, pIdx)
                                    return@launch
                                }
                            } else {
                                // Página splash sem sub-quadros: tocar direto em um balão já amplia a fala.
                                val tol = if (touch) 0.032f else 0.016f
                                val bHit = ComicCameraMath.hitTestBalloon(layout.allBalloons(), nx, ny, tol, tol)
                                if (bHit != null) {
                                    r.openBalloon(p, bHit, ReaderFocusState.FullPage, balloonOriginInScreen(bHit.bounds))
                                    return@launch
                                }
                            }
                        }
                        if (turn) r.turn((x > 0.5f) != r.rightToLeft) else if (touch) r.bars = !r.bars
                    }
                    return
                }

                val x = (origin.x + at.x) / areaWidth
                val zoomed = r.mode != ViewMode.SCROLL && r.zoom > 1.01f
                val turn = r.mode != ViewMode.SCROLL && (touch || r.comic) && !zoomed && (x < 0.28f || x > 0.72f)
                if (!turn && !touch) return
                // Espera para ver se é um toque duplo (zoom) antes de virar a página ou mostrar as barras.
                val taps = r.doubleTaps
                r.scope.launch {
                    delay(DOUBLE_TAP_WAIT)
                    if (r.doubleTaps != taps) return@launch
                    if (turn) r.turn((x > 0.5f) != r.rightToLeft) else r.bars = !r.bars
                }
            }
            else -> Unit
        }
    }

    fun finish(points: List<Offset>, tool: EditTool) {
        val a = u(points.first())
        val b = u(points.last())
        val color = settings.penColor
        when (tool) {
            EditTool.READ -> Unit
            EditTool.HIGHLIGHT, EditTool.UNDERLINE, EditTool.STRIKE -> r.select(p, a, b) { s ->
                val kind = when (tool) { EditTool.HIGHLIGHT -> MarkKind.HIGHLIGHT; EditTool.UNDERLINE -> MarkKind.UNDERLINE; else -> MarkKind.STRIKE }
                r.selection = null
                r.edit(p) { it.mark(p, kind, s.boxes, if (tool == EditTool.HIGHLIGHT) settings.markColor else color) }
            }
            EditTool.PEN -> if (points.size > 1) r.edit(p) { it.ink(p, listOf(points.map { o -> u(o) }), color, settings.penWidth) }
            EditTool.RECT, EditTool.ELLIPSE, EditTool.LINE, EditTool.ARROW -> {
                val kind = when (tool) { EditTool.RECT -> ShapeKind.RECT; EditTool.ELLIPSE -> ShapeKind.ELLIPSE; EditTool.LINE -> ShapeKind.LINE; else -> ShapeKind.ARROW }
                r.edit(p) { it.shape(p, kind, a, b, color, settings.penWidth, false) }
            }
            EditTool.REDACT -> r.edit(p) { it.redact(p, listOf(PageBox.of(a.x, a.y, b.x, b.y))) }
            EditTool.MOVE -> r.picked?.let { (pp, n) ->
                if (pp != p) return@let
                val dx = b.x - a.x
                val dy = b.y - a.y
                val box = n.box
                val corner = abs(a.x - box.x1) < 14f / scale * 2 && abs(a.y - box.y1) < 14f / scale * 2
                val to = if (corner) PageBox(box.x0, box.y0, maxOf(box.x0 + 8f, box.x1 + dx), maxOf(box.y0 + 8f, box.y1 + dy)) else box.moved(dx, dy)
                r.edit(p) { it.moveNote(p, n.index, to) }
            }
            else -> Unit
        }
    }

    Canvas(
        Modifier.fillMaxSize().onGloballyPositioned {
            origin = it.positionInRoot()
            if (r.comicGuidedAvailable && r.mode == ViewMode.SCROLL) {
                r.pageBaseRects[p] = ScreenRect(origin.x, origin.y, origin.x + pageW, origin.y + pageH)
            }
        }.pointerInput(p, scale, r.editing, r.tool, r.comic, settings.comicFocus) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val touch = down.type == PointerType.Touch
                touchState.value = touch
                if (down.isConsumed || r.inComicFocus) return@awaitEachGesture
                val tool = if (r.editing) r.tool else EditTool.READ
                val start = down.position
                val isSecondary = currentEvent.buttons.isSecondaryPressed
                val shiftHeld = currentEvent.keyboardModifiers.isShiftPressed
                // Botão direito no PC sobre quadrinho: lupa direta no balão de fala.
                if (r.comicGuidedAvailable && tool == EditTool.READ && isSecondary && settings.comicFocus != ComicFocusMode.OFF) {
                    down.consume()
                    tryOpenBalloonFromFullPage(start, touch = false, generous = true)
                    while (true) {
                        val e = awaitPointerEvent()
                        e.changes.forEach { it.consume() }
                        if (e.changes.none { it.pressed }) return@awaitEachGesture
                    }
                }
                if (tool == EditTool.MOVE) {
                    // Agarra o que estiver sob o dedo antes de arrastar.
                    val v = u(start)
                    val hit = r.notes[p].orEmpty().lastOrNull { it.movable && it.box.grow(6f).contains(v.x, v.y) }
                    if (hit != null && r.picked?.second?.index != hit.index) r.picked = p to hit
                    r.grabbing = hit != null
                }
                // Ampliada, a página se move com o mouse; o texto é selecionado segurando o botão antes de arrastar.
                val dragging = (tool.drags && tool != EditTool.MOVE) || (tool == EditTool.MOVE && r.grabbing) || (tool == EditTool.READ && !touch && !r.comic && r.zoom <= 1.01f)
                if (dragging) {
                    val pts = arrayListOf(start)
                    var moved = false
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.changes.count { it.pressed } > 1) { draft = null; return@awaitEachGesture }
                        val c = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        if (!moved && (c.position - start).getDistance() > viewConfiguration.touchSlop) moved = true
                        if (moved && !c.isConsumed) {
                            c.consume()
                            pts += c.position
                            draft = Draft(p, tool, if (tool == EditTool.PEN) pts.map { u(it) } else listOf(u(start), u(c.position)))
                            if (tool == EditTool.READ || tool.marks) r.select(p, u(start), u(c.position))
                        }
                    }
                    draft = null
                    if (moved) finish(pts, tool) else tap(start, touch, shiftHeld)
                } else {
                    val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() ?: Unit }
                    when {
                        up is PointerInputChange -> tap(start, touch, shiftHeld)
                        up == null && tool == EditTool.READ && r.comicGuidedAvailable && settings.comicFocus != ComicFocusMode.OFF && r.zoom <= 1.01f -> {
                            // Toque longo em quadrinhos: magnifica o balão diretamente sobre a página inteira.
                            tryOpenBalloonFromFullPage(start, touch = touch, generous = true)
                        }
                        up == null && tool == EditTool.READ && !r.comic -> {
                            // Toque longo: seleciona a palavra e deixa arrastar para aumentar.
                            r.select(p, u(start), u(start))
                            while (true) {
                                val e = awaitPointerEvent()
                                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                c.consume()
                                r.select(p, u(start), u(c.position))
                            }
                        }
                    }
                }
            }
        },
    ) {
        val k = scale
        fun rect(b: PageBox, c: Color) = drawRect(c, Offset(b.x0 * k, b.y0 * k), Size(b.width * k, b.height * k))
        r.hitBoxes[p]?.forEach { rect(it, Color(0x66F5C76B)) }
        r.selection?.let { (sp, s) -> if (sp == p) s.boxes.forEach { rect(it, accent.copy(alpha = 0.3f)) } }
        if (!r.editing) r.fields[p]?.forEach { rect(it.box, Color(0x142A5DB0)) }
        if (r.editing && r.tool == EditTool.MOVE) r.notes[p]?.filter { it.movable }?.forEach { outline(it.box, k, Color(0x552A5DB0), 1f) }
        r.picked?.let { (pp, n) ->
            if (pp == p) {
                outline(n.box, k, accent, 2f)
                drawCircle(accent, 7.dp.toPx(), Offset(n.box.x1 * k, n.box.y1 * k))
            }
        }
        draft?.let { dr -> if (dr.page == p) drawDraft(dr, k, Color(0xFF000000.toInt() or settings.penColor), settings.penWidth) }
    }
}

private fun PageBox.grow(m: Float) = PageBox(x0 - m, y0 - m, x1 + m, y1 + m)

private fun DrawScope.outline(b: PageBox, k: Float, c: Color, w: Float) =
    drawRect(c, Offset(b.x0 * k, b.y0 * k), Size(b.width * k, b.height * k), style = Stroke(w.dp.toPx()))

private fun DrawScope.drawDraft(d: Draft, k: Float, color: Color, width: Float) {
    val pts = d.points.map { Offset(it.x * k, it.y * k) }
    if (pts.size < 2) return
    val a = pts.first()
    val b = pts.last()
    val stroke = Stroke(maxOf(1.5f, width * k), cap = androidx.compose.ui.graphics.StrokeCap.Round)
    when (d.tool) {
        EditTool.PEN -> drawPath(Path().apply { moveTo(a.x, a.y); pts.drop(1).forEach { lineTo(it.x, it.y) } }, color, style = stroke)
        EditTool.RECT -> drawRect(color, Offset(minOf(a.x, b.x), minOf(a.y, b.y)), Size(abs(b.x - a.x), abs(b.y - a.y)), style = stroke)
        EditTool.ELLIPSE -> drawOval(color, Offset(minOf(a.x, b.x), minOf(a.y, b.y)), Size(abs(b.x - a.x), abs(b.y - a.y)), style = stroke)
        EditTool.LINE, EditTool.ARROW -> drawLine(color, a, b, stroke.width, androidx.compose.ui.graphics.StrokeCap.Round)
        EditTool.REDACT -> drawRect(Color(0x99000000), Offset(minOf(a.x, b.x), minOf(a.y, b.y)), Size(abs(b.x - a.x), abs(b.y - a.y)))
        EditTool.MOVE -> drawLine(Color(0x882A5DB0), a, b, 2.dp.toPx())
        else -> Unit
    }
}

// ---- Seleção de texto

@Composable
private fun BoxScope.SelectionActions(r: ReaderState) {
    val s = r.selection ?: return
    if (r.editing && r.tool.marks) return
    Panel(Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp).safeDrawingPadding()) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.Rounded.ContentCopy, "Copiar", "Copia o texto selecionado.", "Ctrl+C") { r.copySelection() }
            if (r.editable) {
                val color = r.app.settings.now.markColor
                Tool(Icons.Rounded.BorderColor, "Marcar", "Pinta o fundo do trecho, como um marca-texto.") {
                    val (p, sel) = s
                    r.selection = null
                    r.edit(p) { it.mark(p, MarkKind.HIGHLIGHT, sel.boxes, color) }
                }
            }
            Tool(Icons.Rounded.Search, "Buscar este trecho") {
                r.query = s.second.text.take(80)
                r.search(r.query)
                r.panel = SidePanel.SEARCH
                r.selection = null
            }
            Tool(Icons.Rounded.Close, "Fechar") { r.selection = null }
        }
    }
}

// ---- Barras

@Composable
private fun BoxScope.Bars(r: ReaderState, settings: Settings) {
    val bar = pal.page.copy(alpha = 0.96f)
    Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().onSizeChanged { r.topBar = it.height }.background(bar).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.AutoMirrored.Rounded.ArrowBack, "Voltar para a biblioteca", shortcut = "Esc") { r.close() }
            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                Text(r.book.title + if (r.modified) " •" else "", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (r.app.platform.isDesktop || !r.editing) Text(subtitleOf(r), style = MaterialTheme.typography.bodySmall, color = pal.soft, maxLines = 1)
            }
            Tool(Icons.AutoMirrored.Rounded.List, "Sumário e páginas", "Capítulos, marcadores e miniaturas das páginas.", selected = r.panel in setOf(SidePanel.TOC, SidePanel.MARKS, SidePanel.THUMBS)) {
                r.panel = if (r.panel == SidePanel.NONE || r.panel == SidePanel.SEARCH) (if (r.toc.isNotEmpty()) SidePanel.TOC else SidePanel.THUMBS) else SidePanel.NONE
            }
            if (!r.comic) {
                Tool(Icons.Rounded.Search, "Buscar no texto", "Encontra palavras em todas as páginas, sem ligar para acentos.", "Ctrl+F", selected = r.panel == SidePanel.SEARCH) {
                    r.panel = if (r.panel == SidePanel.SEARCH) SidePanel.NONE else SidePanel.SEARCH
                }
            }
            val mark = r.marked()
            Tool(if (mark != null) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, if (mark != null) "Tirar marcador" else "Marcar esta página", "Guarda a página para voltar depois.", "Ctrl+D", selected = mark != null) { r.toggleMark() }
            if (r.comicGuidedAvailable) ComicModeButton(r, settings)
            ViewMenu(r, settings)
            if (r.editable) Tool(Icons.Rounded.Edit, if (r.editing) "Fechar ferramentas" else "Editar PDF", "Marcar, escrever, desenhar, assinar, preencher, corrigir texto e organizar páginas.", selected = r.editing) { r.toggleEditing() }
            MoreMenu(r)
        }
        if (r.editing) EditBar(r, settings)
    }
    if (!r.editing) BottomSlider(r, Modifier.align(Alignment.BottomCenter).onSizeChanged { r.bottomBar = it.height }.background(bar))
}

private fun subtitleOf(r: ReaderState): String {
    val n = r.pageCount
    if (n == 0) return ""
    val pages = if (r.mode == ViewMode.DOUBLE) r.spreads.getOrNull(r.spreadOf(r.page)).orEmpty() else listOf(r.page)
    val label = if (pages.size == 2) "${pages.min() + 1}–${pages.max() + 1}" else "${r.page + 1}"
    val pct = if (n > 1) " · ${(r.page * 100 / (n - 1))}%" else ""
    return "Página $label de $n$pct"
}

@Composable
private fun BottomSlider(r: ReaderState, modifier: Modifier) {
    if (r.pageCount < 2) return
    var drag by remember { mutableStateOf<Float?>(null) }
    Row(modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Tool(Icons.AutoMirrored.Rounded.NavigateBefore, "Página anterior", shortcut = "←") { r.turn(r.rightToLeft) }
        val v = drag ?: r.page.toFloat()
        Slider(
            if (r.rightToLeft) r.pageCount - 1 - v else v,
            { x -> drag = if (r.rightToLeft) r.pageCount - 1 - x else x },
            Modifier.weight(1f).hint("Ir para", "Arraste para ir a qualquer página."),
            valueRange = 0f..(r.pageCount - 1).toFloat(),
            onValueChangeFinished = { drag?.let { r.goTo(it.roundToInt()) }; drag = null },
        )
        Text(
            "${v.roundToInt() + 1} / ${r.pageCount}", Modifier.clip(RoundedCornerShape(6.dp)).clickable { r.ask = Ask.GoTo }.hint("Ir para a página", "Digite o número da página.", "Ctrl+G").padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelLarge,
        )
        Tool(Icons.AutoMirrored.Rounded.NavigateNext, "Próxima página", shortcut = "→") { r.turn(!r.rightToLeft) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ViewMenu(r: ReaderState, settings: Settings) {
    var open by remember { mutableStateOf(false) }
    Box {
        Tool(Icons.Rounded.AutoStories, "Aparência da leitura", "Modo de páginas, cores, tamanho da letra e zoom.") { open = true }
        DropdownMenu(open, { open = false }) {
            Column(Modifier.width(320.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Páginas", style = MaterialTheme.typography.labelLarge, color = pal.soft)
                ViewMode.entries.forEach { m ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { r.changeMode(m) }.hint(m.label, m.what).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(r.mode == m, null)
                        Spacer(Modifier.width(8.dp))
                        Text(m.label)
                    }
                }
                if (r.mode != ViewMode.SCROLL) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { r.flipDirection() }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(r.rightToLeft, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Da direita para a esquerda (mangá)")
                    }
                }
                if (r.comicGuidedAvailable) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .clickable { r.setComicFocusMode(if (settings.comicFocus == ComicFocusMode.OFF) ComicFocusMode.GUIDED else ComicFocusMode.OFF) }
                            .padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Ampliar quadros ao tocar", style = MaterialTheme.typography.bodyMedium)
                            Text("Toque em um quadro para ampliar; toque em um balão para ler maior.", style = MaterialTheme.typography.bodySmall, color = pal.soft)
                        }
                        Switch(settings.comicFocus != ComicFocusMode.OFF, { on ->
                            r.setComicFocusMode(if (on) ComicFocusMode.GUIDED else ComicFocusMode.OFF)
                        })
                    }
                    if (settings.comicFocus != ComicFocusMode.OFF) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(ComicFocusMode.GUIDED, ComicFocusMode.BALLOON).forEach { m ->
                                FilterChip(settings.comicFocus == m, { r.setComicFocusMode(m) }, { Text(m.label) })
                            }
                        }
                        TextButton({ open = false; r.startGuidedReading() }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                            Icon(Icons.Rounded.ZoomIn, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Ampliar 1º quadro desta página")
                        }
                    }
                }
                Text("Cores", style = MaterialTheme.typography.labelLarge, color = pal.soft)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(PageTint.NONE to "Claro", PageTint.SEPIA to "Sépia", PageTint.DARK to "Escuro").forEach { (t, l) ->
                        FilterChip(settings.tint == t, { r.setTint(t) }, { Text(l) })
                    }
                }
                if (r.reflow) {
                    Text("Texto", style = MaterialTheme.typography.labelLarge, color = pal.soft)
                    Labeled("Tamanho da letra", "${settings.textSize.roundToInt()}") {
                        Slider(settings.textSize, { v -> r.app.settings.update { it.copy(textSize = v) } }, valueRange = 11f..34f, onValueChangeFinished = { r.relayout() })
                    }
                    Labeled("Espaço entre linhas", "%.1f".format(settings.lineHeight)) {
                        Slider(settings.lineHeight, { v -> r.app.settings.update { it.copy(lineHeight = v) } }, valueRange = 1f..2.2f, onValueChangeFinished = { r.relayout() })
                    }
                    Labeled("Margens", "%.1f".format(settings.margin)) {
                        Slider(settings.margin, { v -> r.app.settings.update { it.copy(margin = v) } }, valueRange = 0.2f..3f, onValueChangeFinished = { r.relayout() })
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        app.ninive.core.TextFont.entries.forEach { f -> FilterChip(settings.font == f, { r.app.settings.update { it.copy(font = f) }; r.relayout() }, { Text(f.label) }) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Justificar", Modifier.weight(1f))
                        Switch(settings.justify, { v -> r.app.settings.update { it.copy(justify = v) }; r.relayout() })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Estilo original do livro", Modifier.weight(1f))
                        Switch(settings.publisherStyles, { v -> r.app.settings.update { it.copy(publisherStyles = v) }; r.relayout() })
                    }
                } else {
                    Labeled("Zoom", "${(r.zoom * 100).roundToInt()}%") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Tool(Icons.Rounded.ZoomOut, "Diminuir", shortcut = "Ctrl+-") { r.zoomBy(0.8f) }
                            Tool(Icons.Rounded.ZoomIn, "Aumentar", shortcut = "Ctrl++") { r.zoomBy(1.25f) }
                            TextButton({ r.zoom = 1f; r.pan = Offset.Zero }) { Text("Caber na tela") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Labeled(name: String, value: String, content: @Composable () -> Unit) {
    Column {
        Row {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = pal.soft)
        }
        content()
    }
}

@Composable
private fun MoreMenu(r: ReaderState) {
    var open by remember { mutableStateOf(false) }
    Box {
        Tool(Icons.Rounded.MoreVert, "Mais opções") { open = true }
        DropdownMenu(open, { open = false }) {
            @Composable
            fun item(t: String, icon: androidx.compose.ui.graphics.vector.ImageVector, a: () -> Unit) = DropdownMenuItem({ Text(t) }, { open = false; a() }, leadingIcon = { Icon(icon, null) })
            if (r.app.platform.isDesktop) item(if (r.app.platform.fullscreen) "Sair da tela cheia" else "Tela cheia", Icons.Rounded.Fullscreen) { r.app.platform.fullscreen = !r.app.platform.fullscreen }
            else item(if (r.app.platform.fullscreen) "Mostrar barras do sistema" else "Tela cheia", Icons.Rounded.Fullscreen) { r.app.platform.fullscreen = !r.app.platform.fullscreen }
            item("Ir para a página…", Icons.Rounded.Numbers) { r.ask = Ask.GoTo }
            if (r.editable) {
                item("Salvar", Icons.Rounded.Save) { r.save() }
                item("Salvar uma cópia…", Icons.Rounded.SaveAs) { r.saveCopy() }
                item("Proteger com senha…", Icons.Rounded.Lock) { r.ask = Ask.Password }
                item("Organizar páginas…", Icons.Rounded.GridView) { r.ask = Ask.Pages }
            } else {
                item("Salvar como PDF…", Icons.Rounded.PictureAsPdf) { r.app.exportPdf(r.book) }
            }
            if (r.book.format.isPlainText) item("Editar texto", Icons.Rounded.EditNote) { r.app.edit(r.book) }
            r.nextInSeries()?.let { n -> item("Próxima: ${n.title}", Icons.AutoMirrored.Rounded.NavigateNext) { r.app.open(n) } }
            item("Detalhes", Icons.Rounded.Info) { r.app.dialog = Dialog.Details(r.book.id) }
            item("Mostrar na pasta", Icons.Rounded.FolderOpen) { r.app.platform.reveal(r.book.file) }
            if (r.app.platform.canShare) item("Compartilhar", Icons.Rounded.Share) { r.app.platform.share(r.book.file) }
        }
    }
}

// ---- Painel lateral

@Composable
private fun SidePanelView(r: ReaderState, modifier: Modifier) {
    Column(modifier.background(pal.side).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = if (r.bars || r.editing) 56.dp else 0.dp)) {
        if (r.panel == SidePanel.SEARCH) return@Column SearchPanel(r)
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val tabs = listOfNotNull(if (r.toc.isNotEmpty()) SidePanel.TOC to "Sumário" else null, SidePanel.MARKS to "Marcadores", SidePanel.THUMBS to "Páginas")
            tabs.forEach { (t, l) -> FilterChip(r.panel == t, { r.panel = t }, { Text(l) }, Modifier.padding(end = 6.dp)) }
            Spacer(Modifier.weight(1f))
            Tool(Icons.Rounded.Close, "Fechar painel") { r.panel = SidePanel.NONE }
        }
        val close = !r.app.platform.isDesktop
        fun go(p: Int) { r.goTo(p); if (close) r.panel = SidePanel.NONE }
        when (r.panel) {
            SidePanel.TOC -> {
                val current = r.toc.lastOrNull { it.page <= r.page }
                androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize()) {
                    items(r.toc.size) { i ->
                        val t = r.toc[i]
                        Row(
                            Modifier.fillMaxWidth().background(if (t == current) pal.accentSoft else Color.Transparent).clickable { go(t.page) }.padding(start = 16.dp + 14.dp * t.depth, end = 14.dp, top = 9.dp, bottom = 9.dp),
                        ) {
                            Text(t.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (!r.reflow) Text("${t.page + 1}", style = MaterialTheme.typography.bodySmall, color = pal.soft)
                        }
                    }
                }
            }
            SidePanel.MARKS -> {
                if (r.marks.isEmpty()) Text("Nenhum marcador. Use o botão de marcador no alto para guardar uma página.", Modifier.padding(16.dp), color = pal.soft)
                androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize()) {
                    items(r.marks.size) { i ->
                        val m = r.marks[i]
                        Row(Modifier.fillMaxWidth().clickable { go(r.markPage(m)) }.padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Página ${r.markPage(m) + 1}", style = MaterialTheme.typography.titleSmall)
                                if (m.label.isNotBlank()) Text(m.label, style = MaterialTheme.typography.bodySmall, color = pal.soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Tool(Icons.Rounded.Close, "Apagar marcador") { r.removeMark(m) }
                        }
                    }
                }
            }
            else -> Thumbs(r, Modifier.fillMaxSize(), selected = setOf(r.page)) { go(it) }
        }
    }
}

@Composable
fun Thumbs(r: ReaderState, modifier: Modifier, selected: Set<Int>, onLong: ((Int) -> Unit)? = null, onClick: (Int) -> Unit) {
    val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState(maxOf(0, selected.minOrNull() ?: 0))
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        androidx.compose.foundation.lazy.grid.GridCells.Adaptive(96.dp), modifier, grid, PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(r.pageCount, key = { "${r.layoutVersion}/$it" }) { p ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val ratio = r.size(p).ratio
                var image by remember(p, r.version(p)) { mutableStateOf<ImageBitmap?>(null) }
                LaunchedEffect(p, r.version(p)) { image = r.draw(p, 180, small = true) }
                val on = p in selected
                Box(
                    Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.4f, 2f)).background(Color.White)
                        .border(if (on) 3.dp else 1.dp, if (on) pal.accent else pal.line)
                        .combinedClickable(onLongClick = onLong?.let { { it(p) } }) { onClick(p) },
                ) { image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } }
                Text("${p + 1}", style = MaterialTheme.typography.labelSmall, color = if (on) pal.accent else pal.soft)
            }
        }
    }
}

@Composable
private fun SearchPanel(r: ReaderState) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            r.query, { r.query = it; r.search(it) }, Modifier.weight(1f).focusRequester(focus).onKeyEvent {
                if (it.type == KeyEventType.KeyDown && it.key == Key.Enter) { r.nextHit(!it.isShiftPressed); true } else false
            },
            singleLine = true, placeholder = { Text("Buscar no texto") },
        )
        Tool(Icons.Rounded.Close, "Fechar busca") { r.panel = SidePanel.NONE }
    }
    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            when {
                r.searching -> "Procurando… ${r.hits.size} páginas até agora"
                r.query.isBlank() -> "Ignora maiúsculas e acentos."
                r.hits.isEmpty() -> "Nada encontrado."
                else -> "${r.hits.sumOf { it.count }} ocorrências em ${plural(r.hits.size, "página", "páginas")}"
            },
            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = pal.soft,
        )
        if (r.hits.isNotEmpty()) {
            Tool(Icons.Rounded.KeyboardArrowUp, "Anterior", shortcut = "Shift+Enter", size = 34.dp) { r.nextHit(false) }
            Tool(Icons.Rounded.KeyboardArrowDown, "Próxima", shortcut = "Enter", size = 34.dp) { r.nextHit(true) }
        }
    }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize()) {
        items(r.hits.size) { i ->
            val h = r.hits[i]
            Column(
                Modifier.fillMaxWidth().background(if (h.page == r.page) pal.accentSoft else Color.Transparent).clickable {
                    r.goTo(h.page)
                    if (!r.app.platform.isDesktop) r.panel = SidePanel.NONE
                }.padding(horizontal = 16.dp, vertical = 9.dp),
            ) {
                Text("Página ${h.page + 1}" + if (h.count > 1) " · ${h.count}×" else "", style = MaterialTheme.typography.labelLarge, color = pal.accent)
                Text(h.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

