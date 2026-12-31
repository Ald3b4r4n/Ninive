package app.ninive.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import app.ninive.core.PagePixels
import app.ninive.core.ReleaseAsset
import app.ninive.core.ReleaseInfo
import app.ninive.core.comic.HeuristicPageLayoutDetector
import app.ninive.core.comic.PageLayoutDetector
import java.io.File

/** Recursos que dependem do sistema (arquivos, pastas, área de transferência, atualização). */
interface Platform {
    val appVersion: String
    val isDesktop: Boolean

    suspend fun pickFiles(title: String, extensions: List<String>, multiple: Boolean): List<File>
    suspend fun pickFolder(): String?

    /** Onde gravar um arquivo novo. No Android, uma pasta visível, sem perguntar. */
    suspend fun pickSave(title: String, suggested: String): File?
    fun browse(app: AppState, url: String)
    fun reveal(file: File)
    fun copyText(text: String)
    fun share(file: File) {}
    val canShare: Boolean get() = false
    fun keepScreenOn(on: Boolean) {}
    var fullscreen: Boolean

    fun bitmap(pixels: PagePixels): ImageBitmap
    fun decode(data: ByteArray): ImageBitmap?

    /** Detector offline de quadros e balões para quadrinhos (ONNX Runtime com fallback heurístico). */
    val comicLayoutDetector: PageLayoutDetector get() = HeuristicPageLayoutDetector()

    /** Leitura em voz alta opcional quando um balão traz texto OCR. */
    val canSpeak: Boolean get() = false
    fun speakText(text: String) {}
    fun stopSpeaking() {}

    /** Erro que fechou o app na última vez (lido uma única vez), ou null. */
    fun takeCrashReport(): String? = null

    /** Imagem empacotada com o app (ex.: foto da tela Sobre). */
    fun imageResource(name: String): ImageBitmap?

    // ---- Atualização automática pelo GitHub Releases

    /** Pasta temporária dos downloads de atualização. */
    val updateDir: File

    /** Pacote desta plataforma na release, ou null quando a atualização é manual (ex.: versão portátil). */
    fun pickUpdateAsset(release: ReleaseInfo): ReleaseAsset?

    /** Conferências extras do arquivo baixado (pacote, assinatura). Lança exceção se inválido. */
    fun verifyUpdate(file: File) {}
    fun canInstallUpdates(): Boolean = true
    fun requestInstallPermission() {}

    /** Abre o instalador. No desktop o app se encerra para o instalador substituir os arquivos. */
    fun installUpdate(file: File)

    /** Aviso fixo no topo da biblioteca (ex.: permissão de arquivos no Android). */
    @Composable
    fun Notice(app: AppState) {}

    /** Itens extras na tela de ajustes. */
    @Composable
    fun ExtraSettings(app: AppState) {}
}
