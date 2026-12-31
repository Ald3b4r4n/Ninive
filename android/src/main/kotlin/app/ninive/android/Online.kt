package app.ninive.android

import android.app.AlertDialog
import android.app.Dialog
import android.app.DownloadManager
import android.net.Uri
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.*
import android.widget.*
import app.ninive.ui.AppState
import app.ninive.core.blockOnlineHost
import app.ninive.core.isComix
import kotlinx.coroutines.*
import java.io.File

@Suppress("SetJavaScriptEnabled")
fun MainActivity.showOnline(app: AppState, url: String) {
    val comix = isComix(Uri.parse(url).host.orEmpty())
    fun blocked(uri: Uri, navigation: Boolean = false, script: Boolean = false) =
        uri.scheme != "https" || blockOnlineHost(uri.host.orEmpty(), comix, navigation, script)

    val dialog = Dialog(this, android.R.style.Theme_Material_Light_NoActionBar)
    val web = WebView(this)
    val address = TextView(this).apply { maxLines = 2 }
    val bar = LinearLayout(this)
    fun back() { if (web.canGoBack()) web.goBack() else dialog.dismiss() }
    fun button(label: String, action: () -> Unit) {
        bar.addView(Button(this).apply { text = label; setOnClickListener { action() } })
    }
    button("Voltar") { back() }
    button("Atualizar") { web.reload() }
    button("Fechar") { dialog.dismiss() }
    dialog.setContentView(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        fitsSystemWindows = true
        addView(bar)
        addView(address)
        addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    })
    dialog.setOnDismissListener { web.destroy() }
    dialog.setOnKeyListener { _, key, event ->
        if (key != android.view.KeyEvent.KEYCODE_BACK) false else {
            if (event.action == android.view.KeyEvent.ACTION_UP) back()
            true
        }
    }
    web.settings.apply {
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
        useWideViewPort = true
        loadWithOverviewMode = true
        allowFileAccess = false
        allowContentAccess = false
        javaScriptEnabled = true
        domStorageEnabled = true
        javaScriptCanOpenWindowsAutomatically = false
    }
    web.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = blocked(request.url, navigation = request.isForMainFrame)
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            if (blocked(request.url, request.isForMainFrame,
                    request.requestHeaders["Sec-Fetch-Dest"] == "script" ||
                        request.url.lastPathSegment.orEmpty().endsWith(".js", true)))
                WebResourceResponse("text/plain", "UTF-8", byteArrayOf().inputStream()) else null
        override fun onPageFinished(view: WebView, url: String) {
            view.evaluateJavascript("""
                (() => {
                    const meta = document.querySelector("meta[name=viewport]");
                    if (!meta) return;
                    const options = meta.content.split(/[,;]/).filter(v =>
                        !/^\s*(user-scalable|maximum-scale|minimum-scale)\s*=/i.test(v));
                    meta.content = [...options, "user-scalable=yes", "maximum-scale=10"].join(",");
                })()
            """.trimIndent(), null)
        }
        override fun onPageStarted(view: WebView, url: String, icon: android.graphics.Bitmap?) {
            address.text = Uri.parse(url).host
        }
    }
    web.setDownloadListener { link, agent, disposition, mime, _ ->
        val uri = Uri.parse(link)
        val name = URLUtil.guessFileName(link, disposition, mime).replace(Regex("[^\\p{L}\\p{N} ._()-]"), "_")
        if (blocked(uri) || name.substringAfterLast('.').lowercase() !in
            setOf("pdf","epub","cbz","cbr","cb7","cbt","mobi","djvu")) {
            Toast.makeText(this, "Link ou formato de download não suportado", Toast.LENGTH_LONG).show()
        } else {
            AlertDialog.Builder(this).setMessage("Baixar $name de ${uri.host}?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Baixar") { _, _ ->
                    app.scope.launch {
                        try {
                            val file = withContext(Dispatchers.IO) {
                                val manager = getSystemService(DownloadManager::class.java)
                                val path = "${System.currentTimeMillis()}/$name"
                                val target = File(checkNotNull(getExternalFilesDir("Online")), path)
                                target.parentFile?.mkdirs()
                                val request = DownloadManager.Request(uri).setTitle(name)
                                    .setDestinationInExternalFilesDir(this@showOnline, "Online", path)
                                    .addRequestHeader("User-Agent", agent)
                                val id = manager.enqueue(request)
                                val query = DownloadManager.Query().setFilterById(id)
                                do {
                                    delay(750)
                                    val status = manager.query(query).use {
                                        check(it.moveToFirst())
                                        it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                                    }
                                    check(status != DownloadManager.STATUS_FAILED)
                                } while (status != DownloadManager.STATUS_SUCCESSFUL)
                                target
                            }
                            dialog.dismiss()
                            app.openFiles(listOf(file))
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) {
                            Toast.makeText(this@showOnline, "Falha ao baixar $name", Toast.LENGTH_LONG).show()
                        }
                    }
                }.show()
        }
    }
    dialog.show()
    web.loadUrl(url)
}
