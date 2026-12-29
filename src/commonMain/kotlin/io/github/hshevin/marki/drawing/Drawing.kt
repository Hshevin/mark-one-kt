package io.github.hshevin.marki

enum class ImageSampling { NEAREST, LINEAR }

/** A validated draw for a custom [DrawingCanvas]. Source pixels are inside the image. */
class ImageRegion internal constructor(
    val source: Rect, val destination: Rect, val opacity: Double, val sampling: ImageSampling,
)

/**
 * Optional backend for [Canvas.image], [Canvas.fill], [Canvas.stroke], [Canvas.clipped] and
 * [Canvas.transformed]. A backend must include clips and the transform in save/restore.
 * Both the clip and the concatenated transform apply in the current local coordinates.
 */
interface DrawingCanvas : Canvas {
    fun drawImage(image: RasterImage, region: ImageRegion)
    /** Optional on older custom hosts. Native drawing canvases paint the complete gradient. */
    fun fillGradient(box: Rect, gradient: Gradient) {}
    fun fillPath(path: VectorPath, color: Rgba)
    fun strokePath(path: VectorPath, color: Rgba, width: Double)
    fun clipPath(path: VectorPath)
    fun concat(transform: Affine)
}

private fun Rect.checkCoordinates() {
    require(x.toFloat().isFinite() && y.toFloat().isFinite() && w.toFloat().isFinite() &&
        h.toFloat().isFinite() && right.toFloat().isFinite() && bottom.toFloat().isFinite()) {
        "Non-finite image rectangle"
    }
}

/**
 * Draw [source] in physical image pixels into [destination] in logical units. Out-of-bounds
 * source edges remove the corresponding part of the destination. Empty regions draw nothing.
 */
fun Canvas.image(
    image: RasterImage, destination: Rect, source: Rect = image.bounds,
    opacity: Double = 1.0, sampling: ImageSampling = ImageSampling.LINEAR,
) {
    check(!image.isClosed) { "Image is closed" }
    require(opacity in 0.0..1.0) { "Opacity must be in 0..1" }
    source.checkCoordinates()
    destination.checkCoordinates()
    if (this !is DrawingCanvas || opacity == 0.0 || destination.w <= 0 || destination.h <= 0) return
    val crop = image.bounds.intersection(source) ?: return
    val box = if (crop == source) destination else Rect(
        destination.x + (crop.x - source.x) / source.w * destination.w,
        destination.y + (crop.y - source.y) / source.h * destination.h,
        crop.w / source.w * destination.w, crop.h / source.h * destination.h,
    )
    if (box.w.toFloat() <= 0 || box.h.toFloat() <= 0) return
    val scaleX = (box.w / crop.w).toFloat()
    val scaleY = (box.h / crop.h).toFloat()
    require(scaleX > 0 && scaleY > 0 && scaleX.isFinite() && scaleY.isFinite()) { "Invalid image scale" }
    drawImage(image, ImageRegion(crop, box, opacity, sampling))
}

fun Canvas.fill(path: VectorPath, color: Rgba) {
    if (!path.isEmpty) (this as? DrawingCanvas)?.fillPath(path, color)
}

/** Round line caps and joins. Width is measured before applying the current transform. */
fun Canvas.stroke(path: VectorPath, color: Rgba, width: Double = 1.5) {
    require(width.toFloat().isFinite()) { "Non-finite stroke width" }
    if (!path.isEmpty && width.toFloat() > 0) (this as? DrawingCanvas)?.strokePath(path, color, width)
}

private inline fun DrawingCanvas.saved(block: () -> Unit) {
    save()
    try { block() } finally { restore() }
}

/** Intersect the current clip for [draw]. Skip the block on layout and legacy canvases. */
fun Canvas.clipped(path: VectorPath, draw: () -> Unit) {
    if (this is DrawingCanvas && !path.isEmpty) saved {
        clipPath(path)
        draw()
    }
}

/** Transform drawing only. Skip the block on layout and legacy canvases. */
fun Canvas.transformed(transform: Affine, draw: () -> Unit) {
    if (this is DrawingCanvas) saved {
        concat(transform)
        draw()
    }
}

/** False on a layout pass or an older host. Keep controls outside drawing-only blocks. */
val Scene.supportsDrawing get() = canvas is DrawingCanvas

fun Scene.image(
    image: RasterImage, destination: Rect, source: Rect = image.bounds,
    opacity: Double = 1.0, sampling: ImageSampling = ImageSampling.LINEAR,
) {
    paintTrace?.complex()
    canvas.image(image, destination, source, opacity, sampling)
}

fun Scene.fill(path: VectorPath, color: Rgba) {
    paintTrace?.complex()
    canvas.fill(path, color)
}

fun Scene.stroke(path: VectorPath, color: Rgba, width: Double = 1.5) {
    paintTrace?.complex()
    canvas.stroke(path, color, width)
}

/** Drawing only. Use [Scene.inside] for rectangular layout, hit testing and local coordinates. */
fun Scene.clipped(path: VectorPath, draw: () -> Unit) {
    paintTrace?.complex()
    canvas.clipped(path) { bitmapOnly(draw) }
}

/** Drawing only. The transform never changes control, input or accessibility coordinates. */
fun Scene.transformed(transform: Affine, draw: () -> Unit) {
    paintTrace?.complex()
    canvas.transformed(transform) { bitmapOnly(draw) }
}

private fun Scene.bitmapOnly(draw: () -> Unit) {
    val previous = suspendNative
    suspendNative = true
    try { draw() } finally { suspendNative = previous }
}
