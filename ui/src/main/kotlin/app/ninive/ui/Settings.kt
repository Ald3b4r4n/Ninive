package app.ninive.ui

import app.ninive.core.Category
import app.ninive.core.PageTint
import app.ninive.core.TextFont
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class ThemeMode(val label: String) { SYSTEM("Do sistema"), LIGHT("Claro"), DARK("Escuro") }
enum class ViewMode(val label: String, val what: String) {
    SINGLE("Uma página", "Mostra uma página por vez. Passe com as setas, a roda do mouse ou deslizando."),
    DOUBLE("Duas páginas", "Mostra duas páginas lado a lado, como um livro ou revista aberta. Melhor em telas largas."),
    SCROLL("Rolagem contínua", "Todas as páginas em uma tira vertical. Ideal para documentos e webtoons."),
}

enum class Sort(val label: String) { RECENT("Mais recentes"), TITLE("Título"), AUTHOR("Autor"), PROGRESS("Em andamento") }

enum class ComicFocusMode(val label: String, val what: String) {
    GUIDED("Quadros", "Toque em um quadrinho para ampliar em foco; toque no balão para destacar a fala."),
    BALLOON("Lupa de balões", "Na página inteira, toque direto sobre um balão de fala para ampliá-lo."),
    OFF("Desligado", "Mostra sempre a página inteira sem foco automático em quadros ou balões."),
}

@Serializable
data class Stroke(val points: List<Float>)

@Serializable
data class Settings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val explain: Boolean = true,
    val sort: Sort = Sort.RECENT,
    val groupSeries: Boolean = true,
    val coverSize: Int = 150,
    val modes: Map<Category, ViewMode> = emptyMap(),
    val comicFocus: ComicFocusMode = ComicFocusMode.GUIDED,
    val tint: PageTint = PageTint.NONE,
    val textSize: Float = 18f,
    val margin: Float = 1f,
    val lineHeight: Float = 1.4f,
    val font: TextFont = TextFont.BOOK,
    val justify: Boolean = true,
    val publisherStyles: Boolean = true,
    val keepScreenOn: Boolean = true,
    val checkUpdates: Boolean = true,
    /** Assinatura desenhada, em coordenadas de 0 a 1 pela largura. */
    val signature: List<Stroke> = emptyList(),
    val penColor: Int = 0x1F4E9E,
    val markColor: Int = 0xF5C76B,
    val penWidth: Float = 2f,
    val textPt: Float = 14f,
    val window: List<Int> = emptyList(),
    val maximized: Boolean = false,
) {
    fun mode(c: Category) = modes[c] ?: if (c == Category.DOCUMENTS) ViewMode.SCROLL else ViewMode.SINGLE
}

class SettingsStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val _flow = MutableStateFlow(runCatching { json.decodeFromString<Settings>(file.readText()) }.getOrDefault(Settings()))
    val flow: StateFlow<Settings> = _flow.asStateFlow()
    val now get() = _flow.value

    fun update(change: (Settings) -> Settings) {
        val next = change(_flow.value)
        if (next == _flow.value) return
        _flow.value = next
        runCatching {
            file.parentFile.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(next))
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
