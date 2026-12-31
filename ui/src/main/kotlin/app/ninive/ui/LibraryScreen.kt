package app.ninive.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.ninive.core.*
import java.text.Normalizer

private val Section.icon: ImageVector
    get() = when (this) {
        Section.HOME -> Icons.Rounded.Home
        Section.COMICS -> Icons.Rounded.AutoAwesomeMosaic
        Section.BOOKS -> Icons.AutoMirrored.Rounded.MenuBook
        Section.DOCUMENTS -> Icons.Rounded.Description
        Section.TEXTS -> Icons.AutoMirrored.Rounded.Notes
        Section.FAVORITES -> Icons.Rounded.Star
        Section.SETTINGS -> Icons.Rounded.Tune
        Section.ABOUT -> Icons.Rounded.Info
    }

private val Section.what: String
    get() = when (this) {
        Section.HOME -> "O que você está lendo e o que chegou por último."
        Section.COMICS -> "HQs e mangás, reunidos por série e em ordem de número."
        Section.BOOKS -> "Romances e outros e-books."
        Section.DOCUMENTS -> "PDFs e documentos de texto do Word, LibreOffice e Pages."
        Section.TEXTS -> "Arquivos de texto simples, que também podem ser editados."
        Section.FAVORITES -> "Tudo o que você marcou com a estrela."
        Section.SETTINGS -> "Pastas da biblioteca, aparência e leitura."
        Section.ABOUT -> "Quem fez o Nínive e atualizações."
    }

fun fold(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).filter { it.category != CharCategory.NON_SPACING_MARK }

@Composable
fun NiniveApp(app: AppState) {
    val settings by app.settings.flow.collectAsState()
    val dark = when (settings.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val hints = remember { Hints() }
    NiniveTheme(dark) {
        CompositionLocalProvider(LocalHints provides hints, LocalExplain provides settings.explain) {
            Surface(Modifier.fillMaxSize(), color = pal.page, contentColor = pal.ink) {
                Box(Modifier.fillMaxSize()) {
                    val writer = app.writer
                    val reader = app.reader
                    when {
                        writer != null -> key(writer) { TextEditorScreen(writer) }
                        reader != null -> key(reader) { ReaderScreen(reader) }
                        else -> Shell(app, settings)
                    }
                    SnackbarHost(app.snack, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 64.dp))
                    app.busy?.let { BusyCard(it, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(24.dp)) }
                    Dialogs(app)
                    if (app.platform.isDesktop) hints.Show()
                }
            }
        }
    }
}

@Composable
private fun BusyCard(b: Busy, modifier: Modifier) {
    Panel(modifier.widthIn(max = 420.dp).shadow(10.dp, RoundedCornerShape(14.dp))) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(b.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                TextButton(b.cancel) { Text("Cancelar") }
            }
            LinearProgressIndicator({ b.done / maxOf(1f, b.total.toFloat()) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Shell(app: AppState, settings: Settings) {
    val data by app.library.data.collectAsState()
    val scan by app.library.scan.collectAsState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 760.dp
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                SideBar(app, data, scan)
                Box(Modifier.weight(1f).fillMaxHeight()) { Content(app, settings, data, true) }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) { Content(app, settings, data, false) }
                if (scan.running && scan.total > 0) ScanBar(scan, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                BottomBar(app)
            }
        }
    }
}

@Composable
private fun ScanBar(scan: ScanState, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Preparando capas: ${scan.done} de ${scan.total}", style = MaterialTheme.typography.labelMedium, color = pal.soft)
        LinearProgressIndicator({ scan.done / maxOf(1f, scan.total.toFloat()) }, Modifier.fillMaxWidth().height(4.dp), drawStopIndicator = {})
    }
}

