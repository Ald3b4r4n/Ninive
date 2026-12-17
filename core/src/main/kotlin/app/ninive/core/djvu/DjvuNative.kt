package app.ninive.core.djvu

/** Funções de native/djvu_jni.cpp. */
internal object DjvuNative {
    init { System.loadLibrary("ninive_djvu") }

    @JvmStatic external fun open(path: ByteArray): Long
    @JvmStatic external fun close(handle: Long)
    @JvmStatic external fun pageCount(handle: Long): Int
    @JvmStatic external fun pageInfo(handle: Long, page: Int): IntArray
    @JvmStatic external fun render(handle: Long, page: Int, fullW: Int, fullH: Int, x: Int, y: Int, w: Int, h: Int, out: IntArray): Boolean
    @JvmStatic external fun text(handle: Long, page: Int): ByteArray
    @JvmStatic external fun outline(handle: Long): ByteArray
    @JvmStatic external fun resolve(handle: Long, name: ByteArray): Int
}
