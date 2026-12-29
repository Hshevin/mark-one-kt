package io.github.hshevin.marki

import io.github.hshevin.marki.ClipboardResult.Failure
import io.github.hshevin.marki.ClipboardResult.Success

enum class ClipboardFormat { TEXT, HTML, FILES, IMAGE }

/** Empty covers a missing representation. Unavailable covers a busy or inaccessible board.
 * A changed request is never retried. Failed includes malformed and unsupported data. */
sealed interface ClipboardResult<out T> {
    data class Success<T>(val value: T) : ClipboardResult<T>
    enum class Failure : ClipboardResult<Nothing> { EMPTY, UNAVAILABLE, TOO_LARGE, CHANGED, FAILED }
}

/** Independent budgets for this clipboard, in physical pixels and bytes.
 * Text, HTML and the complete local file list each have a separate UTF-8 budget. */
data class ClipboardLimits(
    val maxPixels: Int = MAX_IMAGE_PIXELS,
    val maxSide: Int = MAX_IMAGE_SIDE,
    val maxEncodedBytes: Int = 128 * 1024 * 1024,
    val maxTextBytes: Int = 8 * 1024 * 1024,
    val maxFiles: Int = 4096,
) {
    init {
        checkPixelBudget(maxPixels)
        require(maxSide in 1..MAX_IMAGE_SIDE)
        require(maxEncodedBytes > 0 && maxTextBytes > 0 && maxFiles > 0)
    }

    internal fun fits(width: Int, height: Int) =
        width <= maxSide && height <= maxSide && validImageSize(width, height, maxPixels)
}

/** Alternative representations of one copy action. HTML is inert source. Files are absolute
 * local paths. A write borrows [image] only for the duration of the call. */
class ClipboardContent(
    val text: String? = null,
    val html: String? = null,
    val files: List<String>? = null,
    val image: RasterImage? = null,
)

/**
 * UI-thread operations, only in response to an explicit user action. Constructing a clipboard
 * does not open it. No watches, queued reads, URL resolution, file I/O or window loop.
 * Each read is a new synchronous request. A native provider can run a nested event loop.
 * Supply a cheap [active] predicate to reads if an operation can be withdrawn during that wait.
 */
class Clipboard internal constructor(private val board: ClipboardBackend, val limits: ClipboardLimits) {
    companion object {
        /** Use the current platform clipboard. Embedded hosts can also supply a native board or owner. */
        fun system(limits: ClipboardLimits = ClipboardLimits()) = Clipboard(systemClipboardBackend(), limits)
    }

    private var busy = false

    private inline fun <T> request(run: () -> ClipboardResult<T>): ClipboardResult<T> {
        if (busy) return Failure.UNAVAILABLE
        busy = true
        try { return run() } finally { busy = false }
    }

    /** Inspect offered types without requesting the represented text, paths or image. */
    fun formats(): ClipboardResult<Set<ClipboardFormat>> = request { board.formats() }

    fun readText(active: () -> Boolean = { true }): ClipboardResult<String> =
        read(ClipboardFormat.TEXT, active) { it.text }

    /** Return HTML source only. Nothing is rendered, fetched or followed. */
    fun readHtml(active: () -> Boolean = { true }): ClipboardResult<String> =
        read(ClipboardFormat.HTML, active) { it.html }

    /** Remote and non-file URLs never become file paths. */
    fun readFiles(active: () -> Boolean = { true }): ClipboardResult<List<String>> =
        read(ClipboardFormat.FILES, active) { it.files }

    /** On success the caller owns a new independent image and must close it. */
    fun readImage(active: () -> Boolean = { true }): ClipboardResult<RasterImage> =
        read(ClipboardFormat.IMAGE, active) { it.image }

    private inline fun <T : Any> read(
        format: ClipboardFormat, noinline active: () -> Boolean, value: (ClipboardContent) -> T?,
    ): ClipboardResult<T> = request {
        if (!active()) return@request Failure.CHANGED
        when (val result = board.read(format, limits, active)) {
            is Failure -> if (active()) result else Failure.CHANGED
            is Success -> {
                val content = result.value
                var owned = content.image
                try {
                    if (!active()) return@request Failure.CHANGED
                    val item = value(content) ?: return@request Failure.EMPTY
                    if (item === owned) owned = null
                    Success(item)
                } finally { owned?.close() }
            }
        }
    }

    /** Prepare all representations first. No empty write or implicit clearing operation. */
    fun write(content: ClipboardContent): ClipboardResult<Unit> = request {
        if (content.text == null && content.html == null && content.image == null && content.files.isNullOrEmpty())
            return@request Failure.EMPTY
        for (text in listOfNotNull(content.text, content.html)) {
            text.checkClipboardText(limits.maxTextBytes)?.let { return@request it }
        }
        val paths = content.files
        if (paths != null) {
            if (paths.isEmpty()) return@request Failure.EMPTY
            if (paths.size > limits.maxFiles) return@request Failure.TOO_LARGE
            var left = limits.maxTextBytes
            for (path in paths) {
                path.checkClipboardText(left)?.let { return@request it }
                left -= path.encodeToByteArray().size
            }
        }
        content.image?.let {
            if (it.isClosed) return@request Failure.FAILED
            if (!limits.fits(it.width, it.height)) return@request Failure.TOO_LARGE
        }
        board.write(content, limits)
    }
}

internal interface ClipboardBackend {
    fun formats(): ClipboardResult<Set<ClipboardFormat>>
    fun read(
        format: ClipboardFormat, limits: ClipboardLimits, active: () -> Boolean,
    ): ClipboardResult<ClipboardContent>
    fun write(content: ClipboardContent, limits: ClipboardLimits): ClipboardResult<Unit>
}

internal expect fun systemClipboardBackend(): ClipboardBackend

internal fun Set<ClipboardFormat>.offered(): ClipboardResult<Set<ClipboardFormat>> =
    if (isEmpty()) Failure.EMPTY else Success(this)

internal fun String.checkClipboardText(limit: Int): Failure? {
    if (length > limit) return Failure.TOO_LARGE
    if ('\u0000' in this) return Failure.FAILED
    return try {
        if (encodeToByteArray(throwOnInvalidSequence = true).size > limit) Failure.TOO_LARGE else null
    } catch (_: CharacterCodingException) { Failure.FAILED }
}

internal fun ByteArray.clipboardText(start: Int = 0, end: Int = size): String? = try {
    decodeToString(start, end, throwOnInvalidSequence = true).takeUnless { '\u0000' in it }
} catch (_: CharacterCodingException) { null }

/** Accept only the encoded raster families explicitly exchanged by the native backends.
 * In particular, never pass arbitrary URI or vector source to a general platform loader. */
internal fun decodeClipboardImage(
    bytes: ByteArray, limits: ClipboardLimits, allowTiff: Boolean = false,
): ClipboardResult<ClipboardContent> {
    if (bytes.size > limits.maxEncodedBytes) return Failure.TOO_LARGE
    fun signature(vararg prefix: Int) =
        bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it].toByte() }
    if (!signature(137, 80, 78, 71, 13, 10, 26, 10) && !signature(255, 216, 255) &&
        !(allowTiff && (signature(73, 73, 42, 0) || signature(77, 77, 0, 42)))) return Failure.FAILED
    var over = false
    val pixels = decodePixels(null, bytes, limits.maxPixels, limits.maxSide) { over = true }
        ?: return if (over) Failure.TOO_LARGE else Failure.FAILED
    return Success(ClipboardContent(image = RasterImage(pixels)))
}
