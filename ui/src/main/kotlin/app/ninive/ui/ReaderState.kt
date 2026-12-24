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
        if (mode != ViewMode.SCROLL) {
            zoom = 1f
            pan = Offset.Zero
        }
        selection = null
        keepProgress()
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
        mode = m
        zoom = 1f
        pan = Offset.Zero
        app.settings.update { it.copy(modes = it.modes + (book.category to m)) }
        makeSpreads()
        layoutVersion++
    }

    fun flipDirection() {
        rightToLeft = !rightToLeft
        layoutVersion++
        app.library.update(book.id) { it.copy(rightToLeft = rightToLeft) }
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
