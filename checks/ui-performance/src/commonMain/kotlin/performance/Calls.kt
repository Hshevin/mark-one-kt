package performance

import io.github.hshevin.marki.*

/** Keep data, never the borrowed Canvas. Distinct requests are diagnostic only. */
internal class Calls {
    private data class Request(val words: String, val size: Double, val strong: Boolean)
    private val requests = mutableSetOf<Request>()
    var widths = 0
    var text = 0
    var fill = 0
    var circle = 0

    fun wrap(native: DrawingCanvas): DrawingCanvas = object : DrawingCanvas by native {
        override fun labelWidth(words: String, size: Double, strong: Boolean): Double? {
            widths++
            requests += Request(words, size, strong)
            return native.labelWidth(words, size, strong)
        }

        override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {
            text++
            native.text(words, box, size, color, strong, center)
        }

        override fun fill(box: Rect, color: Rgba) {
            fill++
            native.fill(box, color)
        }

        override fun circle(center: Pt, radius: Double, color: Rgba) {
            circle++
            native.circle(center, radius, color)
        }
    }

    fun report() = mapOf(
        "labelWidth" to widths, "distinctWidths" to requests.size, "text" to text,
        "fill" to fill, "circle" to circle,
    )
}
