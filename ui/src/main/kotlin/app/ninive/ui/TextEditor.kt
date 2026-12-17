package app.ninive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ninive.core.Book
import app.ninive.core.Format
import app.ninive.core.convert.TextFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Editor de TXT, MD, LOG e NFO: mantém a codificação e as quebras de linha do arquivo. */
class TextEditorState(val app: AppState, val book: Book, private val source: TextFile) {
    var value by mutableStateOf(TextFieldValue(source.text))
    private var saved by mutableStateOf(source.text)
    var confirm by mutableStateOf(false)
    val modified get() = value.text != saved
    val info get() = "${source.encoding.label} · ${if (source.crlf) "Windows" else "Unix"}"
    private var savedOnce = false

    fun save(then: () -> Unit = {}) {
        val text = value.text
        app.scope.launch {
            runCatching { withContext(Dispatchers.IO) { TextFile.write(book.file, text, source.encoding, source.crlf) } }
                .onSuccess {
                    saved = text
                    savedOnce = true
                    app.message("Texto salvo")
                    then()
                }
                .onFailure { app.message("Não foi possível salvar: ${it.message}") }
        }
    }

    fun requestClose() { if (modified) confirm = true else close() }

    fun close() {
        app.writer = null
        if (!savedOnce) return
        app.library.update(book.id) { it.copy(size = book.file.length(), modified = book.file.lastModified()) }
        app.library.refresh(setOf(book.id))
        if (app.reader?.book?.id == book.id) app.library.book(book.id)?.let { app.open(it) }
    }
}

@Composable
fun TextEditorScreen(s: TextEditorState) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().background(pal.side).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.AutoMirrored.Rounded.ArrowBack, "Voltar", shortcut = "Esc") { s.requestClose() }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(s.book.file.name + if (s.modified) " •" else "", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val words = remember(s.value.text) { s.value.text.split(Regex("\\s+")).count { it.isNotEmpty() } }
                Text("${plural(words, "palavra", "palavras")} · ${s.info}", style = MaterialTheme.typography.bodySmall, color = pal.soft)
            }
            Button({ s.save() }, enabled = s.modified) { Icon(Icons.Rounded.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Salvar") }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(pal.card).verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            val mono = s.book.format != Format.TEXT || !s.book.file.extension.equals("txt", true)
            BasicTextField(
                s.value, { s.value = it }, Modifier.widthIn(max = 860.dp).fillMaxWidth().defaultMinSize(minHeight = 500.dp).padding(horizontal = 24.dp, vertical = 20.dp),
                textStyle = TextStyle(color = pal.ink, fontSize = 16.sp, lineHeight = 25.sp, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default),
                cursorBrush = SolidColor(pal.accent),
            )
        }
    }
    if (s.confirm) UnsavedDialog({ s.confirm = false }, { s.confirm = false; s.save { s.close() } }, { s.confirm = false; s.close() })
}

@Composable
fun UnsavedDialog(stay: () -> Unit, save: () -> Unit, discard: () -> Unit) {
    AlertDialog(
        stay, { Button(save) { Text("Salvar") } },
        dismissButton = { Row { TextButton(stay) { Text("Continuar editando") }; TextButton(discard) { Text("Descartar", color = MaterialTheme.colorScheme.error) } } },
        title = { Text("Salvar as alterações?") }, text = { Text("Se descartar, o arquivo fica como estava antes.") },
    )
}
