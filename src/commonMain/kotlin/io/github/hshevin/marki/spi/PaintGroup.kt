package io.github.hshevin.marki.spi

import io.github.hshevin.marki.*
import kotlin.math.ceil
import kotlin.math.sqrt

/** Clip both input and drawing without changing the local origin. */
@FrameworkApi
fun Scene.clippedGroup(box: Rect, transform: Affine? = null, draw: () -> Unit) {
    canvas.save()
    try {
        canvas.clip(box)
        groupLayer(box, transform, null, draw)
    } finally { canvas.restore() }
}

@FrameworkApi
fun Scene.paintBitmap(bitmap: RasterImage, box: Rect, source: Rect, opacity: Double, transform: Affine?) {
    if (transform == null) image(bitmap, box, source, opacity)
    else transformed(transform) { image(bitmap, box, source, opacity) }
}

/** Composite one group. Only a completed image can be handed to [retain]. Returning
 * true transfers its ownership. Layout passes never replace the last good image. */
@FrameworkApi
fun Scene.paintGroup(
    box: Rect, transform: Affine?, opacity: Double,
    retain: ((RasterImage, Rect) -> Boolean)?, draw: () -> Unit,
) {
    fun content() {
        val suspended = suspendNative
        val captured = capturesLayer
        suspendNative = suspended || transform != null || opacity != 1.0
        capturesLayer = captured || retain != null
        try { draw() } finally {
            suspendNative = suspended
            capturesLayer = captured
        }
    }
    if (layoutOnly || !supportsDrawing || (retain == null && transform == null && opacity == 1.0)) {
        clippedGroup(box, if (layoutOnly) transform else null, ::content)
        return
    }
    // Cap each layer independently. Layout and pointer coordinates stay logical.
    val scale = minOf(density, MAX_IMAGE_SIDE / maxOf(box.w, box.h),
        sqrt((MAX_IMAGE_PIXELS / 4.0) / box.w / box.h))
    val width = ceil(box.w * scale).toInt().coerceAtMost(MAX_IMAGE_SIDE)
    val height = ceil(box.h * scale).toInt().coerceAtMost(MAX_IMAGE_SIDE)
    if (!validImageSize(width, height) || scale.toFloat() <= 0f) return
    val source = Rect(0.0, 0.0, minOf(width.toDouble(), box.w * scale), minOf(height.toDouble(), box.h * scale))
    val next = offscreen(width, height, scale) { sink ->
        sink.translate(-box.x, -box.y)
        groupLayer(box, transform, sink, ::content)
    }
    var retained = false
    try {
        paintBitmap(next, box, source, opacity, transform)
        retained = retain?.invoke(next, source) == true
    } finally { if (!retained) next.close() }
}
