package io.github.hshevin.marki

/** A drawing context borrowed for one frame. Coordinates are logical units from the top left.
 * Native canvases also implement [DrawingCanvas]. Existing hosts can continue to supply just [Canvas]. */
interface Canvas {
    fun save()
    fun restore()
    fun translate(x: Double, y: Double)
    fun clip(box: Rect)
    fun fill(box: Rect, color: Rgba)
    fun circle(center: Pt, radius: Double, color: Rgba)
    /** Cubic Bézier stroke with rounded ends. A non-painting layout pass can ignore it. */
    fun curve(from: Pt, c1: Pt, c2: Pt, to: Pt, width: Double, color: Rgba) {}
    fun fixed(words: String, box: Rect, size: Double, color: Rgba, center: Boolean) =
        text(words, box, size, color, false, center)
    /** Advance for a short, single-line label. Layout-only peers can return null. */
    fun labelWidth(words: String, size: Double, strong: Boolean): Double? = null
    /** Width with the same face, fallback and trailing spaces as [fixed]. */
    fun fixedWidth(words: String, size: Double): Double? = null
    /** Paint one vertically centred line, truncating the tail to fit [box]. */
    fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean)

    /** Older hosts use their existing face for both measurement and drawing. */
    fun labelWidth(words: String, size: Double, strong: Boolean, italic: Boolean): Double? =
        labelWidth(words, size, strong)
    fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean, italic: Boolean) =
        text(words, box, size, color, strong, center)
    fun fixedWidth(words: String, size: Double, strong: Boolean, italic: Boolean): Double? = fixedWidth(words, size)
    fun fixed(words: String, box: Rect, size: Double, color: Rgba, center: Boolean, strong: Boolean, italic: Boolean) =
        fixed(words, box, size, color, center)
}

// A key or click can arrive after a model change but before the next native frame.
// Recompute input targets without keeping a drawing context alive between frames.
internal object LayoutCanvas : Canvas {
    override fun save() {}
    override fun restore() {}
    override fun translate(x: Double, y: Double) {}
    override fun clip(box: Rect) {}
    override fun fill(box: Rect, color: Rgba) {}
    override fun circle(center: Pt, radius: Double, color: Rgba) {}
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {}
}

class Colors(
    val paper: Rgba, val text: Rgba, val secondary: Rgba, val disabled: Rgba, val hairline: Rgba,
    val outline: Rgba, val hover: Rgba, val pressed: Rgba, val strong: Rgba, val onStrong: Rgba, val danger: Rgba,
)

// For renderers that supply advances per UTF-16 unit. Clip only between complete graphemes.
inline fun fitLine(
    words: String, width: Double, advances: (String) -> DoubleArray, next: (String, Int) -> Int,
    draw: (String, Double) -> Unit,
) {
    if (words.isEmpty() || width <= 0) return
    val limit = 240
    val line = if (words.length <= limit) words else words.take(if (words[limit - 1].isHighSurrogate()) limit - 1 else limit)
    val steps = advances(line)
    val total = steps.sum()
    if (words.length <= limit && total <= width) return draw(line, total)
    var used = advances("…").sum()
    if (used > width) return
    // Let the breaker see the scalar just beyond the cut without copying an entire note per step.
    val probe = if (words.length <= limit) words else words.take(limit + if (words[limit].isHighSurrogate()) 2 else 1)
    var end = 0
    while (end < line.length) {
        val boundary = next(probe, end)
        if (boundary <= end || boundary > line.length) break
        val more = (end until boundary).sumOf { steps[it] }
        if (used + more > width) break
        used += more
        end = boundary
    }
    draw(line.take(end) + "…", used)
}
