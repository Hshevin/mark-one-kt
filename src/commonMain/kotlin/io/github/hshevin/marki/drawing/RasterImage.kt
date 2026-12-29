@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package io.github.hshevin.marki

import kotlin.concurrent.atomics.AtomicInt

/** Immutable pixels owned by the caller. Close after the final draw. Serialize use and close. */
class RasterImage internal constructor(private val storage: ImagePixels) : AutoCloseable {
    val width = storage.width
    val height = storage.height
    val bounds = Rect(0.0, 0.0, width.toDouble(), height.toDouble())
    private val state = AtomicInt(READY)
    val isClosed get() = state.load() == CLOSED

    // Only deferred modal images need a second handle. The producer may close its own
    // handle before the enclosing frame ends. Never copy a full raster just to order layers.
    private var leases: AtomicInt? = null
    internal fun retainForFrame(): RasterImage = withPixels { pixels ->
        val owners = leases ?: AtomicInt(1).also { leases = it }
        val borrowed = RasterImage(pixels)
        owners.addAndFetch(1)
        borrowed.leases = owners
        borrowed
    }

    private fun release() {
        val owners = leases
        if (owners == null || owners.addAndFetch(-1) == 0) storage.close()
    }

    // Serialized handoff is allowed. Even a racing close cannot free a pointer in use.
    internal inline fun <T> withPixels(read: (ImagePixels) -> T): T {
        check(state.compareAndSet(READY, READING)) { if (isClosed) "Image is closed" else "Image is already in use" }
        try { return read(storage) } finally {
            if (!state.compareAndSet(READING, READY)) release()
        }
    }

    /** Top-left physical pixel coordinates. Fully transparent pixels read as transparent black. */
    fun pixel(x: Int, y: Int): Rgba {
        require(x in 0 until width && y in 0 until height) { "Pixel outside image" }
        val argb = withPixels { it[x, y] }
        val a = argb ushr 24
        return Rgba(straight(argb ushr 16, a), straight(argb ushr 8, a), straight(argb, a), a)
    }

    /** A tightly packed copy, top row first, with straight (unassociated) alpha. */
    fun copyRgba(): ByteArray = withPixels { data ->
        val bytes = ByteArray(width * height * 4)
        var i = 0
        for (y in 0 until height) for (x in 0 until width) {
            val argb = data[x, y]
            val a = argb ushr 24
            bytes[i++] = straight(argb ushr 16, a).toByte()
            bytes[i++] = straight(argb ushr 8, a).toByte()
            bytes[i++] = straight(argb, a).toByte()
            bytes[i++] = a.toByte()
        }
        bytes
    }

    /** Returns false on an encoding or file error. Does not close the image. */
    fun writePng(path: String): Boolean = withPixels { data ->
        path.isNotEmpty() && '\u0000' !in path && data.writePng(path)
    }

    override fun close() {
        if (state.exchange(CLOSED) == READY) release()
    }

