package app.ninive.android

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import app.ninive.core.comic.OnnxSessionRunner
import app.ninive.core.comic.OnnxTensorOutput
import java.io.File
import java.nio.FloatBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Executa inferência YOLO (quadros/balões) no Android via onnxruntime-android.
 * Procura primeiro em `<filesDir>/models/ninive_layout.onnx` e depois em `assets/models/ninive_layout.onnx`.
 * Cria a OrtSession de forma lazy (singleton fechável) com XNNPACK e 3 threads intra-op.
 */
class AndroidOnnxRunner(private val context: Context) : OnnxSessionRunner {
    private val mutex = Mutex()
    @Volatile private var session: OrtSession? = null
    @Volatile private var closed = false

    private val externalModelFile: File
        get() = File(context.filesDir, MODEL_REL_PATH)

    private val hasAssetModel: Boolean by lazy {
        runCatching { context.assets.open(MODEL_REL_PATH).use { true } }.getOrDefault(false)
    }

    override val isModelAvailable: Boolean
        get() = !closed && (externalModelFile.isFile || hasAssetModel)

    override val modelTag: String
        get() = when {
            externalModelFile.isFile -> "onnx-ext-${externalModelFile.length()}"
            hasAssetModel -> "onnx-yolo13n-v1"
            else -> "onnx-none"
        }

    private fun extractAssetModel(): File? {
        val cached = File(context.cacheDir, "models/ninive_layout_yolo13n_v1.onnx")
        val assetLen = runCatching { context.assets.openFd(MODEL_REL_PATH).use { it.length } }.getOrDefault(-1L)
        if (cached.isFile && cached.length() > 100_000L && (assetLen <= 0L || cached.length() == assetLen)) return cached
        return runCatching {
            cached.parentFile?.mkdirs()
            val tmp = File(cached.parentFile, ".ninive_layout.tmp")
            context.assets.open(MODEL_REL_PATH).use { input ->
                tmp.outputStream().buffered().use { output -> input.copyTo(output, 128 * 1024) }
            }
            if (!tmp.renameTo(cached)) {
                tmp.copyTo(cached, overwrite = true)
                tmp.delete()
            }
            cached
        }.getOrNull()
    }

    private fun ensureSession(): OrtSession? {
        session?.let { return it }
        if (closed || !isModelAvailable) return null
        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(3)
            runCatching { addXnnpack(mapOf("intra_op_num_threads" to "3")) }
        }
        val created = runCatching {
            val file = if (externalModelFile.isFile) externalModelFile else extractAssetModel()
            if (file != null && file.isFile) {
                env.createSession(file.absolutePath, opts)
            } else {
                val bytes = context.assets.open(MODEL_REL_PATH).use { it.readBytes() }
                env.createSession(bytes, opts)
            }
        }.getOrNull()
        opts.close()
        session = created
        return created
    }

    override suspend fun run(inputNchw: FloatArray, inputSize: Int): OnnxTensorOutput? = withContext(Dispatchers.Default) {
        if (!isModelAvailable) return@withContext null
        mutex.withLock {
            val ortSession = ensureSession() ?: return@withLock null
            val inputName = ortSession.inputNames.firstOrNull() ?: return@withLock null
            val env = OrtEnvironment.getEnvironment()
            val shape = longArrayOf(1L, 3L, inputSize.toLong(), inputSize.toLong())
            OnnxTensor.createTensor(env, FloatBuffer.wrap(inputNchw), shape).use { tensor ->
                ortSession.run(mapOf(inputName to tensor)).use { result ->
                    val primary = result.get(0) as? OnnxTensor ?: return@withLock null
                    val outShape = primary.info.shape
                    val outBuf = primary.floatBuffer
                    val outData = FloatArray(outBuf.remaining())
                    outBuf.get(outData)

                    var protoData: FloatArray? = null
                    var protoShape: LongArray? = null
                    if (result.size() > 1) {
                        (result.get(1) as? OnnxTensor)?.let { proto ->
                            protoShape = proto.info.shape
                            val pb = proto.floatBuffer
                            protoData = FloatArray(pb.remaining()).also { pb.get(it) }
                        }
                    }
                    OnnxTensorOutput(outData, outShape, protoData, protoShape)
                }
            }
        }
    }

    override fun close() {
        closed = true
        runCatching { session?.close() }
        session = null
    }

    companion object {
        const val MODEL_REL_PATH = "models/ninive_layout.onnx"
    }
}
