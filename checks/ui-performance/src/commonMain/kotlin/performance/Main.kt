package performance

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

/** A live embedded Surface without desktop services. No native editors are started. */
private object Peer : SurfacePeer {
    override fun redraw() {}
    override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
    override fun place(box: Rect, style: FieldStyle) {}
    override fun endEdit(): String? = null
    override fun copy(text: String) = false
}

// The observer requests the complete tree and adds its own label measurements. Only use
// it on the reference pass, never on the two ordinary frames.
private class Layout(private val page: Page, private val bounds: Rect) : LayoutObserver {
    val heights = mutableSetOf<Double>()
    val visible = mutableListOf<Int>()
    var rows = 0
    var labels = 0
    var visibleLabels = 0

    override fun placed(item: Placement) {
        if (item.component != page.component) return
        if (item.bounds.intersection(bounds) != null) visible += rows
        heights += item.bounds.h
        rows++
    }

    override fun label(item: LabelMetrics) {
        check(item.advance != null) { "Missing host measurement for ${item.id}" }
        labels++
        if (item.bounds.intersection(bounds) != null) visibleLabels++
    }
}

private data class Snapshot(
    val rgba: ByteArray, val controls: List<ControlInfo>, val hits: List<Pair<String, Rect>>,
    val offset: Double, val maximum: Double,
) {
    fun verify(other: Snapshot, where: String, width: Int) {
        check(offset == other.offset && maximum == other.maximum) { "$where scroll range" }
        check(controls == other.controls) { "$where accessibility" }
        check(hits == other.hits) { "$where hit regions" }
        check(rgba.contentEquals(other.rgba)) {
            val i = rgba.indices.first { rgba[it] != other.rgba[it] }
            "$where pixel (${i / 4 % width}, ${i / 4 / width}) channel ${i % 4}"
        }
    }
}

private class Client(page: Page) : AutoCloseable {
    private val content = Content(page)
    private val surface = Surface(Peer, object : SurfaceContent {}).also { it.enableSemantics() }
    private val ui = UiState(surface, animate = false)

    fun render(step: String, view: View, calls: Calls? = null, observer: LayoutObserver? = null): Snapshot {
        val scroll = ui.scroll
        when (step) {
            "middle" -> check(scroll.scrollTo(scroll.maximum / 2))
            "wheel" -> {
                val before = scroll.offset
                ui.wheel(view.bounds.center, 0.0, 35.5, false)
                check(scroll.offset == before + 35.5)
            }
            "end", "home" -> check(ui.key(Key(step)))
        }
        val pixels = offscreen(view.pixelWidth, (view.height * view.scale).toInt(), view.scale) { native ->
            val canvas = calls?.wrap(native as DrawingCanvas) ?: native
            surface.frame(view.scale) { targets, hover, down ->
                val scene = Scene(canvas, view.theme.palette.colors(), view.scale, targets, hover, down)
                surface.describe(scene, view.bounds) {
                    ui.paint(scene, view.bounds, view.theme, observer) { content.draw(this, view) }
                }
            }
        }.use { it.copyRgba() }
        return Snapshot(pixels, surface.semantics.nodes.map { it.info }, surface.targets.map { it.id to it.at },
            scroll.offset, scroll.maximum)
    }

    override fun close() {
        ui.clear()
        surface.close()
    }
}

private val View.pixelWidth get() = (width * scale).toInt()

// FNV-1a for cross-process comparisons. In-process checks above compare every byte.
private fun ByteArray.fingerprint(): String {
    var hash = 0xcbf29ce484222325uL
    for (byte in this) hash = (hash xor (byte.toULong() and 255uL)) * 0x100000001b3uL
    return hash.toString(16).padStart(16, '0')
}

// Only controlled keys, phase names, enum constants and fingerprints enter the report.
private fun json(value: Any?): String = when (value) {
    is Map<*, *> -> value.entries.joinToString(",", "{", "}") { json(it.key) + ":" + json(it.value) }
    is String, is Enum<*> -> "\"$value\""
    is Number, is Boolean, null -> value.toString()
    else -> error("Unexpected report value $value")
}

private fun probe(page: Page, counted: Client, native: Client, reference: Client) {
    var first: Snapshot? = null
    var beforeEdit: Snapshot? = null
    for ((step, view) in views(page)) {
        val name = "$page/$step"
        val calls = Calls()
        val full = Calls()
        val layout = Layout(page, view.bounds)
        val frame = counted.render(step, view, calls)
        val raw = native.render(step, view)
        val observed = reference.render(step, view, full, layout)
        observed.verify(frame, "$name counted", view.pixelWidth)
        observed.verify(raw, "$name native", view.pixelWidth)
        check(layout.rows == page.rows && layout.visible.size in 1 until page.rows) { "$name incomplete rows" }
        check(page != Page.ROWS || layout.heights.size > 1) { "$name expected variable heights" }
        check(frame.maximum > 0 && frame.controls.all { !it.offscreen && it.name.isNotBlank() })
        check(frame.controls.any { it.role != Role.SCROLL_BAR } && frame.hits.isNotEmpty())
        check(calls.widths > 0 && calls.text > 0 && full.text == layout.labels) { "$name missing host calls" }
        when (step) {
            "first" -> first = frame
            "repeat", "home", "restore" -> checkNotNull(first).verify(frame, "$name replay", view.pixelWidth)
            "end" -> check(frame.offset == frame.maximum && layout.visible.last() == page.rows - 1)
            "scaled" -> if (page == Page.TEXT) beforeEdit = frame
            "edited" -> check(!checkNotNull(beforeEdit).rgba.contentEquals(frame.rgba)) { "$name text did not change" }
            "undo" -> checkNotNull(beforeEdit).verify(frame, "$name undo", view.pixelWidth)
        }
        println(json(mapOf(
            "page" to page, "step" to step, "rows" to layout.rows, "heights" to layout.heights.size,
            "width" to view.width, "height" to view.height, "scale" to view.scale, "dark" to view.dark,
            "density" to view.density, "font" to view.body.size, "weight" to view.body.weight,
            "offset" to frame.offset, "maximum" to frame.maximum,
            "visibleRows" to layout.visible.size, "firstRow" to layout.visible.first(),
            "lastRow" to layout.visible.last(), "visibleLabels" to layout.visibleLabels,
            "controls" to frame.controls.size, "hits" to frame.hits.size,
            "controls64" to frame.controls.toString().encodeToByteArray().fingerprint(),
            "hits64" to frame.hits.toString().encodeToByteArray().fingerprint(),
            "rgba64" to frame.rgba.fingerprint(), "calls" to calls.report(),
            "observerCalls" to full.report(), "nativeCalls" to null,
        )))
    }
}

fun main() {
    for (page in Page.entries) {
        Client(page).use { counted ->
            Client(page).use { native ->
                Client(page).use { reference -> probe(page, counted, native, reference) }
            }
        }
    }
}
