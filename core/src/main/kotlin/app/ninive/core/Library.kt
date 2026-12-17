package app.ninive.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class Bookmark(val at: Float, val page: Int, val label: String, val created: Long)

@Serializable
data class Book(
    val id: String,
    val path: String,
    val format: Format,
    val category: Category,
    val title: String,
    val series: String = "",
    val number: Double? = null,
    val volume: Int? = null,
    val year: Int? = null,
    val author: String = "",
    val size: Long = 0,
    val modified: Long = 0,
    val added: Long = 0,
    val opened: Long = 0,
    /** Páginas de formatos com página fixa; 0 nos de texto dinâmico. */
    val pages: Int = 0,
    /** Posição de leitura, de 0 a 1. */
    val progress: Float = 0f,
    val finished: Boolean = false,
    val favorite: Boolean = false,
    val rightToLeft: Boolean = false,
    val ratio: Float = 0.68f,
    /** Muda a cada capa nova: força a tela a recarregar. 0 = ainda sem capa. */
    val cover: Long = 0,
    /** Já passou pela leitura de capa e metadados. */
    val scanned: Boolean = false,
    /** Dados corrigidos à mão: a varredura não mexe mais. */
    val edited: Boolean = false,
    val problem: String? = null,
    val missing: Boolean = false,
    val bookmarks: List<Bookmark> = emptyList(),
) {
    val file get() = File(path)
    val seriesKey get() = if (series.isBlank()) "" else Names.seriesKey(series)
    val started get() = opened > 0
    val percent get() = if (finished) 100 else (progress * 100).toInt().coerceIn(0, 100)
}

@Serializable
data class LibraryData(
    val version: Int = 1,
    val folders: List<String> = emptyList(),
    val books: List<Book> = emptyList(),
    /** Removidos à mão de dentro de uma pasta vigiada: não voltam na próxima varredura. */
    val ignored: List<String> = emptyList(),
)

data class ScanState(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val current: String = "")

/** Série ou livro avulso, do jeito que aparece na estante. */
sealed interface Shelf {
    val key: String
    val newest: Long

    data class Single(val book: Book) : Shelf {
        override val key get() = book.id
        override val newest get() = maxOf(book.added, book.opened)
    }

    data class Series(val name: String, override val key: String, val books: List<Book>) : Shelf {
        override val newest get() = books.maxOf { maxOf(it.added, it.opened) }
        val read get() = books.count { it.finished }

        /** Próxima edição a ler: a que está em andamento ou a primeira não lida. */
        val next get() = books.filter { it.started && !it.finished }.maxByOrNull { it.opened } ?: books.firstOrNull { !it.finished } ?: books.first()
    }
}

object Shelves {
    val byNumber: Comparator<Book> = compareBy<Book> { it.volume ?: 0 }.thenBy { it.number ?: Double.MAX_VALUE }.thenBy(Names.natural) { it.title }

    /** Junta edições da mesma série (duas ou mais) em uma pilha. */
    fun group(books: List<Book>): List<Shelf> {
        val groups = LinkedHashMap<String, ArrayList<Book>>()
        books.forEach { b -> groups.getOrPut(if (b.series.isBlank()) "#${b.id}" else "${b.category}/${b.seriesKey}") { ArrayList() } += b }
        return groups.map { (key, list) ->
            if (list.size == 1) Shelf.Single(list[0])
            else Shelf.Series(list.groupingBy { it.series }.eachCount().maxBy { it.value }.key, key, list.sortedWith(byNumber))
        }
    }
}

