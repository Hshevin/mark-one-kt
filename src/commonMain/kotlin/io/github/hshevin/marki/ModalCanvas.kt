package io.github.hshevin.marki

internal interface ModalCommands : TextMeasurementCanvas {
    val measuringCanvas: Canvas
    fun native(draw: () -> Unit)
}

/**
 * A modal publishes its hits and invokes declarations at the original site.
 * Queue only drawing operations until the end of this same Scene.collect. This keeps
 * a later sibling's background under the modal, without a second declaration or a
 * full-window bitmap. Replay is in the original clip and local coordinate system.
 */
internal class ModalCanvas(
    private var measuring: Canvas?, private val clip: Rect, private val offset: Pt,
) {
    private val operations = mutableListOf<Canvas.() -> Unit>()
    private var images: MutableList<RasterImage>? = null
    private var depth = 0
    private val context get() = checkNotNull(measuring) { "The modal drawing pass has finished" }

    // Preserve the drawing capabilities of the original host, including measurement-only peers.
    private open inner class Commands : Canvas, ModalCommands {
        override val measuringCanvas get() = context
        override val textMeasurementKey get() = (context as? TextMeasurementCanvas)?.textMeasurementKey
        override fun native(draw: () -> Unit) = record { nativeDrawing(draw) }
        override fun save() = record { save(); depth++ }
        override fun restore() = record { check(depth > 0); depth--; restore() }
        override fun clip(box: Rect) = record { clip(box) }
        override fun translate(x: Double, y: Double) = record { translate(x, y) }
        override fun fill(box: Rect, color: Rgba) = record { fill(box, color) }
        override fun circle(center: Pt, radius: Double, color: Rgba) = record { circle(center, radius, color) }
        override fun curve(from: Pt, c1: Pt, c2: Pt, to: Pt, width: Double, color: Rgba) =
            record { curve(from, c1, c2, to, width, color) }
        override fun labelWidth(words: String, size: Double, strong: Boolean, italic: Boolean) =
            context.labelWidth(words, size, strong, italic)
        override fun fixedWidth(words: String, size: Double, strong: Boolean, italic: Boolean) =
            context.fixedWidth(words, size, strong, italic)
        override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean, italic: Boolean) =
            record { text(words, box, size, color, strong, center, italic) }
        override fun fixed(words: String, box: Rect, size: Double, color: Rgba, center: Boolean, strong: Boolean, italic: Boolean) =
            record { fixed(words, box, size, color, center, strong, italic) }
        override fun labelWidth(words: String, size: Double, strong: Boolean) = context.labelWidth(words, size, strong)
        override fun fixedWidth(words: String, size: Double) = context.fixedWidth(words, size)
        override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) =
            record { text(words, box, size, color, strong, center) }
        override fun fixed(words: String, box: Rect, size: Double, color: Rgba, center: Boolean) =
            record { fixed(words, box, size, color, center) }
    }

    private inner class Graphics : Commands(), DrawingCanvas {
        override fun drawImage(image: RasterImage, region: ImageRegion) {
            val held = image.retainForFrame()
            (images ?: mutableListOf<RasterImage>().also { images = it }) += held
            record { (this as DrawingCanvas).drawImage(held, region) }
        }

        override fun fillGradient(box: Rect, gradient: Gradient) =
            record { (this as DrawingCanvas).fillGradient(box, gradient) }
        override fun fillPath(path: VectorPath, color: Rgba) = record { (this as DrawingCanvas).fillPath(path, color) }
        override fun strokePath(path: VectorPath, color: Rgba, width: Double) =
            record { (this as DrawingCanvas).strokePath(path, color, width) }
        override fun clipPath(path: VectorPath) = record { (this as DrawingCanvas).clipPath(path) }
        override fun concat(transform: Affine) = record { (this as DrawingCanvas).concat(transform) }
    }

    val sink: Canvas = if (measuring is DrawingCanvas) Graphics() else Commands()
    private fun record(operation: Canvas.() -> Unit) {
        check(measuring != null) { "The modal drawing pass has finished" }
        operations += operation
    }
    fun seal() { measuring = null }

    fun submit(canvas: Canvas) {
        canvas.save()
        try {
            canvas.clip(clip)
            if (offset != Pt.ZERO) canvas.translate(offset.x, offset.y)
            for (operation in operations) canvas.operation()
        } finally {
            while (depth > 0) { depth--; canvas.restore() }
            canvas.restore()
        }
    }

    fun discard() {
        seal()
        operations.clear()
        images?.forEach { it.close() }
        images = null
    }
}

internal fun Canvas.nativeDrawing(draw: () -> Unit) {
    save()
    try { draw() } finally { restore() }
}
