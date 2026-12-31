package app.ninive.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

private val sources = linkedMapOf(
    "Nozomanu Fushi" to "https://nozomanu-fushi.online/",
    "MANGA MILLION · Shueisha" to "https://mangamillion.shueisha.co.jp/pt-BR",
    "Comikey Brasil" to "https://br.comikey.com/",
    "Manhwa18 · 18+" to "https://manhwa18.cc/",
    "Comix" to "https://comix.li/",
    "SóQuadrinhos · Marvel Comics" to "https://site.soquadrinhos.com/marvel-comics/",
    "Internet Archive Monica" to
        "https://archive.org/details/cebolinha-068/Almanaque%20da%20Monica%20003%20A/",
)

@Composable
fun OnlineSources(app: AppState, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text("Fontes online") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Use o menu ☰ para ver capítulos e retomar a leitura. Bloqueador de anúncios ativo.")
            sources.forEach { (name, url) ->
                TextButton(onClick = { close(); app.platform.browse(app, url) }) { Text(name) }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Fechar") } })
}