@Composable
private fun SideBar(app: AppState, data: LibraryData, scan: ScanState) {
    val counts = remember(data.books) { data.books.groupingBy { it.category }.eachCount() }
    Column(Modifier.width(224.dp).fillMaxHeight().background(pal.side).safeDrawingPadding().padding(horizontal = 12.dp, vertical = 18.dp)) {
        Row(Modifier.padding(start = 8.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            NiniveLogo(34.dp)
            Spacer(Modifier.width(11.dp))
            Text("Nínive", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SideItem(app, Section.HOME, 0)
            for (s in listOf(Section.COMICS, Section.BOOKS, Section.DOCUMENTS, Section.TEXTS)) SideItem(app, s, counts[s.category] ?: 0)
            SideItem(app, Section.FAVORITES, data.books.count { it.favorite })
        }
        if (scan.running && scan.total > 0) ScanBar(scan, Modifier.padding(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SideItem(app, Section.SETTINGS, 0)
            SideItem(app, Section.ABOUT, 0)
        }
    }
}

@Composable
private fun SideItem(app: AppState, s: Section, count: Int) {
    val on = app.section == s
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(if (on) pal.accentSoft else Color.Transparent)
            .hint(s.label, s.what).clickable { app.go(s) }.padding(horizontal = 11.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(s.icon, null, Modifier.size(20.dp), tint = if (on) pal.accent else pal.soft)
        Spacer(Modifier.width(12.dp))
        Text(s.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
        if (count > 0) Text("$count", style = MaterialTheme.typography.labelMedium, color = pal.soft)
    }
}

@Composable
private fun BottomBar(app: AppState) {
    var more by remember { mutableStateOf(false) }
    val main = listOf(Section.HOME, Section.COMICS, Section.BOOKS, Section.DOCUMENTS)
    NavigationBar(containerColor = pal.side) {
        main.forEach { s ->
            NavigationBarItem(app.section == s, { app.go(s) }, { Icon(s.icon, s.label) }, label = { Text(s.label, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) })
        }
        NavigationBarItem(app.section !in main, { more = true }, {
            Icon(Icons.Rounded.MoreHoriz, "Mais")
            DropdownMenu(more, { more = false }) {
                listOf(Section.TEXTS, Section.FAVORITES, Section.SETTINGS, Section.ABOUT).forEach { s ->
                    DropdownMenuItem({ Text(s.label) }, { more = false; app.go(s) }, leadingIcon = { Icon(s.icon, null) })
                }
            }
        }, label = { Text("Mais", style = MaterialTheme.typography.labelSmall) })
    }
}

@Composable
private fun Content(app: AppState, settings: Settings, data: LibraryData, wide: Boolean) {
    when (app.section) {
        Section.ABOUT -> AboutScreen(app)
        Section.SETTINGS -> SettingsScreen(app, settings, data)
        else -> Column(Modifier.fillMaxSize()) {
            if (app.selection.isNotEmpty()) SelectionBar(app, data) else TopBar(app, settings, wide)
            app.platform.Notice(app)
            UpdateNotice(app)
            val q = fold(app.query.trim())
            val series = app.series
            when {
                data.books.isEmpty() -> Empty(app)
                q.isNotEmpty() -> {
                    val found = remember(data.books, q, app.section) {
                        val words = q.split(' ').filter { it.isNotBlank() }
                        data.books.filter { b -> inSection(b, app.section) && words.all { it in searchable(b) } }
                    }
                    Grid(app, settings, found.map { Shelf.Single(it) }, wide, "Nada encontrado para “${app.query.trim()}”.")
                }
                series != null -> SeriesPage(app, settings, data, series, wide)
                app.section == Section.HOME -> Home(app, settings, data, wide)
                else -> {
                    val shelves = remember(data.books, app.section, settings.sort, settings.groupSeries) { shelves(data.books.filter { inSection(it, app.section) }, settings) }
                    Grid(app, settings, shelves, wide, emptyText(app.section))
                }
            }
        }
    }
}

private fun searchable(b: Book) = fold("${b.title} ${b.series} ${b.author} ${b.number?.let { "#" + Names.label(it) }.orEmpty()} ${b.file.name}")

private fun inSection(b: Book, s: Section) = when (s) {
    Section.FAVORITES -> b.favorite
    Section.HOME -> true
    else -> b.category == s.category
}

private fun emptyText(s: Section) = when (s) {
    Section.COMICS -> "Nenhum quadrinho ainda. Adicione arquivos CBZ, CBR, CB7 ou CBT, ou um PDF de dentro de uma pasta chamada “HQs”."
    Section.FAVORITES -> "Marque com a estrela o que quiser encontrar rápido aqui."
    else -> "Nada em ${s.label} ainda."
}

private fun shelves(books: List<Book>, s: Settings): List<Shelf> {
    val list = if (s.groupSeries) Shelves.group(books) else books.map { Shelf.Single(it) }
    fun title(x: Shelf) = when (x) { is Shelf.Single -> x.book.title; is Shelf.Series -> x.name }
    fun lead(x: Shelf) = when (x) { is Shelf.Single -> x.book; is Shelf.Series -> x.next }
    val byTitle: Comparator<Shelf> = compareBy(Names.natural) { fold(title(it)) }
    fun rank(b: Book) = if (b.started && !b.finished) 0 else if (!b.started) 1 else 2
    return when (s.sort) {
        Sort.RECENT -> list.sortedByDescending { it.newest }
        Sort.TITLE -> list.sortedWith(byTitle)
        Sort.AUTHOR -> list.sortedWith(compareBy<Shelf> { fold(lead(it).author).ifEmpty { "￿" } }.then(byTitle))
        Sort.PROGRESS -> list.sortedWith(compareBy<Shelf> { rank(lead(it)) }.thenByDescending { it.newest })
    }
}

// ---- Barra superior

@Composable
private fun TopBar(app: AppState, settings: Settings, wide: Boolean) {
    var online by remember { mutableStateOf(false) }
    if (online) OnlineSources(app) { online = false }
    var searching by remember { mutableStateOf(false) }
    val field = searching || app.query.isNotEmpty()
    Row(Modifier.fillMaxWidth().padding(start = if (wide) 28.dp else 16.dp, end = if (wide) 20.dp else 8.dp, top = if (wide) 20.dp else 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (wide || !field) {
            if (app.series != null) {
                Tool(Icons.AutoMirrored.Rounded.ArrowBack, "Voltar", "Volta para ${app.section.label}.", "Esc") { app.series = null }
                Spacer(Modifier.width(6.dp))
            }
            Text(app.section.label, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, maxLines = 1)
        }
        if (wide) {
            SearchField(app, Modifier.width(280.dp))
        } else if (field) {
            SearchField(app, Modifier.weight(1f), focus = true)
            Tool(Icons.Rounded.Close, "Fechar busca") { searching = false; app.query = "" }
        } else {
            Tool(Icons.Rounded.Search, "Buscar") { searching = true }
        }
        Spacer(Modifier.width(6.dp))
        Box {
            var open by remember { mutableStateOf(false) }
            Tool(Icons.AutoMirrored.Rounded.Sort, "Ordenar", "Muda a ordem das capas e liga ou desliga a separação por séries.") { open = true }
            DropdownMenu(open, { open = false }) {
                Sort.entries.forEach { s ->
                    DropdownMenuItem({ Text(s.label) }, { app.settings.update { it.copy(sort = s) }; open = false }, leadingIcon = { RadioButton(settings.sort == s, null) })
                }
                HorizontalDivider()
                DropdownMenuItem({ Text("Juntar edições da mesma série") }, { app.settings.update { it.copy(groupSeries = !it.groupSeries) } }, leadingIcon = { Checkbox(settings.groupSeries, null) })
            }
        }
        Box {
            var open by remember { mutableStateOf(false) }
            if (wide) {
                Button(
                    { open = true },
                    Modifier.padding(start = 6.dp).hint("Adicionar", "Escolha uma pasta para acompanhar ou arquivos avulsos. Também dá para arrastar arquivos para esta janela."),
                    shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Adicionar")
                }
            } else {
                Tool(Icons.Rounded.Add, "Adicionar", tint = pal.accent) { open = true }
            }
            DropdownMenu(open, { open = false }) {
                DropdownMenuItem({ MenuText("Fontes online", "Ler e baixar quadrinhos") }, { open = false; online = true }, leadingIcon = { Icon(Icons.Rounded.Public, null) })
                DropdownMenuItem({ MenuText("Pasta…", "Acompanha a pasta: o que entrar nela aparece aqui") }, { open = false; app.addFolder() }, leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, null) })
                DropdownMenuItem({ MenuText("Arquivos…", "Só os que você escolher") }, { open = false; app.addFiles() }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.NoteAdd, null) })
                DropdownMenuItem({ MenuText("Procurar novidades", "Olha de novo as pastas da biblioteca") }, { open = false; app.library.rescan() }, leadingIcon = { Icon(Icons.Rounded.Refresh, null) })
            }
        }
    }
}

@Composable
fun MenuText(title: String, what: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(title)
        Text(what, style = MaterialTheme.typography.bodySmall, color = pal.soft)
    }
}

@Composable
private fun SearchField(app: AppState, modifier: Modifier, focus: Boolean = false) {
    val fr = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
    val shape = RoundedCornerShape(10.dp)
    Row(modifier.height(42.dp).clip(shape).background(pal.card).border(1.dp, pal.line, shape).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, Modifier.size(18.dp), tint = pal.soft)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (app.query.isEmpty()) Text("Buscar título, série, autor…", color = pal.soft, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            BasicTextField(app.query, { app.query = it }, Modifier.fillMaxWidth().focusRequester(fr), singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = pal.ink), cursorBrush = SolidColor(pal.accent))
        }
        if (app.query.isNotEmpty()) Icon(Icons.Rounded.Close, "Limpar", Modifier.size(18.dp).clip(CircleShape).clickable { app.query = "" }, tint = pal.soft)
    }
}

