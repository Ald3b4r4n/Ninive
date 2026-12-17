package app.ninive.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallDesktop
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private const val SITE = "https://antoniorafael.com.br"
private const val GITHUB = "https://github.com/Ald3b4r4n"
private const val LINKEDIN = "https://www.linkedin.com/in/antonio-rafael-souza-cruz-de-noronha-249539111/"
private val Gold = Color(0xFFF5C76B)

/** Tela "Sobre": o desenvolvedor, links do projeto e o cartão de atualização. */
@Composable
fun AboutScreen(state: AppState, modifier: Modifier = Modifier) {
    val uri = LocalUriHandler.current
    fun open(url: String) = runCatching { uri.openUri(url) }
    val photo = remember { state.platform.imageResource("about_photo.jpg") }

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(rememberScrollState()),
        ) {
            // Cabeçalho com gradiente da marca e foto
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFF2A5DB0), Color(0xFF1F4E9E), Color(0xFF14315F)))),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 40.dp, bottom = 28.dp, start = 24.dp, end = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val photoModifier = Modifier.size(112.dp).clip(CircleShape).border(3.dp, Gold, CircleShape)
                    if (photo != null) {
                        Image(photo, contentDescription = "Antônio Rafael", contentScale = ContentScale.Crop, modifier = photoModifier)
                    } else {
                        Box(photoModifier.background(Color.White.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Person, null, Modifier.size(56.dp), tint = Color.White)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("Antônio Rafael", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                    Text("Desenvolvedor Android e Desktop", style = MaterialTheme.typography.titleMedium, color = Gold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "CEO — A&R Software Development",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.8f),
                    )
                }
            }

            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                UpdateCard(state.updater)

                Text(
                    "Projeto e desenvolvo aplicativos Android, nativos em Kotlin e multiplataforma em Flutter, " +
                        "e softwares para desktop em C++, C# e Python. Arquitetura sólida, desempenho e qualidade, " +
                        "do protótipo à entrega.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    "Engenheiro de Software, policial militar, casado e pai. Fundei a A&R Software Development " +
                        "para construir produtos digitais que resolvem problemas reais do dia a dia.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                StackCard(
                    Icons.Rounded.PhoneAndroid, "Android", "Apps nativos e multiplataforma, offline-first.",
                    listOf("Kotlin", "Jetpack Compose", "Flutter", "Dart", "Room"), pal.accent,
                )
                StackCard(
                    Icons.Rounded.Computer, "Desktop", "Software para Windows, do utilitário ao runtime nativo.",
                    listOf("C++", "C#", "Python", "Kotlin", "Compose Multiplatform", "CMake"), pal.accent,
                )

                Text("Links", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
                LinkRow(Icons.Rounded.Language, "Site e portfólio", "antoniorafael.com.br") { open(SITE) }
                LinkRow(Icons.Rounded.Code, "Repositório do Nínive", state.updater.repoUrl.removePrefix("https://")) { open(state.updater.repoUrl) }
                LinkRow(Icons.Rounded.Code, "GitHub", "github.com/Ald3b4r4n") { open(GITHUB) }
                LinkRow(Icons.Rounded.Work, "LinkedIn", "Antônio Rafael Souza Cruz de Noronha") { open(LINKEDIN) }

                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    NiniveLogo(36.dp)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Nínive ${state.platform.appVersion}", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Kotlin + Compose · MuPDF, DjVuLibre e Ghostscript · licença AGPL-3.0",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    "Feito no Brasil por Antônio Rafael",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StackCard(icon: ImageVector, title: String, lead: String, tech: List<String>, accent: Color) {
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(accent.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, null, tint = accent) }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(lead, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tech.forEach {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(accent.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LinkRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Panel(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(18.dp))
        }
    }
}

/** Cartão do updater: verificar, baixar com progresso e instalar a release do GitHub. */
@Composable
fun UpdateCard(updater: Updater, modifier: Modifier = Modifier, compact: Boolean = false) {
    val state by updater.state.collectAsState()
    val uri = LocalUriHandler.current
    val highlight = state is Updater.State.Available || state is Updater.State.Downloading || state is Updater.State.Ready
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (highlight) MaterialTheme.colorScheme.primaryContainer else pal.card)
            .border(1.dp, if (highlight) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f) else pal.line, RoundedCornerShape(14.dp))
            .animateContentSize(),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (val s = state) {
                Updater.State.Idle -> {
                    Header(Icons.Rounded.SystemUpdate, "Versão ${updater.currentVersion}", "Atualizações pelo GitHub Releases")
                    Button(onClick = { updater.check() }) { Text("Verificar atualização") }
                }
                Updater.State.Checking -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(14.dp))
                        Text("Consultando o GitHub…")
                    }
                }
                is Updater.State.UpToDate -> {
                    Header(Icons.Rounded.CheckCircle, "Você está na versão mais recente", "Instalada: ${updater.currentVersion} · Última: ${s.latest}")
                    OutlinedButton(onClick = { updater.check() }) { Text("Verificar de novo") }
                }
                is Updater.State.Available -> {
                    val size = s.asset?.size?.takeIf { it > 0 }?.let { " · ${bytes(it)}" } ?: ""
                    Header(Icons.Rounded.NewReleases, "Nova versão ${s.release.version}", "Instalada: ${updater.currentVersion}$size")
                    if (!compact && s.release.notes.isNotBlank()) {
                        Text(
                            s.release.notes.lines().filterNot { it.startsWith("|") || it.startsWith("---") }.joinToString("\n").trim(),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (s.asset != null) {
                            Button(onClick = { updater.download(s.release) }) {
                                Icon(Icons.Rounded.CloudDownload, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Baixar e instalar")
                            }
                        }
                        TextButton(onClick = { runCatching { uri.openUri(s.release.pageUrl) } }) { Text("Ver no GitHub") }
                    }
                }
                is Updater.State.Downloading -> {
                    Header(
                        Icons.Rounded.CloudDownload,
                        "Baixando ${s.release.version}…",
                        s.progress?.let { "${(it * 100).toInt()}%" } ?: "Iniciando…",
                    )
                    if (s.progress == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { updater.cancel() }) { Text("Cancelar") }
                }
                is Updater.State.Ready -> {
                    val desktop = s.file.name.endsWith(".exe", true) || s.file.name.endsWith(".msi", true)
                    Header(
                        if (desktop) Icons.Rounded.InstallDesktop else Icons.Rounded.InstallMobile,
                        "Pronto para instalar ${s.release.version}",
                        if (desktop) "O Nínive fecha e o instalador assume; sua biblioteca continua igual" else "APK verificado (assinatura e integridade)",
                    )
                    if (!updater.canInstall()) {
                        Text("Permita que o Nínive instale apps para concluir a atualização.", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { updater.requestInstallPermission() }) { Text("Permitir") }
                            OutlinedButton(onClick = { updater.install(s.file) }) { Text("Instalar") }
                        }
                    } else {
                        Button(onClick = { updater.install(s.file) }) {
                            Icon(if (desktop) Icons.Rounded.InstallDesktop else Icons.Rounded.InstallMobile, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Instalar agora")
                        }
                    }
                }
                is Updater.State.Failed -> {
                    Header(Icons.Rounded.ErrorOutline, "Não foi possível atualizar", s.message)
                    Button(onClick = { s.release?.let { updater.download(it) } ?: updater.check() }) { Text("Tentar de novo") }
                }
            }
        }
    }
}

@Composable
private fun Header(icon: ImageVector, title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
