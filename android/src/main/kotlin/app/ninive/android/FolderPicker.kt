package app.ninive.android

import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ninive.core.Format
import app.ninive.ui.pal
import java.io.File

/** Raízes de armazenamento: memória interna e cartões/pendrives montados em /storage. */
fun storageRoots(): List<Pair<String, File>> {
    val internal = Environment.getExternalStorageDirectory()
    val others = File("/storage").listFiles().orEmpty()
        .filter { it.isDirectory && it.name != "emulated" && it.name != "self" && it.canRead() }
        .map { "Cartão ${it.name}" to it }
    return listOf("Memória interna" to internal) + others
}

/**
 * Navegador de pastas do próprio Nínive. O seletor do Android recusa a raiz de Download e outras pastas;
 * com o acesso a todos os arquivos permitido, qualquer pasta pode ser escolhida.
 */
@Composable
fun FolderPicker(done: (String?) -> Unit) {
    val roots = remember { storageRoots() }
    var dir by remember { mutableStateOf<File?>(null) }
    BackHandler { dir = dir?.let { d -> if (roots.any { it.second == d }) null else d.parentFile } ?: run { done(null); null } }
    Column(Modifier.fillMaxSize().background(pal.page).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ dir = dir?.let { d -> if (roots.any { it.second == d }) null else d.parentFile } ?: run { done(null); null } }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Voltar", tint = pal.ink)
            }
            Text("Escolher pasta", style = MaterialTheme.typography.titleLarge, color = pal.ink, modifier = Modifier.weight(1f))
            TextButton({ done(null) }) { Text("Cancelar") }
        }
        val current = dir
        val root = roots.firstOrNull { current != null && current.path.startsWith(it.second.path) }
        Text(
            if (current == null) "Onde estão seus livros e quadrinhos?"
            else (root?.first ?: "") + current.path.removePrefix(root?.second?.path ?: "").replace("/", "  ›  "),
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodyMedium, color = pal.soft, maxLines = 1,
        )
        HorizontalDivider(color = pal.line, modifier = Modifier.padding(top = 8.dp))
        val entries: List<Triple<String, File, Boolean>> = remember(current) {
            if (current == null) roots.mapIndexed { i, (name, f) -> Triple(name, f, i > 0) }
            else current.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }).map { Triple(it.name, it, false) }
        }
        val count = remember(current) {
            current?.listFiles().orEmpty().count { it.isFile && Format.ofName(it.name) != null }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (current != null && entries.isEmpty()) item {
                Text("Nenhuma subpasta aqui.", Modifier.padding(20.dp), color = pal.soft)
            }
            items(entries, key = { it.second.path }) { (name, f, card) ->
                Row(
                    Modifier.fillMaxWidth().clickable { dir = f }.padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    val icon = when {
                        current != null -> Icons.Rounded.Folder
                        card -> Icons.Rounded.SdCard
                        else -> Icons.Rounded.PhoneAndroid
                    }
                    Icon(icon, null, tint = pal.accent, modifier = Modifier.size(26.dp))
                    Text(name, Modifier.weight(1f), color = pal.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    Icon(Icons.Rounded.ChevronRight, null, tint = pal.soft)
                }
            }
        }
        if (current != null) {
            Box(Modifier.fillMaxWidth().background(pal.card).padding(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (count > 0) "$count ${if (count == 1) "arquivo legível" else "arquivos legíveis"} nesta pasta, fora as subpastas"
                        else "O Nínive procura também em todas as subpastas",
                        style = MaterialTheme.typography.bodySmall, color = pal.soft,
                    )
                    Button({ done(current.absolutePath) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                        Text("Usar esta pasta: ${current.name.ifEmpty { root?.first ?: "" }}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
