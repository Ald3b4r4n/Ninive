package app.ninive.core.comic

import app.ninive.core.PagePixels
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Contrato único e multiplataforma para detecção offline de quadros e balões de fala. */
interface PageLayoutDetector {
    /** Identificador do detector + versão (usado na chave do cache em disco). */
    val tag: String

    suspend fun detect(
        pixels: PagePixels,
        pageHash: String,
        direction: ReadingDirection = ReadingDirection.LEFT_TO_RIGHT,
    ): PageLayout

    /**
     * Segunda passada em alta resolução sobre o recorte de um único quadro (essencial para quadros panorâmicos
     * ou distantes cujas letras e balões ficam pequenos demais na página inteira).
     */
    suspend fun detectBalloonsInPanel(
        panelPixels: PagePixels,
        panelBounds: NormalizedRect,
    ): List<Pair<NormalizedRect, List<Pair<Float, Float>>?>> = emptyList()
}

fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** Cache persistente em disco de PageLayout serializado em JSON, indexado pelo SHA-256 da página. */
class PageLayoutCache(private val dir: File, private val maxEntries: Int = 800) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    init {
        runCatching { dir.mkdirs() }
    }

    private fun entryFile(pageHash: String, direction: ReadingDirection, detectorTag: String): File {
        val safeTag = detectorTag.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val dirKey = if (direction == ReadingDirection.RIGHT_TO_LEFT) "rtl" else "ltr"
        return File(dir, "${pageHash}_${dirKey}_$safeTag.json")
    }

    fun get(pageHash: String, direction: ReadingDirection, detectorTag: String): PageLayout? {
        val f = entryFile(pageHash, direction, detectorTag)
        if (!f.isFile) return null
        return runCatching {
            val layout = json.decodeFromString<PageLayout>(f.readText())
            f.setLastModified(System.currentTimeMillis())
            layout
        }.getOrNull()
    }

    fun put(layout: PageLayout, direction: ReadingDirection) {
        runCatching {
            dir.mkdirs()
            val target = entryFile(layout.pageHash, direction, layout.detectorTag)
            val tmp = File(dir, ".${target.name}.tmp")
            tmp.writeText(json.encodeToString(layout))
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            pruneIfNeeded()
        }
    }

    private fun pruneIfNeeded() {
        val files = dir.listFiles { f -> f.isFile && f.extension == "json" } ?: return
        if (files.size <= maxEntries) return
        files.sortedBy { it.lastModified() }.take(files.size - maxEntries).forEach { it.delete() }
    }
}
