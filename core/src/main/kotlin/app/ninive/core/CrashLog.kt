package app.ninive.core

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Guarda o erro que derrubou o app para mostrá-lo na próxima abertura. */
object CrashLog {
    fun install(file: File, header: String) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
                file.parentFile?.mkdirs()
                file.writeText("$header\n$now · thread ${thread.name}\n\n$sw")
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Relatório pendente (e o apaga), ou null. */
    fun take(file: File): String? = runCatching {
        if (!file.isFile) return null
        file.readText().also { file.delete() }
    }.getOrNull()?.takeIf { it.isNotBlank() }
}
