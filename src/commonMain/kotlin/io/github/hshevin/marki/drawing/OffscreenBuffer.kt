package io.github.hshevin.marki

import kotlin.math.ceil
import kotlin.math.floor

/**
 * A transparent bitmap for successive partial repaints. [width] and [height] count physical pixels.
 * Use from one thread at a time. Call [finish] to transfer ownership or [close] to discard it.
 */
class OffscreenBuffer(val width: Int, val height: Int, val scale: Double = 1.0) : AutoCloseable {
    init {
        checkSize(width, height)
        require(scale.toFloat() > 0f && (96 * scale).toFloat().isFinite()) { "Invalid pixel scale" }
    }

    /** Full extent in logical drawing units. */
    val bounds = Rect(0.0, 0.0, width / scale, height / scale)
    private var owner: RasterImage? = RasterImage(newPixels(width, height, width * 4, false))
    private var painted = false
    private val image get() = checkNotNull(owner) { "Offscreen buffer is closed" }
    val isClosed get() = owner == null

    /**
     * Preserve existing pixels, intersect [dirty] with [bounds] and round outward to whole pixels.
     * Drawing keeps the original logical origin. Each pass starts with fresh graphics state.
     * An empty update skips [draw]. A failed paint invalidates the buffer and rethrows the failure.
     */
    fun paint(dirty: Rect = bounds, draw: (Canvas) -> Unit) {
        val current = image
        require(dirty.x.isFinite() && dirty.y.isFinite() && dirty.w.isFinite() && dirty.h.isFinite())
        val visible = bounds.intersection(dirty) ?: return
        val left = floor(visible.left * scale).toInt().coerceAtLeast(0)
        val top = floor(visible.top * scale).toInt().coerceAtLeast(0)
        val right = ceil(visible.right * scale).toInt().coerceAtMost(width)
        val bottom = ceil(visible.bottom * scale).toInt().coerceAtMost(height)
        if (right <= left || bottom <= top) return
        val update = PixelUpdate(left, top, right - left, bottom - top, painted)
        current.withPixels { target ->
            try {
                paintPixels(target, scale, update) { canvas ->
                    val frame = OffscreenCanvas(canvas)
                    try { draw(frame) } finally { frame.finish() }
                }
                painted = true
            } catch (failure: Throwable) {
                close()
                throw failure
            }
        }
    }

    /** Make an independent immutable copy while keeping the buffer available for more paints. */
    fun snapshot(): RasterImage = image.withPixels { source ->
        allocate(width, height) { destination -> copyPixels(source, destination) }
    }

    /** Transfer the pixels to an immutable image without copying. The buffer is now closed. */
    fun finish(): RasterImage {
        val result = image
        result.withPixels { owner = null }
        return result
    }

    override fun close() {
        owner?.close()
        owner = null
    }
}

internal class PixelUpdate(val x: Int, val y: Int, val width: Int, val height: Int, val preserve: Boolean)

internal expect fun copyPixels(source: ImagePixels, destination: ImagePixels)
internal expect fun paintPixels(
    target: ImagePixels, scale: Double, update: PixelUpdate, paint: (DrawingCanvas) -> Unit,
)
