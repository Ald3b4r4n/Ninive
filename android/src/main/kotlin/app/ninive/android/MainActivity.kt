package app.ninive.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.ninive.core.CrashLog
import app.ninive.core.Format
import app.ninive.core.PagePixels
import app.ninive.core.ReleaseAsset
import app.ninive.core.ReleaseInfo
import app.ninive.core.comic.PageLayoutDetector
import app.ninive.ui.AppState
import app.ninive.ui.NiniveApp
import app.ninive.ui.Platform
import app.ninive.ui.NiniveTheme
import app.ninive.ui.Section
import app.ninive.ui.ThemeMode
import androidx.compose.runtime.collectAsState
import app.ninive.ui.pal
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var appState: AppState? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null
    private var files: CompletableDeferred<List<Uri>>? = null
    private val allFilesState = mutableStateOf(true)
    private val picking = mutableStateOf<CompletableDeferred<String?>?>(null)

    private val openOne: ActivityResultLauncher<Array<String>> = registerForActivityResult(ActivityResultContracts.OpenDocument()) { files?.complete(listOfNotNull(it)) }
    private val openMany: ActivityResultLauncher<Array<String>> = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files?.complete(it) }

    private val platform = object : Platform {
        override val appVersion: String = BuildConfig.VERSION_NAME
        override val isDesktop = false
        private val full = mutableStateOf(false)
        override var fullscreen: Boolean
            get() = full.value
            set(v) {
                full.value = v
                val c = WindowCompat.getInsetsController(window, window.decorView)
                c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (v) c.hide(WindowInsetsCompat.Type.systemBars()) else c.show(WindowInsetsCompat.Type.systemBars())
            }

        override suspend fun pickFiles(title: String, extensions: List<String>, multiple: Boolean): List<File> {
            val wait = CompletableDeferred<List<Uri>>()
            files = wait
            // O seletor do Android não filtra por extensão: os tipos ficam abertos e a extensão é conferida depois.
            val types = arrayOf("*/*")
            if (multiple) openMany.launch(types) else openOne.launch(types)
            val uris = wait.await()
            return withContext(Dispatchers.IO) { uris.mapNotNull { localFile(it) } }
        }

        override suspend fun pickFolder(): String? {
            // Sem o acesso a todos os arquivos não dá para listar as pastas: pede primeiro.
            if (!canReadAnywhere()) {
                appState?.message("Permita o acesso a todos os arquivos e toque de novo em Adicionar pasta")
                requestAllFiles()
                return null
            }
            val wait = CompletableDeferred<String?>()
            picking.value = wait
            return try { wait.await() } finally { picking.value = null }
        }

        override suspend fun pickSave(title: String, suggested: String): File? = withContext(Dispatchers.IO) {
            val dir = if (canReadAnywhere()) File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Nínive")
            else File(getExternalFilesDir(null), "Salvos")
            dir.mkdirs()
            var f = File(dir, suggested)
            var n = 2
            while (f.exists()) f = File(dir, suggested.substringBeforeLast('.') + " ($n)." + suggested.substringAfterLast('.')).also { n++ }
            f
        }

        override fun reveal(file: File) = share(file)

        override val canShare = true

        override fun share(file: File) {
            runCatching {
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file)
                val type = contentResolver.getType(uri) ?: "application/octet-stream"
                startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        file.name,
                    ),
                )
            }.onFailure { appState?.message("Não foi possível compartilhar o arquivo") }
        }

        override fun copyText(text: String) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Nínive", text))
        }

        override fun keepScreenOn(on: Boolean) {
            if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        override fun bitmap(pixels: PagePixels): ImageBitmap =
            Bitmap.createBitmap(pixels.argb, pixels.width, pixels.height, Bitmap.Config.ARGB_8888).asImageBitmap()

        override fun decode(data: ByteArray): ImageBitmap? = runCatching { BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap() }.getOrNull()

        override val comicLayoutDetector: PageLayoutDetector
            get() = (application as NiniveApplication).comicLayoutDetector

        override val canSpeak: Boolean = true

        override fun speakText(text: String) {
            if (text.isBlank()) return
            val existing = tts
            if (existing != null && ttsReady) {
                existing.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ninive-balloon")
                return
            }
            pendingSpeech = text
            if (existing == null) {
                tts = TextToSpeech(this@MainActivity) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true
                        tts?.language = java.util.Locale.forLanguageTag("pt-BR")
                        pendingSpeech?.let {
                            pendingSpeech = null
                            tts?.speak(it, TextToSpeech.QUEUE_FLUSH, null, "ninive-balloon")
                        }
                    }
                }
            }
        }

        override fun stopSpeaking() {
            pendingSpeech = null
            runCatching { tts?.stop() }
        }

        override fun takeCrashReport(): String? = CrashLog.take((application as NiniveApplication).crashFile) ?: nativeCrashReport()

        override fun imageResource(name: String): ImageBitmap? = runCatching {
            assets.open(name).use { BitmapFactory.decodeStream(it).asImageBitmap() }
        }.getOrNull()

        override fun browse(app: AppState, url: String) = showOnline(app, url)
        override val updateDir: File get() = File(cacheDir, "updates").apply { mkdirs() }

        override fun pickUpdateAsset(release: ReleaseInfo): ReleaseAsset? = release.asset { it.endsWith(".apk") }

        override fun verifyUpdate(file: File) = verifyApk(file)

        override fun canInstallUpdates(): Boolean = packageManager.canRequestPackageInstalls()

        override fun requestInstallPermission() {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
        }

        override fun installUpdate(file: File) {
            val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file)
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }

        @Composable
        override fun Notice(app: AppState) {
            if (allFilesState.value) return
            Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), shape = RoundedCornerShape(16.dp), color = pal.accentSoft) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Acesso aos arquivos", style = MaterialTheme.typography.titleSmall, color = pal.ink)
                    Text(
                        "Para mostrar os livros e quadrinhos das suas pastas (Download, Documentos, cartão), o Nínive precisa poder ler os arquivos do aparelho. Nada sai do celular.",
                        style = MaterialTheme.typography.bodySmall, color = pal.soft,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { requestAllFiles() }) { Text("Permitir") }
                        TextButton(onClick = { allFilesState.value = true }) { Text("Agora não") }
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val application = application as NiniveApplication
        allFilesState.value = canReadAnywhere()
        setContent {
            val scope = rememberCoroutineScope()
            val app = remember { AppState(platform, application.engine, application.library, application.settings, scope).also { appState = it } }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                val ok = canReadAnywhere()
                if (ok && !allFilesState.value) application.library.rescan()
                if (ok) allFilesState.value = true
            }
            var started by remember { mutableStateOf(false) }
            if (!started) {
                started = true
                app.start()
                handle(intent)
            }
            BackHandler(enabled = app.reader != null || app.writer != null || app.dialog != null || app.series != null || app.section != Section.HOME) {
                app.onBack()
            }
            NiniveApp(app)
            picking.value?.let { wait ->
                val theme = app.settings.flow.collectAsState().value.theme
                val dark = when (theme) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
                NiniveTheme(dark) { FolderPicker { wait.complete(it) } } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onDestroy() {
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
        if (isFinishing) appState?.dispose()
        super.onDestroy()
    }

    /** Arquivo aberto de outro app (gerenciador de arquivos, Telegram, navegador). */
    private fun handle(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        } ?: return
        intent?.action = null
        Thread {
            val f = localFile(uri) ?: return@Thread runOnUiThread { appState?.message("Este arquivo não pôde ser aberto") }
            runOnUiThread { appState?.openFiles(listOf(f)) }
        }.start()
    }

    /** Caminho real quando dá para ler direto; senão, uma cópia guardada pelo app. */
    private fun localFile(uri: Uri): File? {
        direct(uri)?.let { if (it.canRead()) return it }
        val name = displayName(uri) ?: return null
        if (Format.ofName(name) == null) {
            runOnUiThread { appState?.message("O Nínive não abre arquivos .${name.substringAfterLast('.', "?")}") }
            return null
        }
        val dir = File(getExternalFilesDir(null) ?: filesDir, "Importados").apply { mkdirs() }
        val target = File(dir, name.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
        return runCatching {
            contentResolver.openInputStream(uri)!!.use { input ->
                if (!target.exists() || target.length() != (sizeOf(uri) ?: -1L)) target.outputStream().use { input.copyTo(it) }
            }
            target
        }.getOrNull()
    }

    private fun direct(uri: Uri): File? {
        if (uri.scheme == "file") return uri.path?.let(::File)
        if (!canReadAnywhere()) return null
        return runCatching {
            val id = DocumentsContract.getDocumentId(uri)
            when (uri.authority) {
                "com.android.externalstorage.documents" -> {
                    val (volume, rel) = id.split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                    if (volume.equals("primary", true)) File(Environment.getExternalStorageDirectory(), rel) else File("/storage/$volume/$rel")
                }
                "com.android.providers.downloads.documents" -> if (id.startsWith("raw:")) File(id.removePrefix("raw:")) else null
                else -> null
            }
        }.getOrNull()
    }

    private fun displayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    private fun sizeOf(uri: Uri): Long? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    }.getOrNull()

    private fun canReadAnywhere(): Boolean = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else
        checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun requestAllFiles() {
        if (Build.VERSION.SDK_INT >= 30) {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) }
                .onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        } else {
            requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (canReadAnywhere()) {
            allFilesState.value = true
            (application as NiniveApplication).library.rescan()
        }
    }

    private fun nativeCrashReport(): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        return runCatching {
            val am = getSystemService(android.app.ActivityManager::class.java)
            val last = am.getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull() ?: return null
            val prefs = getSharedPreferences("crash", MODE_PRIVATE)
            if (last.timestamp <= prefs.getLong("seen", 0L)) return null
            prefs.edit().putLong("seen", last.timestamp).apply()
            val reason = when (last.reason) {
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "Falha no código nativo (leitura de um arquivo)"
                android.app.ApplicationExitInfo.REASON_CRASH -> "Erro não tratado"
                android.app.ApplicationExitInfo.REASON_ANR -> "O app parou de responder"
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "Fechado por falta de memória"
                else -> return null
            }
            buildString {
                appendLine("Nínive ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine(reason)
                last.description?.let { appendLine(it) }
                runCatching { last.traceInputStream?.bufferedReader()?.use { r -> r.readText().take(12_000) } }.getOrNull()?.let { append(it) }
            }
        }.getOrNull()
    }

    private fun verifyApk(apk: File) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0
        val archive = packageManager.getPackageArchiveInfo(apk.path, flags)
            ?: run { apk.delete(); throw IOException("O arquivo baixado não é um APK válido") }
        if (archive.packageName != packageName) {
            apk.delete()
            throw IOException("O APK é de outro aplicativo")
        }
        val a = signatures(archive)
        val b = signatures(packageManager.getPackageInfo(packageName, flags))
        if (a.isNotEmpty() && b.isNotEmpty() && a != b) {
            apk.delete()
            throw IOException("Assinatura diferente da instalada: atualização recusada")
        }
    }

    private fun signatures(info: PackageInfo): Set<String> {
        if (Build.VERSION.SDK_INT < 28) return emptySet()
        val signing = info.signingInfo ?: return emptySet()
        val sigs = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
        return sigs.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }

    /** content://…/tree/primary:Download/HQs -> /storage/emulated/0/Download/HQs */
    private fun treeUriToPath(uri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        val (volume, rel) = docId.split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        return if (volume.equals("primary", true)) File(Environment.getExternalStorageDirectory(), rel).absolutePath else "/storage/$volume/$rel"
    }
}