/** Catálogo em JSON, com varredura de pastas e capas em segundo plano. */
class Library(dataDir: File, cacheDir: File, private val engine: Engine, private val scope: CoroutineScope) {
    private val store = File(dataDir, "biblioteca.json")
    private val covers = File(cacheDir, "capas")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; coerceInputValues = true }
    private val _data = MutableStateFlow(LibraryData())
    val data: StateFlow<LibraryData> = _data.asStateFlow()
    private val _scan = MutableStateFlow(ScanState())
    val scan: StateFlow<ScanState> = _scan.asStateFlow()
    private var saving: Job? = null
    private var scanning: Job? = null
    private val writeLock = Mutex()

    init {
        dataDir.mkdirs()
        covers.mkdirs()
        _data.value = load()
    }

    private fun load(): LibraryData {
        for (f in listOf(store, File(store.path + ".bak"))) {
            if (f.isFile) runCatching { json.decodeFromString<LibraryData>(f.readText()) }.getOrNull()?.let { return it }
        }
        return LibraryData()
    }

    private fun changed() {
        saving?.cancel()
        saving = scope.launch(Dispatchers.IO) {
            delay(700)
            save()
        }
    }

    private suspend fun save() = writeLock.withLock { write() }

    private fun write() {
        val tmp = File(store.path + ".tmp")
        tmp.writeText(json.encodeToString(_data.value))
        if (store.isFile) runCatching { store.copyTo(File(store.path + ".bak"), overwrite = true) }
        Files.move(tmp.toPath(), store.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** Grava na hora: ao fechar o programa. */
    fun flush() {
        saving?.cancel()
        runCatching { write() }
    }

    fun book(id: String) = _data.value.books.firstOrNull { it.id == id }
    fun coverFile(b: Book) = File(covers, "${b.id}.jpg")

    fun update(id: String, change: (Book) -> Book) {
        _data.update { d -> d.copy(books = d.books.map { if (it.id == id) change(it) else it }) }
        changed()
    }

    fun updateAll(ids: Set<String>, change: (Book) -> Book) {
        _data.update { d -> d.copy(books = d.books.map { if (it.id in ids) change(it) else it }) }
        changed()
    }

    // ---- Entrada e saída

    fun addFolder(path: String) {
        val p = File(path).absolutePath
        _data.update { d ->
            if (p in d.folders) d
            else d.copy(folders = d.folders + p, ignored = d.ignored.filterNot { inside(it, p) })
        }
        changed()
        rescan()
    }

    /** Deixa de vigiar a pasta e tira seus livros da estante. Os arquivos continuam no disco. */
    fun removeFolder(path: String) {
        val gone = _data.value.books.filter { inside(it.path, path) && _data.value.folders.none { f -> f != path && inside(it.path, f) } }
        _data.update { d -> d.copy(folders = d.folders - path, books = d.books - gone.toSet()) }
        gone.forEach { coverFile(it).delete() }
        changed()
    }

    /** Acrescenta arquivos avulsos e devolve os livros correspondentes, já existentes ou novos. */
    fun addFiles(files: List<File>): List<Book> {
        val out = files.filter { it.isFile && Format.ofName(it.name) != null }.map { f ->
            val path = f.absolutePath
            _data.value.books.firstOrNull { same(it.path, path) } ?: describe(f).also { b ->
                _data.update { d -> d.copy(books = d.books + b, ignored = d.ignored.filterNot { same(it, path) }) }
            }
        }
        changed()
        if (scanning?.isActive != true) rescan(walk = false)
        return out
    }

    /** Tira da estante. Com [deleteFiles], apaga também do disco; devolve os que não puderam ser apagados. */
    fun remove(ids: Set<String>, deleteFiles: Boolean): List<Book> {
        val targets = _data.value.books.filter { it.id in ids }
        val failed = if (deleteFiles) targets.filter { it.file.exists() && !it.file.delete() } else emptyList()
        val gone = targets - failed.toSet()
        _data.update { d ->
            d.copy(books = d.books - gone.toSet(), ignored = if (deleteFiles) d.ignored else d.ignored + gone.filter { b -> d.folders.any { inside(b.path, it) } }.map { it.path })
        }
        gone.forEach { coverFile(it).delete() }
        changed()
        return failed
    }

    private fun same(a: String, b: String) = if (windows) a.equals(b, ignoreCase = true) else a == b
    private fun inside(path: String, folder: String) = path.startsWith(folder.trimEnd('/', '\\') + File.separator, ignoreCase = windows)

    private fun describe(f: File): Book {
        val format = Format.ofName(f.name)!!
        val category = guessCategory(f, format)
        val n = Names.parse(f.name, category == Category.COMICS)
        return Book(
            id = MessageDigest.getInstance("SHA-1").digest(f.absolutePath.toByteArray()).take(10).joinToString("") { "%02x".format(it) },
            path = f.absolutePath, format = format, category = category, title = n.title, series = n.series, number = n.number, volume = n.volume, year = n.year,
            size = f.length(), modified = f.lastModified(), added = System.currentTimeMillis(),
        )
    }

    /** PDF ou EPUB dentro de uma pasta de quadrinhos é quadrinho. */
    private fun guessCategory(f: File, format: Format): Category {
        if (format != Format.PDF && format != Format.EPUB && format != Format.DJVU) return format.category
        val parents = generateSequence(f.parentFile) { it.parentFile }.take(5).map { it.name.lowercase() }.toList()
        return when {
            parents.any { comicFolder.containsMatchIn(it) } -> Category.COMICS
            format == Format.PDF && parents.any { bookFolder.containsMatchIn(it) } -> Category.BOOKS
            else -> format.category
        }
    }

    // ---- Varredura

    fun rescan(walk: Boolean = true) {
        val previous = scanning
        scanning = scope.launch(Dispatchers.IO) {
            previous?.cancel()
            previous?.join()
            _scan.value = ScanState(running = true)
            try {
                if (walk) walkFolders()
                readCovers()
            } finally {
                _scan.value = ScanState()
            }
        }
    }

    private suspend fun walkFolders() {
        val d = _data.value
        val known = d.books.associateBy { if (windows) it.path.lowercase() else it.path }
        val ignored = d.ignored.map { if (windows) it.lowercase() else it }.toSet()
        val fresh = ArrayList<Book>()
        val seen = HashSet<String>()
        for (folder in d.folders) {
            File(folder).walkTopDown()
                .onEnter { it.path == folder || (!it.name.startsWith(".") && it.name != "\$RECYCLE.BIN" && it.name != "node_modules") }
                .onFail { _, _ -> }
                .filter { it.isFile && !it.name.startsWith(".") && Format.ofName(it.name) != null }
                .forEach { f ->
                    kotlinx.coroutines.yield()
                    val k = if (windows) f.absolutePath.lowercase() else f.absolutePath
                    if (seen.add(k) && k !in known && k !in ignored) fresh += describe(f)
                    if (fresh.size >= 200) {
                        val batch = fresh.toList()
                        fresh.clear()
                        _data.update { it.copy(books = it.books + batch) }
                    }
                }
        }
        _data.update { now ->
            now.copy(books = (now.books + fresh).map { b ->
                val f = b.file
                val missing = !f.isFile
                when {
                    missing != b.missing -> b.copy(missing = missing)
                    !missing && (f.lastModified() != b.modified || f.length() != b.size) -> b.copy(modified = f.lastModified(), size = f.length(), scanned = false)
                    else -> b
                }
            })
        }
        changed()
    }

    private suspend fun readCovers() {
        var done = 0
        while (true) {
            // Os mais recentes primeiro: é o que a pessoa acabou de colocar.
            val waiting = _data.value.books.filter { !it.scanned && !it.missing }
            val b = waiting.maxByOrNull { it.added } ?: break
            _scan.value = ScanState(true, done, done + waiting.size, b.title)
            val facts = engine.facts(b.file)
            kotlinx.coroutines.yield()
            facts.cover?.let { runCatching { coverFile(b).writeBytes(it) } }
            update(b.id) { now -> apply(now, facts) }
            done++
        }
    }

    private fun apply(b: Book, f: BookFacts): Book {
        val scanned = b.copy(
            scanned = true, problem = f.problem, pages = if (f.pages > 0) f.pages else b.pages, ratio = f.ratio.coerceIn(0.3f, 2.2f),
            cover = if (f.cover != null) System.currentTimeMillis() else b.cover,
        )
        if (b.edited) return scanned
        val series = f.series?.takeIf { it.isNotBlank() }
        val number = if (series != null) f.number ?: b.number else b.number
        return scanned.copy(
            title = f.title?.takeIf { it.isNotBlank() } ?: if (series != null && number != null) "$series #${Names.label(number)}" else b.title,
            author = f.author?.takeIf { it.isNotBlank() } ?: b.author,
            series = series ?: b.series,
            number = number,
            year = f.year ?: b.year,
            rightToLeft = b.rightToLeft || f.manga,
        )
    }

    /** Refaz a capa a partir do arquivo. */
    fun refresh(ids: Set<String>) {
        updateAll(ids) { it.copy(scanned = false) }
        rescan(walk = false)
    }

    private companion object {
        val windows = File.separatorChar == '\\'
        val comicFolder = Regex("\\b(hqs?|gibis?|quadrinhos?|comics?|mang[áa]s?|revistinhas?|graphic novels?)\\b")
        val bookFolder = Regex("\\b(livros?|books?|e-?books?|romances?)\\b")
    }
}
