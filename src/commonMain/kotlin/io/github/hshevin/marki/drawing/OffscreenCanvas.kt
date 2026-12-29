package io.github.hshevin.marki

// Offscreen and borrowed host contexts can be destroyed immediately on return.
// Invalidate all entry points together, including measure and any retained Scene wrappers.
internal class OffscreenCanvas(private var owner: DrawingCanvas?) : DrawingCanvas, TextMeasurementCanvas {
    override val textMeasurementKey get() = (canvas as? TextMeasurementCanvas)?.textMeasurementKey
    private val canvas get() = checkNotNull(owner) { "Drawing scope has expired" }
    private var depth = 0

    override fun save() {
        canvas.save()
        depth++
    }

    override fun restore() {
        check(depth > 0) { "Canvas.restore without save" }
        canvas.restore()
        depth--
    }

    fun finish() {
        try { while (depth > 0) restore() } finally { owner = null }
    }

    override fun translate(x: Double, y: Double) = canvas.translate(x, y)
    override fun clip(box: Rect) = canvas.clip(box)
    override fun fill(box: Rect, color: Rgba) = canvas.fill(box, color)
    override fun circle(center: Pt, radius: Double, color: Rgba) = canvas.circle(center, radius, color)
    override fun curve(from: Pt, c1: Pt, c2: Pt, to: Pt, width: Double, color: Rgba) =
        canvas.curve(from, c1, c2, to, width, color)
    override fun fixed(words: String, box: Rect, size: Double, color: Rgba, center: Boolean) =
        canvas.fixed(words, box, size, color, center)
    override fun fixedWidth(words: String, size: Double) = canvas.fixedWidth(words, size)
    override fun labelWidth(words: String, size: Double, strong: Boolean, italic: Boolean) =
        canvas.labelWidth(words, size, strong, italic)
    override fun fixedWidth(words: String, size: Double, strong: Boolean, italic: Boolean) =
        canvas.fixedWidth(words, size, strong, italic)
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean, italic: Boolean) =
        canvas.text(words, box, size, color, strong, center, italic)
    override fun fixed(words: String, box: Rect, size: Double, color: Rgba, center: Boolean, strong: Boolean, italic: Boolean) =
        canvas.fixed(words, box, size, color, center, strong, italic)
    override fun labelWidth(words: String, size: Double, strong: Boolean) = canvas.labelWidth(words, size, strong)
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) =
        canvas.text(words, box, size, color, strong, center)
    override fun drawImage(image: RasterImage, region: ImageRegion) = canvas.drawImage(image, region)
    override fun fillGradient(box: Rect, gradient: Gradient) = canvas.fillGradient(box, gradient)
    override fun fillPath(path: VectorPath, color: Rgba) = canvas.fillPath(path, color)
    override fun strokePath(path: VectorPath, color: Rgba, width: Double) = canvas.strokePath(path, color, width)
    override fun clipPath(path: VectorPath) = canvas.clipPath(path)
    override fun concat(transform: Affine) = canvas.concat(transform)
}
