package app.ninive.android

import android.app.AlertDialog
import android.app.Dialog
import android.app.DownloadManager
import android.net.Uri
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.*
import android.widget.*
import app.ninive.ui.AppState
import app.ninive.core.OnlinePolicy
import kotlinx.coroutines.*
import java.io.File

@Suppress("SetJavaScriptEnabled")
fun MainActivity.showOnline(app: AppState, url: String) {
    val policy = OnlinePolicy(requireNotNull(Uri.parse(url).host))
    fun blocked(uri: Uri, navigation: Boolean = false, active: Boolean = false) =
        uri.scheme != "https" || policy.blocked(uri.host.orEmpty(), navigation, active)

    val dialog = Dialog(this, android.R.style.Theme_Material_Light_NoActionBar)
    val web = WebView(this)
    val nozomanu = url == "https://nozomanu-fushi.online/"
    val origin = Uri.parse(url).host
    val reader = assets.open(if (nozomanu) "nozomanu.js" else "online-reader.js").bufferedReader().use { it.readText() }
    var firstOpen = true
    fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    val address = TextView(this).apply {
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        textSize = 14f
        setTextColor(0xff192840.toInt())
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }
    val bar = LinearLayout(this).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        setBackgroundColor(0xfff4f6fa.toInt())
        setPadding(dp(4), dp(4), dp(4), dp(4))
        elevation = dp(2).toFloat()
    }
    fun chapters() {
        if (nozomanu) web.loadUrl(url + "#Chapters_List")
        else if (Uri.parse(web.url.orEmpty()).host == origin) web.evaluateJavascript("window.niniveMenu?.()", null)
        else web.loadUrl(url)
    }
    fun back() {
        if (web.canGoBack()) web.goBack()
        else if (nozomanu && web.url?.contains("/manga/") == true) chapters()
        else dialog.dismiss()
    }
    fun button(symbol: String, label: String, action: () -> Unit) {
        bar.addView(TextView(this).apply {
            text = symbol
            contentDescription = label
            tooltipText = label
            gravity = android.view.Gravity.CENTER
            textSize = 23f
            setTextColor(0xff204c90.toInt())
            val attrs = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless))
            background = attrs.getDrawable(0)
            attrs.recycle()
            isFocusable = true
            setOnClickListener { action() }
        }, dp(48), dp(48))
    }
    button("←", "Voltar") { back() }
    bar.addView(address, LinearLayout.LayoutParams(0, -2, 1f))
    button("☰", "Capítulos e histórico") { chapters() }
    button("↻", "Atualizar") { web.reload() }
    button("×", "Fechar") { dialog.dismiss() }
    dialog.setContentView(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        fitsSystemWindows = true
        addView(bar)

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
    CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
    val adFilter = assets.open("ad-filter.js").bufferedReader().use { it.readText() }
    web.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            blocked(request.url, navigation = request.isForMainFrame, active = true)

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val dest = request.requestHeaders.entries.firstOrNull { it.key.equals("Sec-Fetch-Dest", true) }?.value
            val extension = request.url.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()
            val active = when (dest) {
                "image", "font", "style", "audio", "video" -> false
                null -> extension !in setOf("jpg","jpeg","png","gif","webp","avif","svg","woff","woff2","ttf","css") &&
                    request.requestHeaders["Accept"]?.startsWith("image/") != true
                else -> true
            }
            if (!blocked(request.url, request.isForMainFrame, active)) return null
            return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), byteArrayOf().inputStream())
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            view.evaluateJavascript(adFilter, null)
        }
        override fun onPageFinished(view: WebView, url: String) {
            view.evaluateJavascript(adFilter, null)
            if (Uri.parse(url).host == origin && Uri.parse(url).scheme == "https") {
                view.evaluateJavascript("window.niniveAutoResume = $firstOpen;\n$reader", null)
                firstOpen = false
            }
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
            val uri = Uri.parse(url)
            if (blocked(uri, navigation = true)) {
                view.stopLoading()
                if (view.canGoBack()) view.goBack()
                return
            }
            val number = uri.lastPathSegment?.substringAfterLast("-chapter-", "")
            address.text = when {
                !nozomanu || uri.host != "nozomanu-fushi.online" -> uri.host
                !number.isNullOrBlank() -> "Capítulo $number"
                else -> "Nozomanu Fushi"
            }
        }
    }
    web.setDownloadListener { link, agent, disposition, mime, _ ->
        val uri = Uri.parse(link)
        val name = URLUtil.guessFileName(link, disposition, mime).replace(Regex("[^\\p{L}\\p{N} ._()-]"), "_")
        if (blocked(uri, navigation = true) || name.substringAfterLast('.').lowercase() !in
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