    companion object {
        private const val READY = 0
        private const val READING = 1
        private const val CLOSED = 2

        /** Largest explicit budget for one raster import. Default imports stay at 32 million pixels. */
        const val LARGE_IMAGE_PIXELS: Int = 134_217_728

        /** Read the first frame using the platform decoder. Returns null on failure. */
        fun load(path: String): RasterImage? = load(path, MAX_IMAGE_PIXELS)

        /** Limit this decode only. Reject dimensions over 32767 or [maxPixels] before allocating. */
        fun load(path: String, maxPixels: Int): RasterImage? {
            checkPixelBudget(maxPixels)
            if (path.isEmpty() || '\u0000' in path) return null
            return decodePixels(path, null, maxPixels)?.let(::RasterImage)
        }

        /** Decode an encoded image (PNG or JPEG). No reference to [bytes] is kept. */
        fun decode(bytes: ByteArray): RasterImage? = decode(bytes, MAX_IMAGE_PIXELS)

        /** Same limit as [load], applied to the decoded dimensions, not the compressed byte count. */
        fun decode(bytes: ByteArray, maxPixels: Int): RasterImage? {
            checkPixelBudget(maxPixels)
            if (bytes.isEmpty()) return null
            return decodePixels(null, bytes, maxPixels)?.let(::RasterImage)
        }

        /** Copy top-down RGBA8 pixels with straight alpha, optionally with padding between rows. */
        fun fromRgba(width: Int, height: Int, bytes: ByteArray, rowBytes: Int = width * 4): RasterImage =
            fromRgba(width, height, bytes, rowBytes, MAX_IMAGE_PIXELS)

        /** Copy into a tightly packed image. The caller owns the source, including any row padding. */
        fun fromRgba(
            width: Int, height: Int, bytes: ByteArray, rowBytes: Int = width * 4, maxPixels: Int,
        ): RasterImage {
            checkSize(width, height, maxPixels)
            require(rowBytes >= width * 4 && (height - 1L) * rowBytes + width * 4 <= bytes.size) {
                "Incomplete RGBA buffer or invalid row stride"
            }
            return allocate(width, height) { data ->
                for (y in 0 until height) {
                    var i = y * rowBytes
                    for (x in 0 until width) {
                        val a = bytes[i + 3].toInt() and 255
                        data[x, y] = (a shl 24) or (premultiply(bytes[i], a) shl 16) or
                            (premultiply(bytes[i + 1], a) shl 8) or premultiply(bytes[i + 2], a)
                        i += 4
                    }
                }
            }
        }
    }
}

private fun premultiply(component: Byte, alpha: Int) = ((component.toInt() and 255) * alpha + 127) / 255

private fun straight(component: Int, alpha: Int) =
    if (alpha == 0) 0 else (((component and 255) * 255 + alpha / 2) / alpha).coerceAtMost(255)

/**
 * Render once into a transparent [width] by [height] physical pixel buffer. [scale] is pixels
 * per logical unit. The canvas expires at the end of [paint], including on failure.
 */
fun offscreen(width: Int, height: Int, scale: Double = 1.0, paint: (Canvas) -> Unit): RasterImage =
    OffscreenBuffer(width, height, scale).use { buffer ->
        buffer.paint(draw = paint)
        buffer.finish()
    }

internal const val MAX_IMAGE_PIXELS = 32_000_000
internal const val MAX_IMAGE_SIDE = 32767

internal fun checkPixelBudget(maxPixels: Int) {
    require(maxPixels in 1..RasterImage.LARGE_IMAGE_PIXELS) { "Invalid image pixel budget: $maxPixels" }
}

internal fun validImageSize(width: Int, height: Int, maxPixels: Int = MAX_IMAGE_PIXELS) =
    width in 1..MAX_IMAGE_SIDE && height in 1..MAX_IMAGE_SIDE && width.toLong() * height <= maxPixels

internal fun checkSize(width: Int, height: Int, maxPixels: Int = MAX_IMAGE_PIXELS) {
    checkPixelBudget(maxPixels)
    require(validImageSize(width, height, maxPixels)) { "Invalid or oversized image: ${width}x$height" }
}

internal inline fun allocate(
    width: Int, height: Int, rowBytes: Int = width * 4, opaque: Boolean = false, init: (ImagePixels) -> Unit,
): RasterImage {
    val data = newPixels(width, height, rowBytes, opaque)
    try {
        init(data)
        data.commit()
        return RasterImage(data)
    } catch (failure: Throwable) {
        data.close()
        throw failure
    }
}

// Native pixels are premultiplied 0xAARRGGBB. Only initialization can write them.
internal interface ImagePixels : AutoCloseable {
    val width: Int
    val height: Int
    operator fun get(x: Int, y: Int): Int
    operator fun set(x: Int, y: Int, argb: Int)
    fun writePng(path: String): Boolean
    fun commit() {}
}

internal expect fun newPixels(width: Int, height: Int, rowBytes: Int, opaque: Boolean): ImagePixels
internal expect fun decodePixels(
    path: String?, bytes: ByteArray?, maxPixels: Int, maxSide: Int = MAX_IMAGE_SIDE, onLimit: (() -> Unit)? = null,
): ImagePixels?
