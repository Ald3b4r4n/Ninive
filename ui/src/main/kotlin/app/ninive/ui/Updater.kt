package app.ninive.ui

import app.ninive.core.ReleaseAsset
import app.ninive.core.ReleaseClient
import app.ninive.core.ReleaseInfo
import app.ninive.core.SemVer
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val GITHUB_REPO = "Ald3b4r4n/Ninive"

/**
 * Updater pelo GitHub Releases: consulta a última release, baixa o pacote da plataforma,
 * confere SHA-256 (e, no Android, pacote e assinatura) e abre o instalador.
 */
class Updater(private val platform: Platform, private val scope: CoroutineScope) {

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val latest: String) : State
        data class Available(val release: ReleaseInfo, val asset: ReleaseAsset?) : State
        data class Downloading(val release: ReleaseInfo, val progress: Float?) : State
        data class Ready(val release: ReleaseInfo, val file: File) : State
        data class Failed(val message: String, val release: ReleaseInfo? = null) : State
    }

    private val client = ReleaseClient(GITHUB_REPO, "Ninive/${platform.appVersion} (${if (platform.isDesktop) "desktop" else "android"})")
    private var job: Job? = null
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    val currentVersion: String get() = platform.appVersion
    val repoUrl: String get() = "https://github.com/$GITHUB_REPO"

    fun check(silent: Boolean = false) {
        val s = _state.value
        if (s is State.Checking || s is State.Downloading || s is State.Ready) return
        job = scope.launch {
            if (!silent) _state.value = State.Checking
            val result = withContext(Dispatchers.IO) { runCatching { client.latest() } }
            val release = result.getOrNull()
            val current = SemVer.parse(currentVersion)
            _state.value = when {
                release == null -> if (silent) State.Idle else State.Failed(
                    if (result.isFailure) "Sem conexão com o GitHub" else "Nenhuma release publicada ainda",
                )
                current != null && release.version > current -> State.Available(release, platform.pickUpdateAsset(release))
                else -> if (silent) State.Idle else State.UpToDate(release.version.toString())
            }
        }
    }

    fun download(release: ReleaseInfo) {
        val asset = platform.pickUpdateAsset(release) ?: run {
            _state.value = State.Failed("A release não tem pacote para este sistema", release)
            return
        }
        job?.cancel()
        job = scope.launch {
            _state.value = State.Downloading(release, null)
            try {
                val file = withContext(Dispatchers.IO) {
                    cleanup()
                    val target = File(platform.updateDir, asset.name)
                    val ctx = coroutineContext
                    client.download(asset, target, isCancelled = { !ctx.isActive }) { p ->
                        _state.value = State.Downloading(release, p)
                    }
                    client.verifySha256(release, asset, target)
                    platform.verifyUpdate(target)
                    target
                }
                _state.value = State.Ready(release, file)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = State.Failed(e.message ?: "Falha no download", release)
            }
        }
    }

    fun cancel() {
        job?.cancel()
        cleanup()
        _state.value = State.Idle
    }

    fun install(file: File) {
        runCatching { platform.installUpdate(file) }.onFailure {
            _state.value = State.Failed(it.message ?: "Não foi possível abrir o instalador")
        }
    }

    fun canInstall(): Boolean = platform.canInstallUpdates()

    fun requestInstallPermission() = platform.requestInstallPermission()

    fun cleanup() {
        runCatching { platform.updateDir.listFiles()?.forEach { it.delete() } }
    }
}
