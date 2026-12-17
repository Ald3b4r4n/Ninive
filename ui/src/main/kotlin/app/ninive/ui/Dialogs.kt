package app.ninive.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.ninive.core.Category
import app.ninive.core.Names
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun Dialogs(app: AppState) {
    val close = { app.dialog = null }
    when (val d = app.dialog) {
        null -> Unit
        is Dialog.Edit -> key(d) { EditDialog(app, d.ids, close) }
        is Dialog.Delete -> key(d) { DeleteDialog(app, d.ids, close) }
        is Dialog.Details -> app.library.book(d.id)?.let { b ->
            AlertDialog(close, { TextButton(close) { Text("Fechar") } }, title = { Text(b.title) }, text = {
                SelectionContainer {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val date = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT)
                        Fact("Autor", b.author)
                        Fact("Série", b.series + (b.number?.let { " #${Names.label(it)}" } ?: ""))
                        Fact("Formato", b.format.label)
                        Fact("Páginas", if (b.pages > 0) "${b.pages}" else "")
                        Fact("Tamanho", bytes(b.size))
                        Fact("Arquivo de", date.format(Date(b.modified)))
                        Fact("Última leitura", if (b.opened > 1) "${date.format(Date(b.opened))} · ${b.percent}%" else "")
                        Fact("Onde está", b.path)
                        Fact("Aviso", b.problem ?: if (b.missing) "O arquivo não está mais no lugar" else "")
                    }
                }
            })
        }
        is Dialog.Crash -> AlertDialog(
            close, { TextButton({ app.platform.copyText(d.text); app.message("Relatório copiado"); close() }) { Text("Copiar relatório") } },
            dismissButton = { TextButton(close) { Text("Fechar") } },
            title = { Text("O Nínive fechou sozinho da última vez") },
            text = { Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) { Text(d.text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } },
        )
    }
}

@Composable
private fun Fact(name: String, value: String) {
    if (value.isBlank()) return
    Column {
        Text(name, style = MaterialTheme.typography.labelMedium, color = pal.soft)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DeleteDialog(app: AppState, ids: Set<String>, close: () -> Unit) {
    var files by remember { mutableStateOf(false) }
    val one = ids.singleOrNull()?.let { app.library.book(it)?.title }
    val where = if (app.platform.isDesktop) "computador" else "celular"
    AlertDialog(
        close, {
            Button(
                {
                    close()
                    app.selection = emptySet()
                    val failed = app.library.remove(ids, files)
                    app.message(if (failed.isNotEmpty()) "Não foi possível apagar ${plural(failed.size, "arquivo", "arquivos")}" else if (files) "Apagado do $where" else "Removido da biblioteca")
                },
                colors = if (files) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors(),
            ) { Text(if (files) "Apagar do $where" else "Remover") }
        },
        dismissButton = { TextButton(close) { Text("Cancelar") } },
        title = { Text(if (one != null) "Remover “$one”?" else "Remover ${ids.size} itens?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (files) "O arquivo será apagado para sempre. Não há como desfazer." else "Sai da biblioteca, mas o arquivo continua onde está.")
                Row(Modifier.fillMaxWidth().clickable { files = !files }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(files, { files = it })
                    Text("Apagar também do $where")
                }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditDialog(app: AppState, ids: Set<String>, close: () -> Unit) {
    val books = remember { app.library.data.value.books.filter { it.id in ids } }
    if (books.isEmpty()) return
    val one = books.singleOrNull()
    val mixedSeries = books.map { it.series }.distinct().size > 1
    val mixedAuthor = books.map { it.author }.distinct().size > 1
    var title by remember { mutableStateOf(one?.title.orEmpty()) }
    var series by remember { mutableStateOf(if (mixedSeries) "" else books[0].series) }
    var number by remember { mutableStateOf(one?.number?.let { Names.label(it) }.orEmpty()) }
    var author by remember { mutableStateOf(if (mixedAuthor) "" else books[0].author) }
    var category by remember { mutableStateOf(books.map { it.category }.distinct().singleOrNull()) }
    val rtlBefore = books.all { it.rightToLeft }
    var rtl by remember { mutableStateOf(rtlBefore) }
    AlertDialog(
        close, {
            Button({
                val n = number.trim().replace(',', '.').toDoubleOrNull()
                app.library.updateAll(ids) { b ->
                    b.copy(
                        title = if (one != null && title.isNotBlank()) title.trim() else b.title,
                        series = if (series.isBlank() && mixedSeries) b.series else series.trim(),
                        number = if (one != null) n else b.number,
                        author = if (author.isBlank() && mixedAuthor) b.author else author.trim(),
                        category = category ?: b.category, rightToLeft = if (rtl == rtlBefore) b.rightToLeft else rtl, edited = true,
                    )
                }
                app.selection = emptySet()
                // O nome da série pode ter mudado: volta para a seção em vez de mostrar uma página vazia.
                if (one == null) app.series = null
                close()
            }) { Text("Salvar") }
        },
        dismissButton = { TextButton(close) { Text("Cancelar") } },
        title = { Text(if (one != null) "Editar informações" else "Editar ${books.size} itens") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (one != null) OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Título") })
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(series, { series = it }, Modifier.weight(1f), label = { Text("Série") }, singleLine = true, placeholder = { if (mixedSeries) Text("Manter as atuais") })
                    if (one != null) OutlinedTextField(number, { number = it }, Modifier.width(96.dp), label = { Text("Número") }, singleLine = true)
                }
                OutlinedTextField(author, { author = it }, Modifier.fillMaxWidth(), label = { Text("Autor") }, singleLine = true, placeholder = { if (mixedAuthor) Text("Manter os atuais") })
                Text("Seção", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Category.entries.forEach { c -> FilterChip(category == c, { category = c }, { Text(c.label) }) }
                }
                Row(Modifier.fillMaxWidth().clickable { rtl = !rtl }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Ler da direita para a esquerda")
                        Text("Para mangás no sentido original", style = MaterialTheme.typography.bodySmall, color = pal.soft)
                    }
                    Switch(rtl, { rtl = it })
                }
            }
        },
    )
}

/** Diálogo de uma caixa de texto. */
@Composable
fun AskText(title: String, initial: String, confirm: String, what: String = "", singleLine: Boolean = true, secret: Boolean = false, allowEmpty: Boolean = false, extra: @Composable () -> Unit = {}, close: () -> Unit, done: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun ok() { if (allowEmpty || text.isNotBlank()) { close(); done(text) } }
    AlertDialog(
        close, { Button({ ok() }, enabled = allowEmpty || text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(close) { Text("Cancelar") } },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (what.isNotEmpty()) Text(what)
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = singleLine, minLines = if (singleLine) 1 else 3, maxLines = if (singleLine) 1 else 8,
                    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
                        imeAction = if (singleLine) ImeAction.Done else ImeAction.Default,
                    ),
                    keyboardActions = KeyboardActions(onDone = { ok() }),
                )
                extra()
            }
        },
    )
}
