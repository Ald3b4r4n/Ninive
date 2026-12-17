package app.ninive.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.RotateLeft
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.ninive.core.Box as PageBox
import app.ninive.core.docs.FormField
import app.ninive.core.docs.Note
import app.ninive.core.docs.Vec
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val EditTool.icon: ImageVector
    get() = when (this) {
        EditTool.READ -> Icons.Rounded.TextFields
        EditTool.MOVE -> Icons.Rounded.OpenWith
        EditTool.HIGHLIGHT -> Icons.Rounded.BorderColor
        EditTool.UNDERLINE -> Icons.Rounded.FormatUnderlined
        EditTool.STRIKE -> Icons.Rounded.FormatStrikethrough
        EditTool.PEN -> Icons.Rounded.Gesture
        EditTool.RECT -> Icons.Rounded.CropSquare
        EditTool.ELLIPSE -> Icons.Rounded.RadioButtonUnchecked
        EditTool.LINE -> Icons.Rounded.HorizontalRule
        EditTool.ARROW -> Icons.Rounded.NorthEast
        EditTool.TEXT -> Icons.Rounded.Title
        EditTool.NOTE -> Icons.Rounded.StickyNote2
        EditTool.EDIT_TEXT -> Icons.Rounded.EditNote
        EditTool.REDACT -> Icons.Rounded.FormatColorReset
    }

private val inks = listOf(0x1F4E9E, 0xC0262D, 0x1B7F4B, 0x111111, 0xE08A00, 0x7B3FA0)
private val markers = listOf(0xF5C76B, 0x9BE38E, 0x8CC8FF, 0xF7A1C4)

