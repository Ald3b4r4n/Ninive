package app.ninive.core

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Versão MAJOR.MINOR.PATCH, tolerante a prefixo "v" e sufixos como "-debug". */
data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
    override fun compareTo(other: SemVer) = compareValuesBy(this, other, SemVer::major, SemVer::minor, SemVer::patch)
    override fun toString() = "$major.$minor.$patch"

    companion object {
        fun parse(raw: String?): SemVer? {
            val core = raw?.trim()?.removePrefix("v")?.removePrefix("V")?.substringBefore('-')?.substringBefore('+') ?: return null
            val parts = core.split('.').map { it.toIntOrNull() ?: return null }
            if (parts.isEmpty() || parts.size > 3) return null
            return SemVer(parts[0], parts.getOrElse(1) { 0 }, parts.getOrElse(2) { 0 })
        }
    }
}

data class ReleaseAsset(val name: String, val url: String, val size: Long)

data class ReleaseInfo(
    val version: SemVer,
    val tag: String,
    val pageUrl: String,
    val notes: String,
    val assets: List<ReleaseAsset>,
) {
    fun asset(predicate: (String) -> Boolean): ReleaseAsset? = assets.firstOrNull { predicate(it.name.lowercase()) }
}

/**
 * Consulta e baixa releases do GitHub. Sem dependências: usa HttpURLConnection,
 * disponível tanto na JVM do desktop quanto no Android.
 */
class ReleaseClient(private val repo: String, private val userAgent: String) {

    /** Última release publicada, ou null se ainda não houver nenhuma. */
    fun latest(): ReleaseInfo? {
        val conn = open("https://api.github.com/repos/$repo/releases/latest")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (conn.responseCode == 404) return null
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parse(body)
        } finally {
            conn.disconnect()
        }
    }

    /** Baixa [asset] em [target], reportando o progresso (0..1, ou null se desconhecido). */
    fun download(asset: ReleaseAsset, target: File, isCancelled: () -> Boolean, onProgress: (Float?) -> Unit) {
        target.parentFile?.mkdirs()
        val conn = open(asset.url)
        try {
            if (conn.responseCode !in 200..299) throw IOException("Download falhou (HTTP ${conn.responseCode})")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: asset.size
            var done = 0L
            var last = 0L
            conn.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        if (isCancelled()) throw InterruptedException("Cancelado")
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        val now = System.nanoTime()
                        if (now - last > 100_000_000L) {
                            last = now
                            onProgress(if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null)
                        }
                    }
                }
            }
            onProgress(1f)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Confere o SHA-256 do arquivo com o publicado na release (SHA256SUMS.txt ou <arquivo>.sha256).
     * Se a release não publicar hash, não há o que conferir.
     */
    fun verifySha256(release: ReleaseInfo, asset: ReleaseAsset, file: File) {
        val expected = expectedHash(release, asset) ?: return
        if (sha256(file) != expected) {
            file.delete()
            throw IOException("O arquivo baixado está corrompido (SHA-256 não confere)")
        }
    }

    private fun expectedHash(release: ReleaseInfo, asset: ReleaseAsset): String? {
        val hex = Regex("[0-9a-f]{64}")
        release.asset { it == "${asset.name.lowercase()}.sha256" }?.let { sums ->
            return fetchText(sums.url)?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.lowercase()?.takeIf { hex.matches(it) }
        }
        release.asset { it == "sha256sums.txt" || it == "sha256sums" }?.let { sums ->
            val text = fetchText(sums.url) ?: return null
            return text.lines().map { it.trim().split(Regex("\\s+"), limit = 2) }
                .firstOrNull { it.size == 2 && it[1].trimStart('*').equals(asset.name, ignoreCase = true) }
                ?.get(0)?.lowercase()?.takeIf { hex.matches(it) }
        }
        return null
    }

    private fun fetchText(url: String): String? = runCatching {
        val conn = open(url)
        try {
            if (conn.responseCode !in 200..299) null else conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", userAgent)
        }

    internal fun parse(json: String): ReleaseInfo? {
        val tag = Json.string(json, "tag_name") ?: return null
        val version = SemVer.parse(tag) ?: return null
        val assetsBlock = Json.array(json, "assets") ?: ""
        val assets = Json.objects(assetsBlock).mapNotNull { a ->
            val name = Json.string(a, "name") ?: return@mapNotNull null
            val url = Json.string(a, "browser_download_url") ?: return@mapNotNull null
            ReleaseAsset(name, url, Json.long(a, "size") ?: 0L)
        }
        return ReleaseInfo(
            version = version,
            tag = tag,
            pageUrl = Json.string(json, "html_url") ?: "https://github.com/$repo/releases",
            notes = Json.string(json, "body")?.trim().orEmpty(),
            assets = assets,
        )
    }

    companion object {
        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** Leitor JSON mínimo, suficiente para a resposta de releases do GitHub. */
internal object Json {
    /** Valor de topo (profundidade 1 do objeto) da chave [key]. */
    private fun valueStart(json: String, key: String): Int? {
        var depth = 0
        var i = 0
        var inString = false
        while (i < json.length) {
            val c = json[i]
            if (inString) {
                if (c == '\\') i++ else if (c == '"') inString = false
            } else {
                when (c) {
                    '{', '[' -> depth++
                    '}', ']' -> depth--
                    '"' -> {
                        if (depth == 1) {
                            val end = findStringEnd(json, i)
                            val name = json.substring(i + 1, end)
                            var j = end + 1
                            while (j < json.length && json[j].isWhitespace()) j++
                            if (name == key && j < json.length && json[j] == ':') {
                                j++
                                while (j < json.length && json[j].isWhitespace()) j++
                                return j
                            }
                            i = end
                        } else {
                            inString = true
                        }
                    }
                }
            }
            i++
        }
        return null
    }

    private fun findStringEnd(s: String, start: Int): Int {
        var i = start + 1
        while (i < s.length) {
            when (s[i]) {
                '\\' -> i++
                '"' -> return i
            }
            i++
        }
        return s.length - 1
    }

    fun string(json: String, key: String): String? {
        val start = valueStart(json, key) ?: return null
        if (json[start] != '"') return null
        val end = findStringEnd(json, start)
        return unescape(json.substring(start + 1, end))
    }

    fun long(json: String, key: String): Long? {
        val start = valueStart(json, key) ?: return null
        return json.substring(start).takeWhile { it.isDigit() || it == '-' }.toLongOrNull()
    }

    fun array(json: String, key: String): String? {
        val start = valueStart(json, key) ?: return null
        if (json[start] != '[') return null
        return json.substring(start, matching(json, start) + 1)
    }

    /** Objetos de topo dentro de um array JSON. */
    fun objects(array: String): List<String> {
        val out = mutableListOf<String>()
        var i = 1
        while (i < array.length) {
            val c = array[i]
            if (c == '"') {
                i = findStringEnd(array, i)
            } else if (c == '{') {
                val end = matching(array, i)
                out += array.substring(i, end + 1)
                i = end
            }
            i++
        }
        return out
    }

    private fun matching(s: String, start: Int): Int {
        var depth = 0
        var i = start
        while (i < s.length) {
            when (s[i]) {
                '"' -> i = findStringEnd(s, i)
                '{', '[' -> depth++
                '}', ']' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return s.length - 1
    }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'u' -> {
                        sb.append(s.substring(i + 2, minOf(i + 6, s.length)).toIntOrNull(16)?.toChar() ?: '?')
                        i += 4
                    }
                    else -> sb.append(n)
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
