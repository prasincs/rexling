package dev.shulhi.rex

object NativeBridge {
    init { StartupTrace.section("loadLibrary rex_android") { System.loadLibrary("rex_android") } }
    /** Touching the object loads the native libraries; called on a background thread at startup. */
    fun preload() {}
    @JvmStatic external fun create(browser: java.util.function.Predicate<String>? = null): Long
    @JvmStatic external fun command(handle: Long, request: String): String
    @JvmStatic external fun poll(handle: Long, after: Long): String
    @JvmStatic external fun awaitUpdate(handle: Long, after: Long, timeoutMs: Long): Long
    @JvmStatic external fun readUpdate(handle: Long, after: Long): ByteArray
    @JvmStatic external fun readUpdateInto(handle: Long, after: Long, buffer: java.nio.ByteBuffer): Int
    @JvmStatic external fun uploadCreate(request: String): Long
    @JvmStatic external fun uploadPoll(handle: Long): String
    @JvmStatic external fun uploadDestroy(handle: Long)
    @JvmStatic external fun browserFolder(endpoint: String, session: String, browser: String, path: String, prefix: String): String
    @JvmStatic external fun browserDownloadSelection(endpoint: String, session: String, browser: String): String
    @JvmStatic external fun downloadCreate(request: String): Long
    @JvmStatic external fun downloadPoll(handle: Long): String
    @JvmStatic external fun downloadDestroy(handle: Long)
    @JvmStatic external fun forwardCreate(request: String): Long
    @JvmStatic external fun forwardPoll(handle: Long): String
    @JvmStatic external fun forwardDestroy(handle: Long)
    @JvmStatic external fun networkCommand(request: String): String
    @JvmStatic external fun alertPreview(request: String): String
    @JvmStatic external fun alertReply(request: String): String
    @JvmStatic external fun probeServer(endpoint: String, builtIn: Boolean, key: String, tailnet: String): String
    @JvmStatic external fun destroy(handle: Long)
}