@Composable
private fun SelectionBar(app: AppState, data: LibraryData) {
    val ids = app.selection
    val books = data.books.filter { it.id in ids }
    Row(Modifier.fillMaxWidth().background(pal.accentSoft).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Tool(Icons.Rounded.Close, "Cancelar seleção", shortcut = "Esc") { app.selection = emptySet() }
        Spacer(Modifier.width(6.dp))
        Text(plural(books.size, "selecionado", "selecionados"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
        val fav = books.all { it.favorite }
        Tool(if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (fav) "Tirar dos favoritos" else "Favoritar") { app.library.updateAll(ids) { it.copy(favorite = !fav) } }
        val read = books.all { it.finished }
        Tool(if (read) Icons.Rounded.RemoveDone else Icons.Rounded.DoneAll, if (read) "Marcar como não lido" else "Marcar como lido") { app.library.updateAll(ids) { mark(it, !read) } }
        Tool(Icons.Rounded.Edit, "Editar informações", "Corrige série, seção e sentido de leitura de todos de uma vez.") { app.dialog = Dialog.Edit(ids) }
        Tool(Icons.Rounded.Delete, "Remover", "Tira da biblioteca; você escolhe se os arquivos também serão apagados.") { app.dialog = Dialog.Delete(ids) }
    }
}

private fun mark(b: Book, read: Boolean) =
    if (read) b.copy(finished = true, progress = 1f, opened = maxOf(b.opened, 1)) else b.copy(finished = false, progress = 0f, opened = 0)

@Composable
private fun UpdateNotice(app: AppState) {
    val s by app.updater.state.collectAsState()
    if (s is Updater.State.Available || s is Updater.State.Downloading || s is Updater.State.Ready) {
        UpdateCard(app.updater, Modifier.padding(horizontal = 20.dp, vertical = 6.dp).widthIn(max = 760.dp), compact = true)
    }
}

@Composable
private fun Empty(app: AppState) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        NiniveLogo(84.dp)
        Spacer(Modifier.height(22.dp))
        Text("Sua biblioteca começa com uma pasta", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            "Escolha onde estão seus livros, quadrinhos e PDFs. O Nínive mostra as capas, junta as edições da mesma série e deixa os arquivos no lugar onde estão.",
            Modifier.widthIn(max = 460.dp), textAlign = TextAlign.Center, color = pal.soft,
        )
        Spacer(Modifier.height(24.dp))
        Button({ app.addFolder() }, shape = RoundedCornerShape(10.dp)) { Icon(Icons.Rounded.CreateNewFolder, null); Spacer(Modifier.width(8.dp)); Text("Escolher pasta") }
        Spacer(Modifier.height(6.dp))
        TextButton({ app.addFiles() }) { Text("Adicionar só alguns arquivos") }
    }
}

