package app.ninive.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import app.ninive.core.Book
import app.ninive.core.BookDoc
import app.ninive.core.BookException
import app.ninive.core.Bookmark
import app.ninive.core.Box
import app.ninive.core.PageLink
import app.ninive.core.PageSize
import app.ninive.core.PageTint
import app.ninive.core.PasswordNeeded
import app.ninive.core.Shelves
import app.ninive.core.TextLayout
import app.ninive.core.TextSelection
import app.ninive.core.TocItem
import app.ninive.core.comic.BalloonRegion
import app.ninive.core.comic.CameraTransform
import app.ninive.core.comic.ComicCameraMath
import app.ninive.core.comic.PageLayout
import app.ninive.core.comic.PageLayoutCache
import app.ninive.core.comic.ReaderFocusState
import app.ninive.core.comic.ReadingDirection
import app.ninive.core.comic.ReadingOrderSorter
import app.ninive.core.comic.ScreenRect
import app.ninive.core.docs.ComicDoc
import app.ninive.core.docs.FormField
import app.ninive.core.docs.Note
import app.ninive.core.docs.PdfEditor
import app.ninive.core.docs.TextLine
import app.ninive.core.docs.Tints
import app.ninive.core.docs.Vec
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.math.abs

sealed interface Phase {
    data object Loading : Phase
    data class Password(val wrong: Boolean) : Phase
    data class Failed(val message: String) : Phase
    data object Open : Phase
}

enum class SidePanel { NONE, TOC, MARKS, THUMBS, SEARCH }

enum class EditTool(val label: String, val what: String) {
    READ("Ler e selecionar", "Seleciona texto, abre links e preenche formulários."),
    MOVE("Mover e apagar", "Clique em algo que você colocou na página para mover, mudar o tamanho ou apagar."),
    HIGHLIGHT("Marca-texto", "Arraste sobre o texto para pintar o fundo."),
    UNDERLINE("Sublinhar", "Arraste sobre o texto para sublinhar."),
    STRIKE("Riscar", "Arraste sobre o texto para passar um risco."),
    PEN("Caneta", "Desenhe à mão livre."),
    RECT("Retângulo", "Arraste para desenhar um retângulo."),
    ELLIPSE("Elipse", "Arraste para desenhar um círculo ou elipse."),
    LINE("Linha", "Arraste para desenhar uma linha reta."),
    ARROW("Seta", "Arraste do começo até a ponta da seta."),
    TEXT("Caixa de texto", "Clique onde o texto novo deve ficar."),
    NOTE("Nota", "Clique para deixar um lembrete, que aparece como um ícone na página."),
    EDIT_TEXT("Corrigir texto", "Clique em uma linha do documento para reescrever o que está nela."),
    REDACT("Apagar trecho", "Arraste sobre o que deve sumir. O conteúdo é retirado do arquivo de verdade e fica uma tarja preta."),
    ;

    val drags get() = this in setOf(HIGHLIGHT, UNDERLINE, STRIKE, PEN, RECT, ELLIPSE, LINE, ARROW, REDACT)
    val marks get() = this == HIGHLIGHT || this == UNDERLINE || this == STRIKE
}

sealed interface Ask {
    data class FreeText(val page: Int, val at: Vec) : Ask
    data class NewNote(val page: Int, val at: Vec) : Ask
    data class EditNote(val page: Int, val note: Note) : Ask
    data class ShowNote(val text: String) : Ask
    data class Line(val page: Int, val line: TextLine) : Ask
    data class Field(val page: Int, val field: FormField) : Ask
    data object Signature : Ask
    data object GoTo : Ask
    data object Pages : Ask
    data object Password : Ask
    data object Unsaved : Ask
    data class Link(val uri: String) : Ask
}

data class Hit(val page: Int, val count: Int, val snippet: String)

/** Um documento aberto. Tudo que toca o arquivo passa por uma única linha de execução. */
class ReaderState(val app: AppState, book: Book) {
    var book by mutableStateOf(book)
        private set
    private val thread = Executors.newSingleThreadExecutor { Thread(null, it, "leitor", 8L * 1024 * 1024).apply { isDaemon = true } }.asCoroutineDispatcher()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var doc: BookDoc? = null
    private var password: String? = null

    var phase by mutableStateOf<Phase>(Phase.Loading)
        private set
    var pageCount by mutableIntStateOf(0)
        private set
    var page by mutableIntStateOf(0)
        private set
    private val sizes = mutableStateMapOf<Int, PageSize>()
    private var firstSize = PageSize(420f, 620f)

    /** Muda quando as páginas são refeitas: a tela recomeça dali. */
    var layoutVersion by mutableIntStateOf(0)
        private set
    private val versions = mutableStateMapOf<Int, Int>()
    private var allVersion by mutableIntStateOf(0)
    var spreads by mutableStateOf<List<List<Int>>>(emptyList())
        private set
    val jumps = MutableSharedFlow<Int>(extraBufferCapacity = 8)

    var mode by mutableStateOf(app.settings.now.mode(book.category))
        private set
    var rightToLeft by mutableStateOf(book.rightToLeft)
        private set
    var reflow by mutableStateOf(false)
        private set
    var editable by mutableStateOf(false)
        private set
    var comic by mutableStateOf(false)
        private set

