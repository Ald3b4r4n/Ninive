package app.ninive.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.ninive.core.Book
import app.ninive.core.BookException
import app.ninive.core.Category
import app.ninive.core.Engine
import app.ninive.core.Format
import app.ninive.core.Library
import app.ninive.core.TextLayout
import app.ninive.core.docs.FitzDoc
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Section(val label: String, val category: Category? = null) {
    HOME("Início"),
    COMICS("Quadrinhos", Category.COMICS),
    BOOKS("Livros", Category.BOOKS),
    DOCUMENTS("Documentos", Category.DOCUMENTS),
    TEXTS("Textos", Category.TEXTS),
    FAVORITES("Favoritos"),
    SETTINGS("Ajustes"),
    ABOUT("Sobre"),
}

sealed interface Dialog {
    data class Edit(val ids: Set<String>) : Dialog
    data class Delete(val ids: Set<String>) : Dialog
    data class Details(val id: String) : Dialog
    data class Crash(val text: String) : Dialog
}

class Busy(val title: String, val done: Int, val total: Int, val cancel: () -> Unit)

class AppState(val platform: Platform, val engine: Engine, val library: Library, val settings: SettingsStore, val scope: CoroutineScope) {
    val updater = Updater(platform, scope)
    val snack = SnackbarHostState()
    var section by mutableStateOf(Section.HOME)
        private set
    var series by mutableStateOf<String?>(null)
    var query by mutableStateOf("")
    var selection by mutableStateOf(emptySet<String>())
    var dialog by mutableStateOf<Dialog?>(null)
    var reader by mutableStateOf<ReaderState?>(null)
        private set
    var writer by mutableStateOf<TextEditorState?>(null)
    var busy by mutableStateOf<Busy?>(null)

    // ---- Capas em memória
    private val covers = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, ImageBitmap>) = size > 220
    }

    fun coverNow(b: Book): ImageBitmap? = synchronized(covers) { covers["${b.id}/${b.cover}"] }

    suspend fun cover(b: Book): ImageBitmap? = coverNow(b) ?: withContext(Dispatchers.IO) {
        runCatching { library.coverFile(b).readBytes() }.getOrNull()?.let { platform.decode(it) }?.also { synchronized(covers) { covers["${b.id}/${b.cover}"] = it } }
    }

    fun start() {
        platform.takeCrashReport()?.let { dialog = Dialog.Crash(it) }
        library.rescan()
        if (settings.now.checkUpdates) updater.check(silent = true)
    }

    fun message(text: String) {
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            snack.showSnackbar(text, withDismissAction = true)
        }
    }

    fun go(s: Section) {
        section = s
        series = null
        query = ""
        selection = emptySet()
    }

    /** true se havia algo para fechar. */
    fun onBack(): Boolean {
        val r = reader
        val w = writer
        when {
            dialog != null -> dialog = null
            w != null -> w.requestClose()
            r != null -> r.onBack()
            selection.isNotEmpty() -> selection = emptySet()
            query.isNotEmpty() -> query = ""
            series != null -> series = null
            section != Section.HOME -> go(Section.HOME)
            else -> return false
        }
        return true
    }

    // ---- Abrir

    fun open(b: Book) {
        if (!b.file.isFile) {
            library.update(b.id) { it.copy(missing = true) }
            message("O arquivo não está mais em ${b.file.parent}")
            return
        }
        reader?.dispose()
        writer = null
        library.update(b.id) { it.copy(opened = System.currentTimeMillis(), missing = false) }
        reader = ReaderState(this, b)
    }

    fun openFiles(files: List<File>) {
        val ok = files.filter { Format.ofName(it.name) != null }
        if (ok.isEmpty()) {
            if (files.isNotEmpty()) message("Formato não suportado: ${files[0].name}")
            return
        }
        scope.launch {
            // Ler os arquivos (nome, tamanho, capa) fora da thread da tela.
            val books = withContext(Dispatchers.IO) { library.addFiles(ok) }
            if (books.size == 1) open(books[0]) else message(plural(books.size, "arquivo adicionado", "arquivos adicionados"))
        }
    }

    fun closeReader() {
        reader?.dispose()
        reader = null
        platform.fullscreen = false
    }

    fun edit(b: Book) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { app.ninive.core.convert.TextFile.read(b.file) } }
                .onSuccess { writer = TextEditorState(this@AppState, b, it) }
                .onFailure { message("Não foi possível ler ${b.file.name}") }
        }
    }

    fun addFiles() {
        scope.launch {
            val files = platform.pickFiles("Adicionar arquivos à biblioteca", Format.allExtensions, true)
            if (files.isNotEmpty()) {
                val n = withContext(Dispatchers.IO) { library.addFiles(files) }.size
                message(if (n == 0) "Nenhum arquivo em formato suportado" else plural(n, "arquivo adicionado", "arquivos adicionados"))
            }
        }
    }

    fun addFolder() {
        scope.launch { platform.pickFolder()?.let { library.addFolder(it); message("Procurando livros e quadrinhos em ${File(it).name}") } }
    }

    // ---- Converter em PDF

    fun exportPdf(b: Book) {
        scope.launch {
            val target = platform.pickSave("Salvar como PDF", b.file.nameWithoutExtension + ".pdf") ?: return@launch
            if (target.absolutePath.equals(b.path, true)) return@launch message("Escolha outro nome: este é o arquivo original")
            var stop = false
            busy = Busy("Criando ${target.name}", 0, 1) { stop = true }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    engine.open(b.file).use { d ->
                        // Página A5: boa para ler na tela e para imprimir.
                        if (d.isReflowable) d.relayout(TextLayout(width = 420f, height = 595f, fontSize = 11f), 0)
                        engine.exportPdf(d, target, { done, total -> busy = Busy("Criando ${target.name}", done, total) { stop = true } }, { stop })
                    }
                }
            }
            busy = null
            result.onSuccess { message(if (stop) "Conversão cancelada" else "PDF salvo em ${target.path}") }
                .onFailure { message((it as? BookException)?.message ?: "Não foi possível criar o PDF") }
        }
    }

    fun dispose() {
        reader?.dispose()
        library.flush()
    }
}