// ---- Início

@Composable
private fun Home(app: AppState, settings: Settings, data: LibraryData, wide: Boolean) {
    val pad = if (wide) 28.dp else 16.dp
    val width = if (wide) settings.coverSize.dp else minOf(settings.coverSize, 150).dp * 0.8f
    val reading = remember(data.books) { data.books.filter { it.started && !it.finished && !it.missing }.sortedByDescending { it.opened }.take(12) }
    // Terminou uma edição e a seguinte ainda não foi aberta.
    val next = remember(data.books) {
        Shelves.group(data.books).filterIsInstance<Shelf.Series>()
            .filter { s -> s.read in 1 until s.books.size && s.books.none { it.started && !it.finished } }
            .sortedByDescending { it.newest }.map { it.next }.take(8)
    }
    val fresh = remember(data.books) { data.books.sortedByDescending { it.added }.take(60).let { Shelves.group(it) }.take(18) }

    @Composable
    fun row(shelves: List<Shelf>) = LazyRow(contentPadding = PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(shelves, key = { it.key }) { ShelfItem(app, it, false, Modifier.width(width)) }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
        if (reading.isNotEmpty()) {
            RowTitle("Continuar lendo", pad)
            LazyRow(contentPadding = PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(reading, key = { it.id }) { ContinueCard(app, it) }
            }
        }
        if (next.isNotEmpty()) {
            RowTitle("Próxima edição", pad)
            row(next.map { Shelf.Single(it) })
        }
        RowTitle("Chegaram por último", pad)
        row(fresh)
        for (s in listOf(Section.COMICS, Section.BOOKS, Section.DOCUMENTS, Section.TEXTS)) {
            val list = remember(data.books) { Shelves.group(data.books.filter { it.category == s.category }).sortedByDescending { it.newest }.take(14) }
            if (list.isEmpty()) continue
            RowTitle(s.label, pad) { app.go(s) }
            row(list)
        }
    }
}

