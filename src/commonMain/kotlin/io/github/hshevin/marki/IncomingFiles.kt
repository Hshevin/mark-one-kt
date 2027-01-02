package io.github.hshevin.marki

/** Source order, one UTI per file when known. Legacy promises may underestimate the count. */
class IncomingFileInfo internal constructor(val types: List<String?>) {
    val count get() = types.size
}

internal class FileBatch(
    val paths: List<String>,
    val promises: FilePromises? = null,
)

internal interface FilePromises {
    val info: IncomingFileInfo

    /** Start inside AppKit's drop. Results must be posted to the UI thread after return. */
    fun start(directory: String?, result: (Int, String?, String?) -> Unit): FileReceipt?
}

internal class FileReceipt(val count: Int, val release: () -> Unit)

/** One drop, bound to its original recipient. Call receive during the drop and close after use.
 * All methods and callbacks run on the UI thread. Closing suppresses even pending callbacks. */
class IncomingFiles internal constructor(private var source: FilePromises?) : AutoCloseable {
    val info = checkNotNull(source).info
    val count get() = info.count
    val types get() = info.types
    private var start: (() -> FileReceipt?)? = null
    private var receipt: FileReceipt? = null
    private var listener: ((Int, String?, String?) -> Unit)? = null
    private var completed: (() -> Unit)? = null
    private var lifetime: Cancellation? = null
    private var remaining = 0
    private var closed = false

    /** Return this result from the drop handler. Indices are zero-based, in source order. */
    fun receive(
        directory: String? = null,
        onFile: (index: Int, path: String) -> Unit,
        onFailure: (index: Int, message: String) -> Unit,
        onComplete: () -> Unit,
    ): Boolean {
        val batch = source ?: return false
        source = null
        listener = { index, path, error ->
            if (path != null) onFile(index, path) else onFailure(index, error.orEmpty())
        }
        completed = onComplete
        start = { batch.start(directory, ::arrived) }
        return true
    }

    internal fun offer(surface: Surface, accept: (IncomingFiles) -> Boolean): Boolean {
        lifetime = surface.whenClosed(::close)
        try {
            if (!accept(this) || closed) return false
            val begin = start ?: return false
            start = null
            val running = begin() ?: return false
            receipt = running
            remaining = running.count
            return true
        } finally {
            if (receipt == null) close()
        }
    }

    private fun arrived(index: Int, path: String?, error: String?) {
        if (remaining == 0) return
        try {
            listener?.invoke(index, path, error)
        } catch (_: Exception) {
            close()
        } finally {
            if (--remaining == 0) {
                val done = completed
                completed = null
                listener = null
                try { done?.invoke() } catch (_: Exception) { close() }
                if (closed) release()
            }
        }
    }

    fun cancel() = close()

    override fun close() {
        closed = true
        source = null
        start = null
        listener = null
        completed = null
        lifetime?.cancel()
        lifetime = null
        if (remaining == 0) release()
    }

    private fun release() {
        val finished = receipt
        receipt = null
        finished?.release?.invoke()
    }
}
