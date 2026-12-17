package app.ninive.android

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import app.ninive.core.CrashLog
import app.ninive.core.Engine
import app.ninive.core.ImageCodec
import app.ninive.core.Library
import app.ninive.core.PagePixels
import app.ninive.core.PageSize
import app.ninive.ui.SettingsStore
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Imagens das HQs pelo decodificador do próprio Android (JPEG, PNG, WebP, GIF, HEIF, AVIF). */
object AndroidCodec : ImageCodec {
    override fun size(data: ByteArray): PageSize? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        return if (o.outWidth > 0 && o.outHeight > 0) PageSize(o.outWidth.toFloat(), o.outHeight.toFloat()) else null
    }

    override fun decode(data: ByteArray, width: Int, height: Int): PagePixels? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        // Reduz na leitura (potência de 2) e termina com filtro.
        var sample = 1
        while (o.outWidth / (sample * 2) >= width && o.outHeight / (sample * 2) >= height) sample *= 2
        val src = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }) ?: return null
        val bmp = if (src.width == width && src.height == height) src else Bitmap.createScaledBitmap(src, width, height, true).also { if (it !== src) src.recycle() }
        val px = IntArray(width * height)
        bmp.getPixels(px, 0, width, 0, 0, width, height)
        bmp.recycle()
        PagePixels(width, height, px)
    }.getOrNull()

    override fun jpeg(pixels: PagePixels, quality: Int): ByteArray {
        val bmp = Bitmap.createBitmap(pixels.argb, pixels.width, pixels.height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, quality, out); bmp.recycle(); out.toByteArray() }
    }
}

class NiniveApplication : Application() {
    lateinit var engine: Engine
        private set
    lateinit var library: Library
        private set
    lateinit var settings: SettingsStore
        private set

    val crashFile: File get() = File(filesDir, "ultimo-erro.txt")

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(
            crashFile,
            "Nínive ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL} · ${Build.SUPPORTED_ABIS.firstOrNull()}",
        )
        engine = Engine(cacheDir, AndroidCodec)
        settings = SettingsStore(File(filesDir, "ajustes.json"))
        // A biblioteca vive enquanto o processo viver: a varredura das pastas continua se a tela girar.
        library = Library(filesDir, cacheDir, engine, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }
}