@Composable
private fun RowTitle(text: String, pad: Dp, more: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = pad, end = pad, top = 22.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (more != null) Text("Ver tudo", Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = more).padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = pal.accent)
    }
}

@Composable
private fun ContinueCard(app: AppState, b: Book) {
    val menu = rememberMenu()
    Panel(Modifier.width(310.dp).bookMenu(menu)) {
        Row(Modifier.combinedClickable(onLongClick = { menu.value = Offset(40f, 40f) }) { app.open(b) }.padding(12.dp).height(126.dp)) {
            CoverImage(app, b, Modifier.width(86.dp).fillMaxHeight())
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Text(b.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(subtitle(b), style = MaterialTheme.typography.bodySmall, color = pal.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                Text(if (b.pages > 0) "Página ${Math.round(b.progress * (b.pages - 1)) + 1} de ${b.pages}" else "${b.percent}% lido", style = MaterialTheme.typography.labelMedium, color = pal.soft)
                Spacer(Modifier.height(6.dp))
                ProgressLine(b.progress)
            }
        }
        BookMenu(app, b, menu)
    }
}

@Composable
fun ProgressLine(p: Float, modifier: Modifier = Modifier) {
    val back = pal.line
    val fore = pal.progress
    Canvas(modifier.fillMaxWidth().height(4.dp)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(back, cornerRadius = r)
        if (p > 0) drawRoundRect(fore, size = Size(maxOf(size.height, size.width * p.coerceIn(0f, 1f)), size.height), cornerRadius = r)
    }
}

private fun subtitle(b: Book): String {
    val n = b.number
    return when {
        b.series.isNotBlank() && n != null && !b.title.contains("#") -> "${b.series} #${Names.label(n)}"
        b.author.isNotBlank() -> b.author
        b.year != null && b.series.isNotBlank() -> "${b.year}"
        else -> b.format.label
    }
}

// ---- Grade e séries

@Composable
private fun Grid(app: AppState, settings: Settings, shelves: List<Shelf>, wide: Boolean, empty: String, numbered: Boolean = false, header: (@Composable () -> Unit)? = null) {
    if (shelves.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.Center) { Text(empty, Modifier.widthIn(max = 420.dp), color = pal.soft, textAlign = TextAlign.Center) }
        return
    }
    val pad = if (wide) 28.dp else 16.dp
    val min = if (wide) settings.coverSize.dp else minOf(settings.coverSize, 160).dp * 0.68f
    LazyVerticalGrid(
        GridCells.Adaptive(min), contentPadding = PaddingValues(start = pad, end = pad, top = 10.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(if (wide) 22.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        if (header != null) item(span = { GridItemSpan(maxLineSpan) }) { header() }
        items(shelves, key = { it.key }) { ShelfItem(app, it, numbered) }
    }
}

@Composable
private fun SeriesPage(app: AppState, settings: Settings, data: LibraryData, key: String, wide: Boolean) {
    val s = remember(data.books, key) {
        val (cat, k) = key.split('/', limit = 2)
        data.books.filter { it.category.name == cat && it.seriesKey == k }.sortedWith(Shelves.byNumber)
    }
    if (s.isEmpty()) {
        LaunchedEffect(Unit) { app.series = null }
        return
    }
    val shelf = Shelf.Series(s.groupingBy { it.series }.eachCount().maxBy { it.value }.key, key, s)
    Grid(app, settings, s.map { Shelf.Single(it) }, wide, "", numbered = true) {
        Column(Modifier.padding(bottom = 6.dp)) {
            Text(shelf.name, style = MaterialTheme.typography.headlineMedium)
            val gaps = missing(s)
            Text(
                listOfNotNull(
                    plural(s.size, "edição", "edições"),
                    if (shelf.read > 0) plural(shelf.read, "lida", "lidas") else null,
                    s.firstOrNull { it.author.isNotBlank() }?.author,
                    if (gaps.isNotEmpty()) "${if (gaps.size == 1) "falta" else "faltam"} ${gaps.take(6).joinToString(", ") { "#$it" }}${if (gaps.size > 6) "…" else ""}" else null,
                ).joinToString(" · "),
                color = pal.soft, style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val n = shelf.next
                Button({ app.open(n) }, shape = RoundedCornerShape(10.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.MenuBook, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text((if (n.started && !n.finished) "Continuar" else "Ler") + (n.number?.let { " #${Names.label(it)}" } ?: ""))
                }
                OutlinedButton({ app.dialog = Dialog.Edit(s.map { it.id }.toSet()) }, shape = RoundedCornerShape(10.dp)) { Text("Editar série") }
            }
        }
    }
}

/** Números que faltam no meio da coleção. */
private fun missing(s: List<Book>): List<Int> {
    if (s.any { it.volume != s[0].volume }) return emptyList()
    val have = s.mapNotNull { it.number?.toInt() }.toSet()
    if (have.size < 2 || have.max() - have.min() > 400) return emptyList()
    return (have.min()..have.max()).filter { it !in have }
}

@Composable
private fun ShelfItem(app: AppState, shelf: Shelf, numbered: Boolean, modifier: Modifier = Modifier) {
    val b = when (shelf) { is Shelf.Single -> shelf.book; is Shelf.Series -> shelf.books.first() }
    val ids = when (shelf) { is Shelf.Single -> setOf(b.id); is Shelf.Series -> shelf.books.map { it.id }.toSet() }
    val pile = shelf as? Shelf.Series
    val selecting = app.selection.isNotEmpty()
    val selected = selecting && app.selection.containsAll(ids)
    fun toggle() { app.selection = if (selected) app.selection - ids else app.selection + ids }
    val title = pile?.name ?: b.title
    val menu = rememberMenu()
    Column(
        modifier.clip(RoundedCornerShape(8.dp))
            .hint(title, if (pile != null) "Série com ${pile.books.size} edições. Clique para ver todas." else describe(b) + "\nBotão direito: mais opções.")
            .then(if (pile == null) Modifier.bookMenu(menu) else Modifier)
            .combinedClickable(onLongClick = { toggle() }) {
                if (selecting) {
                    toggle()
                } else if (pile != null) {
                    // Da tela inicial, a série abre dentro da sua seção.
                    if (app.section == Section.HOME) app.go(Section.entries.first { it.category == b.category })
                    app.series = pile.key
                } else {
                    app.open(b)
                }
            },
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.66f)) {
            if (pile != null) Pile()
            CoverImage(app, b, Modifier.fillMaxSize().then(if (pile != null) Modifier.padding(top = 9.dp, end = 9.dp) else Modifier))
            val n = b.number
            val badge = when {
                pile != null -> "${pile.books.size}"
                numbered && n != null -> "#${Names.label(n)}"
                else -> null
            }
            if (badge != null) {
                // Pilha: contagem no canto de cima, longe do número impresso na capa.
                Text(
                    badge, Modifier.align(if (pile != null) Alignment.TopEnd else Alignment.BottomStart).padding(start = 7.dp, top = 7.dp, bottom = 7.dp, end = if (pile != null) 16.dp else 7.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xE614233F)).padding(horizontal = 8.dp, vertical = 3.dp),
                    color = Color.White, style = MaterialTheme.typography.labelLarge,
                )
            }
            if (pile == null) {
                Row(Modifier.align(Alignment.TopStart).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (b.favorite) Dot(Icons.Rounded.Star, pal.progress)
                    if (b.missing) Dot(Icons.Rounded.LinkOff, Color(0xFFB3261E)) else if (b.problem != null) Dot(Icons.Rounded.Lock, Color(0xFF5A667C))
                }
            }
            if ((pile?.let { it.read == it.books.size } ?: b.finished) && !selecting) {
                Dot(Icons.Rounded.Check, Color(0xFF2E7D4F), Modifier.align(Alignment.BottomEnd).padding(end = if (pile != null) 15.dp else 6.dp, bottom = 6.dp))
            }
            if (selecting) {
                Box(Modifier.matchParentSize().background(if (selected) pal.accent.copy(alpha = 0.28f) else Color.Transparent))
                Icon(
                    if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null,
                    Modifier.align(Alignment.TopEnd).padding(14.dp).clip(CircleShape).background(Color.White), tint = Color(0xFF1F4E9E),
                )
            }
            BookMenu(app, b, menu)
        }
        Spacer(Modifier.height(8.dp))
        val p = if (pile != null) pile.read / pile.books.size.toFloat() else if (b.started && !b.finished) b.progress else 0f
        if (p > 0f && p < 1f) ProgressLine(p, Modifier.padding(bottom = 6.dp))
        Text(title, Modifier.padding(horizontal = 2.dp), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            if (pile != null) plural(pile.books.size, "edição", "edições") else subtitle(b), Modifier.padding(horizontal = 2.dp),
            style = MaterialTheme.typography.bodySmall, color = pal.soft, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun describe(b: Book) = buildString {
    append(b.format.label)
    if (b.pages > 0) append(" · ${plural(b.pages, "página", "páginas")}")
    append(" · ${bytes(b.size)}")
    if (b.started) append(" · ${b.percent}% lido")
    b.problem?.let { append("\n$it") }
    if (b.missing) append("\nO arquivo não está mais no lugar.")
}

@Composable
private fun Dot(icon: ImageVector, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(24.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(15.dp), tint = Color.White) }
}

/** Folhas de trás da pilha de uma série. */
@Composable
private fun Pile() {
    val c = pal.card
    val l = if (pal.dark) Color(0xFF46536F) else Color(0xFFB4BECF)
    Canvas(Modifier.fillMaxSize()) {
        val u = 1.dp.toPx()
        for (i in 2 downTo 1) {
            val o = Offset(i * 4.5f * u, (2 - i) * 4.5f * u)
            val s = Size(size.width - 9 * u, size.height - 9 * u)
            drawRoundRect(c, o, s, CornerRadius(5 * u))
            drawRoundRect(l, o, s, CornerRadius(5 * u), style = Stroke(u))
        }
    }
}

@Composable
fun CoverImage(app: AppState, b: Book, modifier: Modifier) {
    val image by produceState(app.coverNow(b), b.id, b.cover) { value = if (b.cover != 0L) app.cover(b) else null }
    val shape = RoundedCornerShape(5.dp)
    Box(modifier.shadow(if (pal.dark) 0.dp else 3.dp, shape).clip(shape).background(pal.card).border(1.dp, pal.line, shape)) {
        val i = image
        if (i != null) {
            // Capas fora do padrão aparecem inteiras; as demais preenchem a moldura.
            Image(i, b.title, Modifier.fillMaxSize(), contentScale = if (b.ratio in 0.55f..0.85f) ContentScale.Crop else ContentScale.Fit)
        } else {
            val tone = listOf(Color(0xFF1F4E9E), Color(0xFF2F6F73), Color(0xFF6B4A7D), Color(0xFF8A5A2B), Color(0xFF3E5C76))[Math.floorMod(b.title.hashCode(), 5)]
            Column(Modifier.fillMaxSize().background(tone).padding(12.dp)) {
                Text(b.title, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleSmall, overflow = TextOverflow.Ellipsis)
                Text(b.format.label, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

// ---- Menu de cada livro

@Composable
private fun rememberMenu() = remember { mutableStateOf<Offset?>(null) }

/** O botão direito abre as opções do livro. */
private fun Modifier.bookMenu(menu: MutableState<Offset?>): Modifier = pointerInput(menu) {
    awaitEachGesture {
        val e = awaitPointerEvent(PointerEventPass.Initial)
        if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
            menu.value = e.changes.first().position
            e.changes.forEach { it.consume() }
        }
    }
}

@Composable
private fun BookMenu(app: AppState, b: Book, menu: MutableState<Offset?>) {
    val at = menu.value ?: return
    val d = LocalDensity.current
    val close = { menu.value = null }
    Box(Modifier.offset(with(d) { at.x.toDp() }, with(d) { at.y.toDp() }).size(1.dp)) {
        DropdownMenu(true, close) { BookMenuItems(app, b, close) }
    }
}

@Composable
private fun BookMenuItems(app: AppState, b: Book, close: () -> Unit) {
    @Composable
    fun item(text: String, icon: ImageVector, action: () -> Unit) = DropdownMenuItem({ Text(text) }, { close(); action() }, leadingIcon = { Icon(icon, null) })
    item("Abrir", Icons.AutoMirrored.Rounded.MenuBook) { app.open(b) }
    if (b.format.isPlainText) item("Editar texto", Icons.Rounded.EditNote) { app.edit(b) }
    item(if (b.favorite) "Tirar dos favoritos" else "Favoritar", if (b.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder) { app.library.update(b.id) { it.copy(favorite = !it.favorite) } }
    item(if (b.finished) "Marcar como não lido" else "Marcar como lido", Icons.Rounded.DoneAll) { app.library.update(b.id) { mark(it, !it.finished) } }
    HorizontalDivider()
    item("Editar informações…", Icons.Rounded.Edit) { app.dialog = Dialog.Edit(setOf(b.id)) }
    item("Detalhes", Icons.Rounded.Info) { app.dialog = Dialog.Details(b.id) }
    if (b.format != Format.PDF) item("Salvar como PDF…", Icons.Rounded.PictureAsPdf) { app.exportPdf(b) }
    if (app.platform.canShare) item("Compartilhar", Icons.Rounded.Share) { app.platform.share(b.file) }
    item("Mostrar na pasta", Icons.Rounded.FolderOpen) { app.platform.reveal(b.file) }
    item("Selecionar", Icons.Rounded.CheckCircle) { app.selection += b.id }
    HorizontalDivider()
    item("Remover…", Icons.Rounded.Delete) { app.dialog = Dialog.Delete(setOf(b.id)) }
}