    /** Recursos de foco quadro a quadro e lupa de balões: exclusivos para arquivos de quadrinhos (CBZ/CBR/CB7/CBT). */
    val comicGuidedAvailable: Boolean get() = comic && book.format.isComicArchive
    var focus by mutableStateOf<ReaderFocusState>(ReaderFocusState.FullPage)
        private set
    val inComicFocus: Boolean get() = comicGuidedAvailable && focus != ReaderFocusState.FullPage
    val activePanelFocus: ReaderFocusState.PanelFocus?
        get() = if (!comicGuidedAvailable) null
        else (focus as? ReaderFocusState.PanelFocus) ?: ((focus as? ReaderFocusState.BalloonOverlay)?.returnState as? ReaderFocusState.PanelFocus)

    val comicLayouts = mutableStateMapOf<Int, PageLayout>()
    private val layoutCache = PageLayoutCache(app.engine.layoutCacheDir)
    private val refinedPanels = HashSet<String>()
    private var prefetchJob: Job? = null
    private var panelRefineJob: Job? = null
    private var balloonLoadJob: Job? = null
    private var steppingCrossPage = false

    /** Retângulo base (escala 1.0) de cada página visível dentro da viewport do leitor. */
    val pageBaseRects = mutableMapOf<Int, ScreenRect>()
    var readerViewport by mutableStateOf(0f to 0f)
    var panelHudInsets by mutableStateOf(0f to 0f)
    var currentBaseCamera by mutableStateOf(CameraTransform.Identity)
    var currentCamera by mutableStateOf(CameraTransform.Identity)

    /** Zoom e arraste livres dentro de um quadro em foco (pinça, toque duplo ou Ctrl+roda). */
    var panelZoom by mutableFloatStateOf(1f)
    var panelPan by mutableStateOf(Offset.Zero)
    var panelGestureActive by mutableStateOf(false)
    var panelDoubleTaps = 0

    /** Recorte HD e posição inicial de tela do balão atualmente ampliado (animação Hero). */
    var balloonImage by mutableStateOf<ImageBitmap?>(null)
        private set
    var balloonCropSize by mutableStateOf(0 to 0)
        private set
    var balloonOriginScreen by mutableStateOf<ScreenRect?>(null)
        private set
    /** Dica curta exibida uma única vez na sessão ao entrar no zoom por quadro. */
    var comicHintDismissed by mutableStateOf(false)

