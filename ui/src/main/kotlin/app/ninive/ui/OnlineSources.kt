package app.ninive.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

val adDomains = listOf(
    "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com",
    "adservice.google.com", "adnxs.com", "adform.net", "adsrvr.org", "amazon-adsystem.com",
    "taboola.com", "outbrain.com", "criteo.com", "criteo.net", "pubmatic.com", "rubiconproject.com",
    "popads.net", "popcash.net", "propellerads.com", "adsterra.com", "exoclick.com", "onclicka.com",
    "trafficjunky.net", "adroll.com", "openx.net", "mgid.com", "monetag.com", "adskeeper.com"
)

private val sources = linkedMapOf(
    "Nozomanu Fushi" to "https://nozomanu-fushi.online/",
    "Comix" to "https://comix.li/",
    "SóQuadrinhos · Marvel Comics" to "https://site.soquadrinhos.com/marvel-comics/",
    "Internet Archive · Almanaque da Mônica 003 A" to
        "https://archive.org/details/cebolinha-068/Almanaque%20da%20Monica%20003%20A/",
    "Abrir PDF do almanaque" to "https://archive.org/download/cebolinha-068/Almanaque%20da%20Monica%20003%20A.pdf"
)

@Composable
fun OnlineSources(app: AppState, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text("Fontes online") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Bloqueador de anúncios ativo. Use os links de download disponíveis em cada site para adicionar arquivos à biblioteca.")
            sources.forEach { (name, url) ->
                TextButton(onClick = { close(); app.platform.browse(app, url) }) { Text(name) }
            }
        }
    }, confirmButton = { TextButton(onClick = close) { Text("Fechar") } })
}
