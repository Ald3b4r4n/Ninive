package app.ninive.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.ninive.core.Category
import app.ninive.core.LibraryData
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Panel(Modifier.fillMaxWidth()) { Column(Modifier.padding(vertical = 6.dp), content = content) }
    }
}

@Composable
fun SettingRow(title: String, what: String, onClick: (() -> Unit)? = null, control: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 14.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (what.isNotEmpty()) Text(what, style = MaterialTheme.typography.bodySmall, color = pal.soft)
        }
        control()
    }
}

@Composable
fun Toggle(title: String, what: String, on: Boolean, change: (Boolean) -> Unit) = SettingRow(title, what, { change(!on) }) { Switch(on, change) }

@Composable
fun <T> Pick(value: T, options: List<T>, label: (T) -> String, change: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }, shape = RoundedCornerShape(10.dp)) { Text(label(value)) }
        DropdownMenu(open, { open = false }) {
            options.forEach { o -> DropdownMenuItem({ Text(label(o)) }, { open = false; change(o) }, leadingIcon = { RadioButton(o == value, null) }) }
        }
    }
}

@Composable
fun SettingsScreen(app: AppState, s: Settings, data: LibraryData) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            Text("Ajustes", style = MaterialTheme.typography.headlineSmall)
            Group("Pastas da biblioteca") {
                if (data.folders.isEmpty()) Text("Nenhuma pasta. Os arquivos avulsos continuam na biblioteca.", Modifier.padding(horizontal = 18.dp, vertical = 12.dp), color = pal.soft)
                data.folders.forEach { f ->
                    val n = data.books.count { it.path.startsWith(f.trimEnd('/', '\\') + File.separator, ignoreCase = true) }
                    Row(Modifier.padding(start = 18.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Folder, null, tint = pal.accent)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f, style = MaterialTheme.typography.bodyMedium)
                            Text(plural(n, "item", "itens"), style = MaterialTheme.typography.bodySmall, color = pal.soft)
                        }
                        Tool(Icons.Rounded.Close, "Parar de acompanhar", "Tira a pasta e seus itens da biblioteca. Nada é apagado do disco.") { app.library.removeFolder(f) }
                    }
                }
                TextButton({ app.addFolder() }, Modifier.padding(horizontal = 8.dp)) { Icon(Icons.Rounded.CreateNewFolder, null); Spacer(Modifier.width(8.dp)); Text("Adicionar pasta") }
            }
            Group("Aparência") {
                SettingRow("Tema", "Cores do aplicativo") { Pick(s.theme, ThemeMode.entries, { it.label }) { v -> app.settings.update { it.copy(theme = v) } } }
                SettingRow("Tamanho das capas", "") { Slider(s.coverSize.toFloat(), { v -> app.settings.update { it.copy(coverSize = v.toInt()) } }, Modifier.width(180.dp), valueRange = 110f..240f) }
                Toggle("Juntar edições da mesma série", "Cada série vira uma pilha com a capa da primeira edição.", s.groupSeries) { v -> app.settings.update { it.copy(groupSeries = v) } }
                if (app.platform.isDesktop) Toggle("Explicar os botões", "Ao parar o mouse sobre um botão, mostra para que ele serve.", s.explain) { v -> app.settings.update { it.copy(explain = v) } }
            }
            Group("Leitura") {
                Category.entries.forEach { c ->
                    SettingRow(c.label, "Como as páginas aparecem") { Pick(s.mode(c), ViewMode.entries, { it.label }) { v -> app.settings.update { it.copy(modes = it.modes + (c to v)) } } }
                }
                SettingRow("Foco em quadrinhos (CBZ/CBR)", "Ampliar quadros e balões ao tocar nas páginas de HQ.") {
                    Pick(s.comicFocus, ComicFocusMode.entries, { it.label }) { v -> app.settings.update { it.copy(comicFocus = v) } }
                }
                if (!app.platform.isDesktop) Toggle("Manter a tela acesa", "Enquanto um livro estiver aberto.", s.keepScreenOn) { v -> app.settings.update { it.copy(keepScreenOn = v) } }
            }
            app.platform.ExtraSettings(app)
            Group("Espaço e atualizações") {
                var size by remember { mutableStateOf<Long?>(null) }
                LaunchedEffect(Unit) { size = withContext(Dispatchers.IO) { app.engine.cacheSize() } }
                SettingRow("Cópias de leitura", "Livros do Kindle, do Word e outros são convertidos uma vez para abrir rápido. ${size?.let { "Ocupam ${bytes(it)}." } ?: ""}") {
                    OutlinedButton({
                        app.scope.launch {
                            withContext(Dispatchers.IO) { app.engine.clearCache() }
                            size = 0
                            app.message("Cópias apagadas; serão refeitas quando você abrir os livros")
                        }
                    }, enabled = (size ?: 0) > 0, shape = RoundedCornerShape(10.dp)) { Text("Limpar") }
                }
                Toggle("Procurar atualizações ao abrir", "Consulta a página do Nínive no GitHub. Nenhum dado seu é enviado.", s.checkUpdates) { v -> app.settings.update { it.copy(checkUpdates = v) } }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}