    var zoom by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)

    /** Rolagem contínua ampliada: a tela de rolagem registra aqui como ampliar, mover e deslizar. */
    var scrollX by mutableFloatStateOf(0f)
    var scrollZoom: ((zoom: Float, center: Offset) -> Unit)? = null
    var scrollPan: ((Offset) -> Unit)? = null
    var scrollFling: ((Offset) -> Unit)? = null

    /** Ferramenta de mover: há uma anotação sob o dedo (senão, arrastar move a página). */
    var grabbing = false

    /** Arrastar com um dedo (ou o mouse) move a página ampliada, em vez de desenhar ou marcar. */
    val dragsPage get() = zoom > 1.01f && (!editing || !(tool.drags || (tool == EditTool.MOVE && grabbing)))
    fun panBy(d: Offset) { if (mode == ViewMode.SCROLL) scrollPan?.invoke(d) else pan += d }
    var bars by mutableStateOf(true)

    /** Página ampliada encostada no alto / no pé da tela. */
    var edges = true to true
    fun atEdge(down: Boolean) = if (down) edges.second else edges.first
    var topBar by mutableStateOf(0)
    var bottomBar by mutableStateOf(0)
    var panel by mutableStateOf(SidePanel.NONE)
    var toc by mutableStateOf<List<TocItem>>(emptyList())
        private set
    val links = mutableStateMapOf<Int, List<PageLink>>()
    val notes = mutableStateMapOf<Int, List<Note>>()
    val fields = mutableStateMapOf<Int, List<FormField>>()

    // ---- Busca
    var query by mutableStateOf("")
    val hits = mutableStateListOf<Hit>()
    val hitBoxes = mutableStateMapOf<Int, List<Box>>()
    var searching by mutableStateOf(false)
        private set
    private var searchJob: Job? = null

    // ---- Seleção e edição
    var selection by mutableStateOf<Pair<Int, TextSelection>?>(null)
    private var selectJob: Job? = null
    var editing by mutableStateOf(false)
        private set
    var tool by mutableStateOf(EditTool.READ)
        private set
    var picked by mutableStateOf<Pair<Int, Note>?>(null)
    var ask by mutableStateOf<Ask?>(null)
    var modified by mutableStateOf(false)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    private var saveProgress: Job? = null
    private var viewport = 0f to 0f
    private var disposed = false

    init {
        load(null)
    }

    suspend fun <T> use(block: (BookDoc) -> T): T? = withContext(thread) { doc?.let(block) }

    private val settings get() = app.settings.now

    private fun textLayout() = TextLayout(
        width = viewport.first, height = viewport.second, fontSize = settings.textSize, margin = settings.margin, lineHeight = settings.lineHeight,
        font = settings.font, justify = settings.justify, publisherStyles = settings.publisherStyles,
        ink = if (settings.tint == PageTint.NONE) null else "%06X".format(Tints.ink(settings.tint)),
    )

    fun load(pass: String?) {
        phase = Phase.Loading
        scope.launch {
            try {
                val count = withContext(thread) {
                    val d = app.engine.open(book.file, pass)
                    if (disposed) {
                        d.close()
                        return@withContext 0
                    }
                    doc?.close()
                    doc = d
                    password = pass
                    reflow = d.isReflowable
                    editable = d is PdfEditor
                    comic = d is ComicDoc
                    if (reflow && viewport.first > 0) d.relayout(textLayout(), 0)
                    firstSize = d.pageSize(0)
                    d.pageCount
                }
                if (disposed) return@launch
                val b = book
                val start = if (b.finished && b.progress > 0.99f) 0 else Math.round(b.progress * (count - 1))
                reset(count, start)
                phase = Phase.Open
                if (settings.keepScreenOn) app.platform.keepScreenOn(true)
                readDetails()
                if (comicGuidedAvailable && settings.comicFocus != ComicFocusMode.OFF) prefetchComicLayouts(start)
            } catch (e: CancellationException) {
                throw e
            } catch (e: PasswordNeeded) {
                phase = Phase.Password(e.wrong)
            } catch (e: Throwable) {
                phase = Phase.Failed((e as? BookException)?.message ?: "Não foi possível abrir este arquivo. Ele pode estar danificado.")
            }
        }
    }

    private fun reset(count: Int, at: Int) = Snapshot.withMutableSnapshot {
        pageCount = count
        page = at.coerceIn(0, maxOf(0, count - 1))
        sizes.clear()
        links.clear()
        notes.clear()
        fields.clear()
        hitBoxes.clear()
        selection = null
        picked = null
        allVersion++
        layoutVersion++
        makeSpreads()
    }

    private var details: Job? = null

    /** Tamanho real de cada página e sumário, em segundo plano. */
    private fun readDetails() {
        details?.cancel()
        details = scope.launch {
            toc = use { runCatching { it.toc() }.getOrDefault(emptyList()) }.orEmpty()
            if (reflow) return@launch
            var i = 0
            while (i < pageCount) {
                val from = i
                val part = use { d -> (from until minOf(from + 24, d.pageCount)).map { runCatching { d.pageSize(it) }.getOrDefault(firstSize) } } ?: return@launch
                Snapshot.withMutableSnapshot { part.forEachIndexed { k, s -> if (s != firstSize) sizes[from + k] = s } }
                i += 24
                yield()
            }
            if (mode == ViewMode.DOUBLE) {
                val before = spreads
                makeSpreads()
                if (before != spreads) layoutVersion++
            }
        }
    }

    fun size(page: Int) = sizes[page] ?: firstSize
    fun version(page: Int) = allVersion * 10_000 + (versions[page] ?: 0)

    private fun makeSpreads() {
        spreads = if (mode != ViewMode.DOUBLE) {
            List(pageCount) { listOf(it) }
        } else {
            val out = ArrayList<List<Int>>()
            var i = 0
            // Capa sozinha nos quadrinhos e documentos; páginas largas já são duplas.
            if (!reflow && pageCount > 2) out += listOf(i++)
            while (i < pageCount) {
                if (size(i).ratio > 1f || i + 1 >= pageCount || size(i + 1).ratio > 1f) out += listOf(i++)
                else { out += listOf(i, i + 1); i += 2 }
            }
            out
        }
    }

    fun spreadOf(page: Int) = spreads.indexOfFirst { page in it }.coerceAtLeast(0)

    // ---- Texto dinâmico

    private var relayoutJob: Job? = null

    /** Tamanho de cada página na tela, em dp. */
    fun viewport(width: Float, height: Float) {
        if (width <= 0 || height <= 0 || viewport == width to height) return
        val first = viewport.first == 0f
        viewport = width to height
        relayout(if (first) 0 else 180)
    }

    fun relayout(wait: Long = 60) {
        relayoutJob?.cancel()
        relayoutJob = scope.launch {
            delay(wait)
            while (phase == Phase.Loading) delay(30)
            if (!reflow || phase != Phase.Open) return@launch
            val at = page
            val progress = book.progress
            val firstTime = layoutVersion == 1 && !laidOut
            laidOut = true
            val r = use { d ->
                val p = d.relayout(textLayout(), at)
                firstSize = d.pageSize(0)
                d.pageCount to p
            } ?: return@launch
            val target = if (firstTime && !(book.finished && progress > 0.99f)) Math.round(progress * (r.first - 1)) else r.second
            reset(r.first, if (firstTime && book.finished) 0 else target)
            readDetails()
            if (query.isNotBlank()) search(query)
        }
    }

    private var laidOut = false

    // ---- Navegação

    fun onPage(p: Int) {
        if (p == page || p !in 0 until pageCount) return
        page = p
        if (!steppingCrossPage && focus != ReaderFocusState.FullPage) exitFocus()
        if (mode != ViewMode.SCROLL) {
            zoom = 1f
            pan = Offset.Zero
        }
        selection = null
        keepProgress()
        if (comicGuidedAvailable && settings.comicFocus != ComicFocusMode.OFF) prefetchComicLayouts(p)
    }

    private fun lastVisible() = if (mode == ViewMode.DOUBLE) spreads.getOrNull(spreadOf(page))?.last() ?: page else page

    private fun keepProgress() {
        saveProgress?.cancel()
        saveProgress = scope.launch {
            delay(400)
            writeProgress()
        }
    }

    private fun writeProgress() {
        if (phase != Phase.Open || pageCount == 0 || (reflow && !laidOut)) return
        val end = lastVisible() >= pageCount - 1
        val p = if (pageCount == 1) 1f else if (end) 1f else page / (pageCount - 1f)
        app.library.update(book.id) { it.copy(progress = p, finished = it.finished || (end && pageCount > 0), pages = if (reflow) 0 else pageCount, rightToLeft = rightToLeft) }
        app.library.book(book.id)?.let { book = it }
    }

    fun goTo(p: Int) {
        val t = p.coerceIn(0, maxOf(0, pageCount - 1))
        onPage(t)
        jumps.tryEmit(t)
    }

    fun turn(forward: Boolean) {
        if (mode == ViewMode.SCROLL) return goTo(page + if (forward) 1 else -1)
        val s = spreadOf(page) + if (forward) 1 else -1
        val target = spreads.getOrNull(s)
        if (target != null) goTo(target.first()) else if (forward) app.message(nextInSeries()?.let { "Fim desta edição. A próxima é ${it.title}" } ?: "Você chegou ao fim")
    }

    fun nextInSeries(): Book? {
        if (book.series.isBlank()) return null
        val list = app.library.data.value.books.filter { it.category == book.category && it.seriesKey == book.seriesKey }.sortedWith(Shelves.byNumber)
        return list.getOrNull(list.indexOfFirst { it.id == book.id } + 1)
    }

    fun changeMode(m: ViewMode) {
        if (m == mode) return
        if (focus != ReaderFocusState.FullPage) exitFocus()
        mode = m
        zoom = 1f
        pan = Offset.Zero
        app.settings.update { it.copy(modes = it.modes + (book.category to m)) }
        makeSpreads()
        layoutVersion++
    }

    fun flipDirection() {
        rightToLeft = !rightToLeft
        if (focus != ReaderFocusState.FullPage) exitFocus()
        comicLayouts.clear()
        refinedPanels.clear()
        layoutVersion++
        app.library.update(book.id) { it.copy(rightToLeft = rightToLeft) }
        if (comicGuidedAvailable && settings.comicFocus != ComicFocusMode.OFF) prefetchComicLayouts(page)
    }

    // ---- Foco quadro a quadro e magnificação de balões (exclusivo para CBZ/CBR/CB7/CBT)

    private val readingDirection: ReadingDirection
        get() = if (rightToLeft) ReadingDirection.RIGHT_TO_LEFT else ReadingDirection.LEFT_TO_RIGHT

    fun setComicFocusMode(m: ComicFocusMode) {
        app.settings.update { it.copy(comicFocus = m) }
        if (m == ComicFocusMode.OFF) {
            exitFocus()
        } else if (comicGuidedAvailable) {
            prefetchComicLayouts(page)
        }
    }

    fun prefetchComicLayouts(centerPage: Int) {
        if (!comicGuidedAvailable || pageCount <= 0) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch(Dispatchers.Default) {
            val targets = listOf(centerPage, centerPage + 1, centerPage - 1).filter { it in 0 until pageCount }.distinct()
            for (p in targets) detectPageLayout(p)
        }
    }

    suspend fun requireComicLayout(p: Int): PageLayout? {
        if (!comicGuidedAvailable || p !in 0 until pageCount) return null
        comicLayouts[p]?.let { return it }
        return withContext(Dispatchers.Default) { detectPageLayout(p) }
    }

    private suspend fun detectPageLayout(p: Int): PageLayout? {
        if (!comicGuidedAvailable || disposed || p !in 0 until pageCount) return null
        val detector = app.platform.comicLayoutDetector
        val dir = readingDirection
        comicLayouts[p]?.takeIf { it.detectorTag == detector.tag }?.let { return it }

        val hash = use { d -> (d as? ComicDoc)?.let { runCatching { it.pageHash(p) }.getOrNull() } } ?: return null
        val cached = withContext(Dispatchers.IO) { layoutCache.get(hash, dir, detector.tag) }
        if (cached != null) {
            withContext(Dispatchers.Main) { comicLayouts[p] = cached }
            return cached
        }

        val decoded = use { d -> (d as? ComicDoc)?.let { runCatching { it.decodeForLayout(p, 800) }.getOrNull() } } ?: return null
        val layout = detector.detect(decoded.first, decoded.second, dir)
        withContext(Dispatchers.IO) { layoutCache.put(layout, dir) }
        withContext(Dispatchers.Main) { comicLayouts[p] = layout }
        return layout
    }

    fun resetPanelZoom() {
        panelGestureActive = false
        panelZoom = 1f
        panelPan = Offset.Zero
    }

    /** Amplia ou reduz dentro do quadro atualmente focado, ancorado no ponto [anchorOffset] (relativo ao centro útil). */
    fun panelZoomBy(factor: Float, anchorOffset: Offset = Offset.Zero) {
        if (activePanelFocus == null) return
        val old = panelZoom
        val next = (old * factor).coerceIn(1f, 4.5f)
        if (next <= 1.01f) {
            panelZoom = 1f
            panelPan = Offset.Zero
        } else {
            val rawPan = (panelPan - anchorOffset) * (next / old) + anchorOffset
            panelZoom = next
            panelPan = clampCurrentPanelPan(next, rawPan)
        }
    }

    fun panelPanBy(delta: Offset) {
        if (panelZoom <= 1.01f) return
        panelPan = clampCurrentPanelPan(panelZoom, panelPan + delta)
    }

    fun panelDoubleTap(anchorOffset: Offset) {
        panelDoubleTaps++
        panelGestureActive = false
        if (panelZoom > 1.05f) {
            resetPanelZoom()
        } else {
            panelZoomBy(2.3f, anchorOffset)
        }
    }

    private fun clampCurrentPanelPan(z: Float, raw: Offset): Offset {
        val pf = activePanelFocus ?: return Offset.Zero
        val panel = comicLayouts[pf.page]?.panels?.getOrNull(pf.panelIndex) ?: return raw
        val vw = readerViewport.first
        val vh = readerViewport.second
        if (vw <= 1f || vh <= 1f) return raw
        if (mode == ViewMode.SCROLL) {
            val maxX = maxOf(0f, vw * (z - 1f) * 0.5f)
            val maxY = maxOf(0f, (vh - panelHudInsets.first - panelHudInsets.second) * (z - 1f) * 0.5f)
            return Offset(raw.x.coerceIn(-maxX, maxX), raw.y.coerceIn(-maxY, maxY))
        }
        val baseRect = pageBaseRects[pf.page] ?: return raw
        val (cx, cy) = ComicCameraMath.clampPanelPan(
            panel = panel.bounds,
            imageRect = baseRect,
            baseCam = currentBaseCamera,
            extraZoom = z,
            panX = raw.x,
            panY = raw.y,
            viewportW = vw,
            viewportH = vh,
            topInset = panelHudInsets.first,
            bottomInset = panelHudInsets.second,
        )
        return Offset(cx, cy)
    }

    /**
     * Segunda passada em alta resolução sobre o quadro focado para detectar legendas e balões pequenos
     * que ficavam distantes demais na imagem reduzida da página inteira.
     */
    private fun refinePanelBalloons(p: Int, panelIndex: Int) {
        if (!comicGuidedAvailable || disposed) return
        val layout = comicLayouts[p] ?: return
        val panel = layout.panels.getOrNull(panelIndex) ?: return
        val key = "$p/${panel.id}/${layout.pageHash}"
        if (!refinedPanels.add(key)) return

        panelRefineJob?.cancel()
        panelRefineJob = scope.launch(Dispatchers.Default) {
            val px = use { d -> (d as? ComicDoc)?.decodeRegion(p, panel.bounds, maxDim = 840, padding = 0.01f) }
                ?: return@launch
            val extra = runCatching { app.platform.comicLayoutDetector.detectBalloonsInPanel(px, panel.bounds) }
                .getOrNull().orEmpty()
            if (extra.isEmpty()) return@launch

            val existing = layout.allBalloons().map { it.bounds to it.polygon }
            val merged = ArrayList(existing)
            var added = 0
            for (cand in extra) {
                val r = cand.first
                val overlaps = merged.any { (ex, _) ->
                    ex.iou(r) > 0.22f ||
                        (r.area > 0f && r.intersectionArea(ex) / r.area > 0.55f) ||
                        (ex.area > 0f && ex.intersectionArea(r) / ex.area > 0.55f)
                }
                if (!overlaps) {
                    merged += cand
                    added++
                }
            }
            if (added == 0) return@launch

            val updated = ReadingOrderSorter.assembleLayout(
                pageHash = layout.pageHash,
                rawPanels = layout.panels.map { it.bounds },
                rawBalloons = merged,
                direction = readingDirection,
                detectorTag = layout.detectorTag,
            )
            withContext(Dispatchers.IO) { layoutCache.put(updated, readingDirection) }
            withContext(Dispatchers.Main) {
                if (comicLayouts[p]?.pageHash == layout.pageHash) {
                    comicLayouts[p] = updated
                }
            }
        }
    }

    fun enterPanelFocus(p: Int, panelIndex: Int) {
        if (!comicGuidedAvailable || p !in 0 until pageCount) return
        val layout = comicLayouts[p] ?: return
        if (layout.panels.isEmpty()) return
        val idx = panelIndex.coerceIn(0, layout.panels.lastIndex)
        app.platform.stopSpeaking()
        zoom = 1f
        pan = Offset.Zero
        resetPanelZoom()
        bars = false
        focus = ReaderFocusState.PanelFocus(p, idx)
        refinePanelBalloons(p, idx)
    }

    fun startGuidedReading() {
        if (!comicGuidedAvailable) return
        scope.launch {
            val layout = requireComicLayout(page)
            when {
                layout != null && layout.hasGuidedPanels -> enterPanelFocus(page, 0)
                layout != null && layout.allBalloons().isNotEmpty() -> {
                    val first = layout.allBalloons().first()
                    val base = pageBaseRects[page]
                    val origin = if (base != null && readerViewport.first > 0f && readerViewport.second > 0f) {
                        ComicCameraMath.normalizedToScreen(first.bounds, base, readerViewport.first, readerViewport.second, currentCamera)
                    } else null
                    openBalloon(page, first, ReaderFocusState.FullPage, origin)
                }
                else -> app.message("Esta página é uma ilustração inteira sem quadros separados")
            }
        }
    }

    fun openBalloon(p: Int, balloon: BalloonRegion, returnState: ReaderFocusState, originScreen: ScreenRect? = null) {
        if (!comicGuidedAvailable || p !in 0 until pageCount) return
        app.platform.stopSpeaking()
        balloonOriginScreen = originScreen
        focus = ReaderFocusState.BalloonOverlay(p, balloon, returnState, extraScale = 1.0f)
        loadBalloonCrop(p, balloon)
    }

    private fun loadBalloonCrop(p: Int, balloon: BalloonRegion) {
        balloonLoadJob?.cancel()
        balloonImage = null
        balloonCropSize = 0 to 0
        balloonLoadJob = scope.launch {
            val tint = settings.tint
            val px = use { d -> (d as? ComicDoc)?.decodeRegion(p, balloon.bounds, maxDim = 1800, tint = tint, padding = 0.04f) }
                ?: return@launch
            val bmp = withContext(Dispatchers.Default) { app.platform.bitmap(px) }
            val current = focus as? ReaderFocusState.BalloonOverlay
            if (current != null && current.page == p && current.balloon.id == balloon.id) {
                balloonCropSize = px.width to px.height
                balloonImage = bmp
            }
        }
    }

    fun adjustBalloonScale(delta: Float) {
        val current = focus as? ReaderFocusState.BalloonOverlay ?: return
        val next = (current.extraScale + delta).coerceIn(0.75f, 1.65f)
        if (next != current.extraScale) focus = current.copy(extraScale = next)
    }

    fun stepPanel(forward: Boolean) {
        val pf = activePanelFocus ?: return
        val layout = comicLayouts[pf.page]
        val nextIdx = pf.panelIndex + if (forward) 1 else -1
        if (layout != null && nextIdx in layout.panels.indices) {
            app.platform.stopSpeaking()
            resetPanelZoom()
            focus = ReaderFocusState.PanelFocus(pf.page, nextIdx)
            refinePanelBalloons(pf.page, nextIdx)
            return
        }
        val targetPage = pf.page + if (forward) 1 else -1
        if (targetPage !in 0 until pageCount) {
            if (forward) app.message(nextInSeries()?.let { "Fim desta edição. A próxima é ${it.title}" } ?: "Você chegou ao fim")
            return
        }
        scope.launch {
            steppingCrossPage = true
            try {
                goTo(targetPage)
                val targetLayout = requireComicLayout(targetPage)
                if (targetLayout != null && targetLayout.hasGuidedPanels) {
                    val idx = if (forward) 0 else targetLayout.panels.lastIndex
                    resetPanelZoom()
                    focus = ReaderFocusState.PanelFocus(targetPage, idx)
                    refinePanelBalloons(targetPage, idx)
                } else {
                    exitFocus()
                }
            } finally {
                steppingCrossPage = false
            }
        }
    }

    fun stepBalloon(forward: Boolean) {
        val current = focus as? ReaderFocusState.BalloonOverlay ?: return
        val layout = comicLayouts[current.page] ?: return
        val list = layout.allBalloons()
        if (list.size <= 1) return
        val curIdx = list.indexOfFirst { it.id == current.balloon.id }
        if (curIdx < 0) return
        val nextIdx = curIdx + if (forward) 1 else -1
        if (nextIdx !in list.indices) return
        val nextBalloon = list[nextIdx]
        val nextReturn = when (val ret = current.returnState) {
            is ReaderFocusState.PanelFocus -> {
                val pIdx = nextBalloon.panelId?.let { pid -> layout.panels.indexOfFirst { it.id == pid } }?.takeIf { it >= 0 } ?: ret.panelIndex
                ReaderFocusState.PanelFocus(current.page, pIdx)
            }
            else -> ret
        }
        val baseRect = pageBaseRects[current.page]
        val origin = if (baseRect != null && readerViewport.first > 0f && readerViewport.second > 0f) {
            ComicCameraMath.normalizedToScreen(
                nextBalloon.bounds, baseRect, readerViewport.first, readerViewport.second, currentCamera,
            )
        } else null
        openBalloon(current.page, nextBalloon, nextReturn, origin)
    }

    fun exitBalloon() {
        app.platform.stopSpeaking()
        balloonLoadJob?.cancel()
        val current = focus as? ReaderFocusState.BalloonOverlay ?: return
        focus = current.returnState
        balloonImage = null
    }

    fun exitFocus() {
        app.platform.stopSpeaking()
        panelRefineJob?.cancel()
        balloonLoadJob?.cancel()
        resetPanelZoom()
        focus = ReaderFocusState.FullPage
        bars = true
        balloonImage = null
        balloonOriginScreen = null
    }

    fun setTint(t: PageTint) {
        app.settings.update { it.copy(tint = t) }
        if (reflow) relayout(0) else allVersion++
    }

    /** Conta os toques duplos: um toque simples espera um pouco e desiste se vier o segundo. */
    var doubleTaps = 0

    /** Toque duplo: amplia no ponto tocado ou volta ao tamanho da tela. */
    fun doubleTap(at: Offset) {
        doubleTaps++
        when {
            mode == ViewMode.SCROLL -> zoomBy(if (abs(zoom - 1f) > 0.01f) 1f / zoom else 2f, at)
            zoom > 1.01f -> { zoom = 1f; pan = Offset.Zero }
            else -> zoomBy(2.5f, at)
        }
    }

    fun zoomBy(f: Float, center: Offset = Offset.Zero) {
        val z = (zoom * f).coerceIn(if (mode == ViewMode.SCROLL) 0.4f else 1f, 8f)
        if (mode == ViewMode.SCROLL) {
            // Texto refluído em rolagem não amplia: o tamanho da letra faz esse papel.
            if (reflow) return
            scrollZoom?.invoke(z, center)
        } else pan = if (z == 1f) Offset.Zero else (pan - center) * (z / zoom) + center
        zoom = z
    }

    // ---- Marcadores

    val marks get() = book.bookmarks
    fun marked(): Bookmark? = book.bookmarks.firstOrNull { markPage(it) == page }
    fun markPage(m: Bookmark) = if (reflow) Math.round(m.at * (pageCount - 1)) else m.page

    fun toggleMark() {
        val m = marked()
        val p = page
        scope.launch {
            val words = if (m == null) use { d -> runCatching { d.text(p) }.getOrDefault("") }.orEmpty().replace(Regex("\\s+"), " ").trim().take(90) else ""
            app.library.update(book.id) { b ->
                b.copy(bookmarks = if (m != null) b.bookmarks - m else (b.bookmarks + Bookmark(if (pageCount > 1) p / (pageCount - 1f) else 0f, p, words, System.currentTimeMillis())).sortedBy { it.at })
            }
            app.library.book(book.id)?.let { book = it }
        }
    }

    fun removeMark(m: Bookmark) {
        app.library.update(book.id) { b -> b.copy(bookmarks = b.bookmarks - m) }
        app.library.book(book.id)?.let { book = it }
    }

    // ---- Busca

    fun search(q: String) {
        searchJob?.cancel()
        hits.clear()
        hitBoxes.clear()
        if (q.isBlank()) {
            searching = false
            return
        }
        searching = true
        searchJob = scope.launch {
            delay(250)
            val key = fold(q.trim())
            for (p in 0 until pageCount) {
                val r = use { d ->
                    val boxes = runCatching { d.search(p, q) }.getOrDefault(emptyList())
                    if (boxes.isEmpty()) null else boxes to runCatching { d.text(p) }.getOrDefault("").replace(Regex("\\s+"), " ")
                } ?: continue
                val text = r.second
                // fold() pode encurtar o texto; a posição é só para recortar o trecho.
                val i = fold(text).indexOf(key)
                val from = if (i < 0) 0 else maxOf(0, i - 40)
                hitBoxes[p] = r.first
                hits += Hit(p, r.first.size, (if (from > 0) "…" else "") + text.drop(from).take(120).trim() + "…")
                if (hits.size >= 500) break
            }
            searching = false
        }
    }

    fun nextHit(forward: Boolean) {
        if (hits.isEmpty()) return
        val h = if (forward) hits.firstOrNull { it.page > page } ?: hits.first() else hits.lastOrNull { it.page < page } ?: hits.last()
        goTo(h.page)
    }

    // ---- Desenho

    private val cache = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {}
    private var cached = 0L
    private val limit = if (app.platform.isDesktop) 260_000_000L else 120_000_000L

    fun cachedPage(p: Int): ImageBitmap? = synchronized(cache) { cache.entries.lastOrNull { it.key.startsWith("$p/") }?.value }

    suspend fun draw(p: Int, width: Int, small: Boolean = false): ImageBitmap? {
        val s = size(p)
        // Teto de pontos: acima disso a imagem é ampliada, sem estourar a memória.
        val max = if (app.platform.isDesktop) 24_000_000f else 12_000_000f
        val w = minOf(width.toFloat(), kotlin.math.sqrt(max * s.ratio)).toInt().coerceAtLeast(16)
        val key = "$p/$w/${settings.tint}/${version(p)}"
        synchronized(cache) { cache[key] }?.let { return it }
        val tint = settings.tint
        val px = use { d ->
            if (p >= d.pageCount) return@use null
            runCatching { d.render(p, w, maxOf(1, (w / s.ratio).toInt()), tint) }.getOrNull()
        } ?: return null
        val image = withContext(Dispatchers.Default) { app.platform.bitmap(px) }
        if (!small) synchronized(cache) {
            cache.put(key, image)?.let { cached -= it.width * 4L * it.height }
            cached += image.width * 4L * image.height
            val it = cache.entries.iterator()
            while (cached > limit && it.hasNext()) {
                val e = it.next()
                if (e.key == key) break
                cached -= e.value.width * 4L * e.value.height
                it.remove()
            }
        }
        return image
    }

    suspend fun readPage(p: Int) {
        if (links[p] == null) links[p] = use { d -> if (p < d.pageCount) runCatching { d.links(p) }.getOrDefault(emptyList()) else emptyList() } ?: return
        if (editable && notes[p] == null) refreshMarks(p)
    }

    private suspend fun refreshMarks(p: Int) {
        val r = use { d -> (d as? PdfEditor)?.let { e -> runCatching { e.notes(p) to e.fields(p) }.getOrNull() } } ?: return
        notes[p] = r.first
        fields[p] = r.second
    }

    // ---- Seleção

    fun select(p: Int, a: Vec, b: Vec, after: ((TextSelection) -> Unit)? = null) {
        selectJob?.cancel()
        selectJob = scope.launch {
            val s = use { d -> runCatching { d.select(p, a.x, a.y, b.x, b.y) }.getOrNull() } ?: return@launch
            selection = if (s.boxes.isEmpty()) null else p to s
            if (after != null && s.boxes.isNotEmpty()) after(s)
        }
    }

    fun copySelection() {
        val s = selection?.second ?: return
        app.platform.copyText(s.text)
        app.message("Texto copiado")
        selection = null
    }

    // ---- Edição

    fun choose(t: EditTool) {
        tool = t
        picked = null
        selection = null
    }

    fun toggleEditing() {
        editing = !editing
        bars = true
        choose(EditTool.READ)
    }

    /** Executa uma alteração no PDF e atualiza a tela. [structure]: mexeu na quantidade ou ordem das páginas. */
    fun edit(p: Int, structure: Boolean = false, at: Int? = null, block: (PdfEditor) -> Unit) {
        scope.launch {
            val r = use { d ->
                val e = d as PdfEditor
                val res = runCatching { block(e) }
                Triple(res, e.pageCount, Triple(e.modified, e.canUndo, e.canRedo))
            } ?: return@launch
            r.first.onFailure { app.message((it as? BookException)?.message ?: "Não foi possível fazer essa alteração neste PDF") }
            modified = r.third.first
            canUndo = r.third.second
            canRedo = r.third.third
            if (structure || r.second != pageCount) {
                reset(r.second, at ?: page)
                readDetails()
            } else {
                refreshMarks(p)
                versions[p] = (versions[p] ?: 0) + 1
                picked = picked?.let { (pp, n) -> if (pp == p) notes[p]?.firstOrNull { it.index == n.index && it.kind == n.kind }?.let { pp to it } else pp to n }
            }
        }
    }

    fun undo(redo: Boolean = false) {
        if (if (redo) !canRedo else !canUndo) return
        picked = null
        // Desfazer pode afetar qualquer página, inclusive a ordem delas.
        scope.launch {
            val r = use { d ->
                val e = d as PdfEditor
                runCatching { if (redo) e.redo() else e.undo() }
                listOf(e.pageCount, e.modified, e.canUndo, e.canRedo)
            } ?: return@launch
            modified = r[1] as Boolean
            canUndo = r[2] as Boolean
            canRedo = r[3] as Boolean
            if (r[0] != pageCount) {
                reset(r[0] as Int, page)
                readDetails()
            } else {
                notes.clear()
                fields.clear()
                allVersion++
                refreshMarks(page)
            }
        }
    }

    /** [newPassword]: null mantém como está, vazio tira a senha. */
    fun save(target: File = book.file, newPassword: String? = null, then: () -> Unit = {}) {
        if (saving) return
        saving = true
        scope.launch {
            val r = runCatching { withContext(thread) { (doc as PdfEditor).save(target, newPassword) } }
            saving = false
            r.onSuccess {
                if (newPassword != null) password = newPassword.ifEmpty { null }
                if (target == book.file) {
                    modified = false
                    app.library.update(book.id) { it.copy(size = target.length(), modified = target.lastModified()) }
                    app.library.refresh(setOf(book.id))
                }
                app.message(if (target == book.file) "PDF salvo" else "Cópia salva em ${target.path}")
                then()
            }.onFailure { app.message((it as? BookException)?.message ?: "Não foi possível salvar. O arquivo pode estar aberto em outro programa ou a pasta não permite gravação.") }
        }
    }

    fun saveCopy() {
        scope.launch { app.platform.pickSave("Salvar cópia", "${book.file.nameWithoutExtension} (cópia).pdf")?.let { save(it) } }
    }

    // ---- Fechar

    fun close() {
        if (modified) ask = Ask.Unsaved else app.closeReader()
    }

    fun onBack() {
        when {
            ask != null -> ask = null
            focus is ReaderFocusState.BalloonOverlay -> exitBalloon()
            focus is ReaderFocusState.PanelFocus && panelZoom > 1.05f -> resetPanelZoom()
            focus is ReaderFocusState.PanelFocus -> exitFocus()
            picked != null -> picked = null
            selection != null -> selection = null
            editing && tool != EditTool.READ -> choose(EditTool.READ)
            panel != SidePanel.NONE -> panel = SidePanel.NONE
            editing -> toggleEditing()
            app.platform.fullscreen -> app.platform.fullscreen = false
            else -> close()
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        app.platform.stopSpeaking()
        writeProgress()
        app.platform.keepScreenOn(false)
        scope.cancel()
        thread.executor.execute {
            runCatching { doc?.close() }
            doc = null
        }
        (thread.executor as java.util.concurrent.ExecutorService).shutdown()
    }
}