@Composable
fun EditBar(r: ReaderState, settings: Settings) {
    Column(Modifier.fillMaxWidth().background(pal.side)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            EditTool.entries.forEach { t -> Tool(t.icon, t.label, t.what, selected = r.tool == t) { r.choose(t) } }
            Sep()
            Tool(Icons.Rounded.Image, "Imagem", "Escolha uma imagem; ela entra no meio da página e pode ser movida e redimensionada.") { addImage(r) }
            Tool(Icons.Rounded.Draw, "Assinatura", "Desenhe sua assinatura uma vez e coloque-a em qualquer PDF.") { if (settings.signature.isEmpty()) r.ask = Ask.Signature else placeSignature(r, settings) }
            Tool(Icons.Rounded.GridView, "Organizar páginas", "Girar, apagar, mudar a ordem, inserir e extrair páginas.") { r.ask = Ask.Pages }
            Sep()
            Tool(Icons.AutoMirrored.Rounded.Undo, "Desfazer", shortcut = "Ctrl+Z", enabled = r.canUndo) { r.undo() }
            Tool(Icons.AutoMirrored.Rounded.Redo, "Refazer", shortcut = "Ctrl+Y", enabled = r.canRedo) { r.undo(redo = true) }
            Spacer(Modifier.width(8.dp))
            Button({ r.save() }, enabled = r.modified && !r.saving, modifier = Modifier.hint("Salvar", "Grava as alterações no arquivo original.", "Ctrl+S"), contentPadding = PaddingValues(horizontal = 14.dp)) {
                Icon(Icons.Rounded.Save, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (r.saving) "Salvando…" else "Salvar")
            }
        }
        val tool = r.tool
        val picked = r.picked
        if (tool.drags || tool == EditTool.TEXT || picked != null) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (picked != null) {
                    val (p, n) = picked
                    Text("Selecionado", style = MaterialTheme.typography.labelLarge, color = pal.soft)
                    if (n.kind == Note.Kind.FREE_TEXT || n.kind == Note.Kind.TEXT) TextButton({ r.ask = Ask.EditNote(p, n) }) { Text("Editar texto") }
                    TextButton({ r.picked = null; r.edit(p) { it.deleteNote(p, n.index) } }) { Icon(Icons.Rounded.Delete, null); Spacer(Modifier.width(4.dp)); Text("Apagar", color = MaterialTheme.colorScheme.error) }
                    Text("Arraste para mover; puxe a bolinha do canto para mudar o tamanho.", style = MaterialTheme.typography.bodySmall, color = pal.soft)
                } else if (tool == EditTool.REDACT) {
                    Text("O trecho apagado some do arquivo ao salvar. Desfazer funciona até lá.", style = MaterialTheme.typography.bodySmall, color = pal.soft)
                } else {
                    val list = if (tool == EditTool.HIGHLIGHT) markers else inks
                    val now = if (tool == EditTool.HIGHLIGHT) settings.markColor else settings.penColor
                    list.forEach { c ->
                        Box(
                            Modifier.size(26.dp).clip(CircleShape).background(Color(0xFF000000.toInt() or c))
                                .border(if (c == now) 3.dp else 1.dp, if (c == now) pal.ink else pal.line, CircleShape)
                                .clickable { r.app.settings.update { if (tool == EditTool.HIGHLIGHT) it.copy(markColor = c) else it.copy(penColor = c) } },
                        )
                    }
                    if (tool == EditTool.PEN || tool in setOf(EditTool.RECT, EditTool.ELLIPSE, EditTool.LINE, EditTool.ARROW)) {
                        Text("Espessura", style = MaterialTheme.typography.labelMedium, color = pal.soft)
                        Slider(settings.penWidth, { v -> r.app.settings.update { it.copy(penWidth = v) } }, Modifier.width(140.dp), valueRange = 0.5f..8f)
                    }
                    if (tool == EditTool.TEXT) {
                        Text("Tamanho", style = MaterialTheme.typography.labelMedium, color = pal.soft)
                        Slider(settings.textPt, { v -> r.app.settings.update { it.copy(textPt = v) } }, Modifier.width(140.dp), valueRange = 7f..36f)
                        Text("${settings.textPt.toInt()} pt", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun Sep() = Box(Modifier.padding(horizontal = 6.dp).width(1.dp).height(26.dp).background(pal.line))

private fun addImage(r: ReaderState) {
    r.scope.launch {
        val f = r.app.platform.pickFiles("Escolher imagem", listOf("png", "jpg", "jpeg", "webp", "gif", "bmp"), false).firstOrNull() ?: return@launch
        val data = withContext(Dispatchers.IO) { f.readBytes() }
        val img = withContext(Dispatchers.Default) { r.app.platform.decode(data) } ?: return@launch r.app.message("Não foi possível ler essa imagem")
        val p = r.page
        val s = r.size(p)
        val w = s.width * 0.4f
        val h = w * img.height / maxOf(1, img.width)
        r.choose(EditTool.MOVE)
        r.edit(p) { it.image(p, PageBox(s.width / 2 - w / 2, s.height / 2 - h / 2, s.width / 2 + w / 2, s.height / 2 + h / 2), data) }
    }
}

private fun placeSignature(r: ReaderState, settings: Settings) {
    val p = r.page
    val s = r.size(p)
    val w = minOf(180f, s.width * 0.4f)
    val x0 = s.width / 2 - w / 2
    val y0 = s.height * 0.7f
    val strokes = settings.signature.map { st -> st.points.chunked(2).map { (x, y) -> Vec(x0 + x * w, y0 + y * w) } }
    r.choose(EditTool.MOVE)
    r.edit(p) { it.ink(p, strokes, 0x10243F, 1.6f) }
    r.app.message("Assinatura colocada. Arraste para o lugar certo.")
}

// ---- Diálogos do leitor

@Composable
fun ReaderAsks(r: ReaderState) {
    val close = { r.ask = null }
    val s = r.app.settings.now
    when (val a = r.ask) {
        null -> Unit
        is Ask.FreeText -> AskText("Caixa de texto", "", "Colocar", singleLine = false, close = close) { t ->
            val lines = t.lines()
            val w = (lines.maxOf { it.length } * s.textPt * 0.55f + 10).coerceIn(40f, r.size(a.page).width - a.at.x)
            val h = lines.size * s.textPt * 1.3f + 8
            r.edit(a.page) { it.freeText(a.page, PageBox(a.at.x, a.at.y, a.at.x + w, a.at.y + h), t, s.textPt, s.penColor) }
        }
        is Ask.NewNote -> AskText("Nova nota", "", "Colocar", "Fica como um ícone na página; o texto aparece ao clicar.", singleLine = false, close = close) { t -> r.edit(a.page) { it.note(a.page, a.at, t) } }
        is Ask.EditNote -> AskText("Editar texto", a.note.contents, "Salvar", singleLine = false, close = close) { t -> r.edit(a.page) { it.editNote(a.page, a.note.index, t) } }
        is Ask.ShowNote -> AlertDialog(close, { TextButton(close) { Text("Fechar") } }, title = { Text("Nota") }, text = { Text(a.text) })
        is Ask.Line -> AskText("Corrigir texto", a.line.text, "Trocar", "A linha é reescrita com uma fonte parecida com a original.", close = close) { t -> r.edit(a.page) { it.replaceLine(a.page, a.line, t) } }
        is Ask.Field -> FieldDialog(r, a.page, a.field, close)
        Ask.Signature -> SignatureDialog(r, close)
        Ask.GoTo -> AskText("Ir para a página", "", "Ir", "De 1 a ${r.pageCount}", close = close) { t -> t.trim().toIntOrNull()?.let { r.goTo(it - 1) } }
        Ask.Pages -> PagesDialog(r, close)
        Ask.Password -> AskText(
            "Proteger com senha", "", "Salvar", "O PDF passa a pedir esta senha para abrir. Deixe em branco para tirar a senha.", secret = true, allowEmpty = true, close = close,
        ) { t -> r.save(newPassword = t) }
        Ask.Unsaved -> UnsavedDialog(close, { close(); r.save { r.app.closeReader() } }, { close(); r.app.closeReader() })
        is Ask.Link -> close()
    }
}

@Composable
private fun FieldDialog(r: ReaderState, page: Int, f: FormField, close: () -> Unit) {
    if (f.kind == FormField.Kind.CHOICE && f.options.isNotEmpty()) {
        AlertDialog(close, {}, dismissButton = { TextButton(close) { Text("Cancelar") } }, title = { Text(f.label.ifBlank { "Escolha" }) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                f.options.forEach { o ->
                    Row(Modifier.fillMaxWidth().clickable { close(); r.edit(page) { it.setField(page, f.index, o) } }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(o == f.value, null)
                        Spacer(Modifier.width(8.dp))
                        Text(o)
                    }
                }
            }
        })
    } else {
        AskText(f.label.ifBlank { "Preencher campo" }, f.value, "Preencher", singleLine = !f.multiline, allowEmpty = true, close = close) { t -> r.edit(page) { it.setField(page, f.index, t) } }
    }
}

@Composable
private fun SignatureDialog(r: ReaderState, close: () -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var width by remember { mutableStateOf(1f) }
    AlertDialog(
        close, {
            Button({
                val all = strokes.flatten()
                if (all.isEmpty()) return@Button
                val minX = all.minOf { it.x }
                val minY = all.minOf { it.y }
                val span = maxOf(1f, all.maxOf { it.x } - minX)
                val sig = strokes.map { s -> Stroke(s.flatMap { listOf((it.x - minX) / span, (it.y - minY) / span) }) }
                r.app.settings.update { it.copy(signature = sig) }
                close()
                placeSignature(r, r.app.settings.now)
            }, enabled = strokes.isNotEmpty()) { Text("Usar") }
        },
        dismissButton = { Row { TextButton({ strokes.clear() }) { Text("Limpar") }; TextButton(close) { Text("Cancelar") } } },
        title = { Text("Sua assinatura") },
        text = {
            Column {
                Text("Desenhe com o mouse ou o dedo. Ela fica guardada para os próximos documentos.", style = MaterialTheme.typography.bodySmall, color = pal.soft)
                Spacer(Modifier.height(10.dp))
                val ink = Color(0xFF10243F)
                Canvas(
                    Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).border(1.dp, pal.line, RoundedCornerShape(10.dp))
                        .pointerInput(Unit) {
                            width = size.width.toFloat()
                            awaitEachGesture {
                                val d = awaitFirstDown()
                                d.consume()
                                val pts = arrayListOf(d.position)
                                current = pts.toList()
                                while (true) {
                                    val e = awaitPointerEvent()
                                    val c = e.changes.firstOrNull { it.id == d.id } ?: break
                                    if (!c.pressed) break
                                    c.consume()
                                    pts += c.position
                                    current = pts.toList()
                                }
                                if (pts.size > 1) strokes += pts.toList()
                                current = emptyList()
                            }
                        },
                ) {
                    (strokes + listOf(current)).forEach { s ->
                        if (s.size > 1) drawPath(Path().apply { moveTo(s[0].x, s[0].y); s.drop(1).forEach { lineTo(it.x, it.y) } }, ink, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
                    }
                }
            }
        },
    )
}

@Composable
private fun PagesDialog(r: ReaderState, close: () -> Unit) {
    var picked by remember { mutableStateOf(setOf(r.page)) }
    val sorted = picked.sorted()
    fun after(at: Int) { picked = setOf(at.coerceIn(0, maxOf(0, r.pageCount - 1))) }
    AlertDialog(
        close, { Button(close) { Text("Pronto") } },
        title = { Text("Organizar páginas") },
        text = {
            Column(Modifier.widthIn(min = 320.dp, max = 760.dp)) {
                Text("Clique para escolher; toque longo ou clique com Ctrl para escolher várias. ${plural(picked.size, "escolhida", "escolhidas")}.", style = MaterialTheme.typography.bodySmall, color = pal.soft)
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tool(Icons.AutoMirrored.Rounded.RotateLeft, "Girar para a esquerda") { r.edit(r.page, structure = true) { it.rotate(sorted, -90) } }
                    Tool(Icons.AutoMirrored.Rounded.RotateRight, "Girar para a direita") { r.edit(r.page, structure = true) { it.rotate(sorted, 90) } }
                    Tool(Icons.Rounded.ArrowUpward, "Mover para antes") {
                        val first = sorted.first()
                        if (first > 0) {
                            val order = (0 until r.pageCount).toMutableList()
                            order.removeAll(sorted.toSet())
                            order.addAll(first - 1, sorted)
                            r.edit(r.page, structure = true, at = first - 1) { it.arrange(order) }
                            picked = sorted.map { it - 1 }.toSet()
                        }
                    }
                    Tool(Icons.Rounded.ArrowDownward, "Mover para depois") {
                        val last = sorted.last()
                        if (last < r.pageCount - 1) {
                            val order = (0 until r.pageCount).toMutableList()
                            order.removeAll(sorted.toSet())
                            order.addAll(sorted.first() + 1 - 0, sorted)
                            r.edit(r.page, structure = true, at = sorted.first() + 1) { it.arrange(order) }
                            picked = sorted.map { it + 1 }.toSet()
                        }
                    }
                    Tool(Icons.Rounded.Delete, "Apagar páginas", enabled = picked.size < r.pageCount) {
                        r.edit(r.page, structure = true, at = sorted.first()) { it.delete(picked) }
                        after(sorted.first())
                    }
                    Tool(Icons.Rounded.NoteAdd, "Página em branco depois") { val at = sorted.last() + 1; r.edit(r.page, structure = true, at = at) { it.insertBlank(at) }; after(at) }
                    Tool(Icons.Rounded.PostAdd, "Inserir outro PDF depois") {
                        r.scope.launch {
                            val f = r.app.platform.pickFiles("Inserir PDF", listOf("pdf"), false).firstOrNull() ?: return@launch
                            val at = sorted.last() + 1
                            r.edit(r.page, structure = true, at = at) { it.insertPdf(at, f) }
                        }
                    }
                    Tool(Icons.Rounded.AddPhotoAlternate, "Inserir imagem como página") {
                        r.scope.launch {
                            val f = r.app.platform.pickFiles("Inserir imagem", listOf("png", "jpg", "jpeg"), false).firstOrNull() ?: return@launch
                            val data = withContext(Dispatchers.IO) { f.readBytes() }
                            val at = sorted.last() + 1
                            r.edit(r.page, structure = true, at = at) { it.insertImage(at, data) }
                        }
                    }
                    Tool(Icons.Rounded.Output, "Extrair para um PDF novo", "Salva só as páginas escolhidas em outro arquivo.") {
                        r.scope.launch {
                            val f: File = r.app.platform.pickSave("Extrair páginas", "${r.book.file.nameWithoutExtension} (páginas).pdf") ?: return@launch
                            r.edit(r.page) { it.extract(sorted, f) }
                            r.app.message("Páginas salvas em ${f.path}")
                        }
                    }
                }
                Thumbs(r, Modifier.fillMaxWidth().height(420.dp), picked, onLong = { p -> picked = if (p in picked && picked.size > 1) picked - p else picked + p }) { p ->
                    picked = if (multi) (if (p in picked && picked.size > 1) picked - p else picked + p) else setOf(p)
                }
            }
        },
    )
}

/** Ctrl ou Shift pressionado no desktop: escolhe várias miniaturas. */
var multi by mutableStateOf(false)
