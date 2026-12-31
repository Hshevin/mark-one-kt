package sample.workspace

import io.github.hshevin.marki.*
import kotlin.math.roundToInt

internal val swatches = listOf(
    Rgba(33, 49, 69), Rgba(238, 76, 49), Rgba(31, 85, 202),
    Rgba(8, 146, 128), Rgba(246, 159, 32), Rgba(137, 82, 195),
)
private val paper = Rgba(255, 248, 228)
private val guide = Rgba(218, 31, 121)
private val page = Rect(0.0, 0.0, 600.0, 480.0)

internal class Layer(val id: String, title: String, private val initial: Rect, var color: Rgba, redraw: () -> Unit) {
    val name = TextField("name-$id", "图层名称", title) { redraw() }
    var visible = true
    var box = initial
    fun reset() { box = initial; visible = true }

    fun paint(scene: Scene, at: Rect) = with(scene) {
        val ink = color
        when (id) {
            "type" -> {
                val size = at.h * .83
                val width = labelWidth("FORMA", size, strong = true) ?: size * 4.5
                // Leave room for rounding each glyph at fractional zoom in the system font.
                val scale = ((at.w - 4.0) / width.coerceAtLeast(1.0)).coerceIn(.1, 1.0)
                label("FORMA", at, size * scale, ink, strong = true)
            }
            "sun" -> rounded(at, ink, at.w / 2)
            "arch" -> {
                fun arch(box: Rect, fill: Rgba) {
                    rounded(box.copy(h = box.w), fill, box.w / 2)
                    scene.fill(Rect(box.x, box.y + box.w / 2, box.w, box.h - box.w / 2), fill)
                }
                arch(at, ink)
                val inset = at.w * .26
                arch(Rect(at.x + inset, at.y + inset, at.w - 2 * inset, at.h - inset), paper)
            }
            "bars" -> repeat(6) { i ->
                val step = at.h / 11
                fill(Rect(at.x, at.y + 2 * i * step, at.w, step), ink)
            }
            "wave" -> repeat(3) { i ->
                val width = at.h / 9
                val y = at.y + (i + .5) * at.h / 3
                // Each half-wave has a curved midpoint even on backends that flatten symmetric S curves.
                val half = at.w / 8
                repeat(8) { j ->
                    val x = at.x + j * half
                    val rise = at.h * (if (j % 2 == 0) -.11 else .11)
                    curve(Pt(x, y), Pt(x + half / 3, y + rise), Pt(x + 2 * half / 3, y + rise),
                        Pt(x + half, y), ink, width)
                }
            }
        }
    }
}

/** The sample owns every document edit. MarkI only reports a preview and a final rectangle. */
internal class Artwork(private val redraw: () -> Unit) : SurfaceContent {
    private fun layer(id: String, name: String, box: Rect, color: Int) = Layer(id, name, box, swatches[color], redraw)
    val layers = listOf(
        layer("arch", "拱门", Rect(326.0, 68.0, 230.0, 324.0), 2),
        layer("type", "标题", Rect(44.0, 60.0, 258.0, 76.0), 0),
        layer("wave", "波纹", Rect(44.0, 338.0, 258.0, 54.0), 0),
        layer("bars", "横纹", Rect(224.0, 156.0, 78.0, 158.0), 3),
        layer("sun", "太阳", Rect(44.0, 156.0, 158.0, 158.0), 1),
    )
    var selected = layers.last()
        private set
    var options = SnapOptions()
        set(value) { field = value; redraw() }
    var bypass = false
        set(value) { if (field != value) { field = value; redraw() } }
    private var zoom: Double? = null
    private var scaleAtPaint = 1.0
    private var maxZoom = 1.0

    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {
        if (zoom && preview == null && at.y >= 40 && dy != 0.0) {
            this.zoom = (scaleAtPaint * (1 - dy / 300)).coerceIn(minOf(.25, maxZoom), maxZoom)
            redraw()
        }
    }

    private var preview: SnapResult? = null
    val selection: Rect
        get() {
            val result = preview ?: return selected.box
            if (!bypass) return result.bounds
            return result.bounds.translate(-(result.x?.delta ?: 0.0), -(result.y?.delta ?: 0.0)).confined()
        }

    fun select(layer: Layer) {
        preview = null
        selected = layer
        redraw()
    }

    fun reset() {
        for (layer in layers) layer.reset()
        zoom = null
        select(layers.last())
    }

    private fun Rect.confined() = copy(x = x.coerceIn(0.0, page.w - w), y = y.coerceIn(0.0, page.h - h))

    fun nudge(key: Key): Boolean {
        if (preview != null) return false
        val delta = when (key.name) {
            "left" -> Pt(-1.0, 0.0)
            "right" -> Pt(1.0, 0.0)
            "up" -> Pt(0.0, -1.0)
            "down" -> Pt(0.0, 1.0)
            else -> return false
        } * (if (key.shift) 10.0 else 1.0)
        selected.box = selected.box.translate(delta.x, delta.y).confined()
        redraw()
        return true
    }

    fun paint(scene: Scene, bounds: Rect) = with(scene) {
        fill(bounds, colors.pressed)
        val dark = colors.paper.luminance() < .5
        val fit = minOf((bounds.w - 56) / page.w, (bounds.h - 108) / page.h).coerceIn(.15, 2.0)
        val maximum = minOf((bounds.w - 8) / page.w, (bounds.h - 48) / page.h).coerceAtLeast(.15)
        val scale = zoom?.coerceAtMost(maximum) ?: fit
        scaleAtPaint = scale
        maxZoom = maximum
        val top = Rect(0.0, 0.0, bounds.w, 40.0)
        fill(top, colors.hover)
        label("画布   600 × 480", Rect(16.0, 0.0, bounds.w - 232, 40.0), 12.0, colors.secondary, true)
        val x = bounds.right - 198
        fun zoomTo(next: Double?) { zoom = next; redraw() }
        sample.tool(this, "zoom-out", "", Rect(x, 6.0, 27.0, 28.0), enabled = scale > .25, name = "缩小") {
            zoomTo(maxOf(.25, scale / 1.2))
        }
        fill(Rect(x + 8, 19.5, 11.0, 1.5), if (scale > .25) colors.text else colors.disabled)
        fixed("${(scale * 100).roundToInt()}%", Rect(x + 28, 0.0, 57.0, 40.0), 12.0, center = true)
        sample.tool(this, "zoom-in", "＋", Rect(x + 86, 6.0, 27.0, 28.0), enabled = scale < maximum, name = "放大") {
            zoomTo(minOf(maximum, scale * 1.2))
        }
        sample.tool(this, "fit", "适合", Rect(x + 125, 6.0, 56.0, 28.0), name = "适合窗口") { zoomTo(null) }
        val body = Rect(0.0, 40.0, bounds.w, bounds.h - 40)
        inside(body) {
            val origin = Pt((body.w - page.w * scale) / 2, (body.h - page.h * scale) / 2)
            val transform = SnapTransform(scale, origin)
            val artboard = transform.screen(page)
            fill(artboard.outset(3.0).translate(0.0, 3.0), Rgba(0, 0, 0, if (dark) 48 else 12))
            fill(artboard, paper)
            decoration(scene, transform)
            val targets = layers.filter { it.visible }.map { SnapTarget(it.id, it.box) } +
                SnapTarget("page", page, measure = false)
            for (layer in layers) {
                if (!layer.visible) continue
                val box = transform.screen(if (layer === selected) selection else layer.box)
                layer.paint(scene, box)
                // Keep the committed hit in the scene until release, even outside the artboard.
                snapDrag(layer.id, layer.box, targets, transform, options, layer.name.text, bypass = { bypass },
                    start = { select(layer) },
                    preview = { result ->
                        preview = result?.let {
                            val bounded = it.bounds.confined()
                            if (it.bounds == bounded) it else SnapResult(bounded)
                        }
                        redraw()
                    }, commit = {
                        layer.box = it.confined()
                        redraw()
                    })
            }
            if (selected.visible) selection(scene, transform.screen(selection))
            if (!bypass) preview?.let { snapGuides(it, transform, guide) }
        }
    }

    private fun decoration(scene: Scene, transform: SnapTransform) = with(scene) {
        val accent = swatches.first()
        val scale = transform.zoom
        val grid = options.grid
        if (options.enabled && grid != null) {
            var x = grid.step.x
            while (x < page.w) {
                var y = grid.step.y
                while (y < page.h) {
                    val p = transform.screen(Pt(x, y))
                    fill(Rect(p.x - 1, p.y - 1, 2.0, 2.0), accent.withAlpha(58))
                    y += grid.step.y
                }
                x += grid.step.x
            }
        }
        fun mark(text: String, x: Double, y: Double, width: Double) =
            fixed(text, transform.screen(Rect(x, y, width, 21.0)), 12 * scale, accent)
        mark("01   /   GEOMETRIC STUDIES", 44.0, 22.0, 325.0)
        mark("M—01", 517.0, 22.0, 49.0)
        fill(transform.screen(Rect(44.0, 423.0, 512.0, 1.0)), accent)
        mark("SHAPE   +   RHYTHM", 44.0, 437.0, 256.0)
        for ((i, color) in swatches.take(4).withIndex()) {
            rounded(transform.screen(Rect(484.0 + i * 20, 440.0, 12.0, 12.0)), color, 6 * scale)
        }
    }

    private fun selection(scene: Scene, box: Rect) = with(scene) {
        val ink = Rgba(50, 102, 255)
        for (x in listOf(box.x, box.right)) fill(Rect(x - .6, box.y, 1.2, box.h), ink)
        for (y in listOf(box.y, box.bottom)) fill(Rect(box.x, y - .6, box.w, 1.2), ink)
        for (x in listOf(box.x, box.right)) for (y in listOf(box.y, box.bottom)) {
            fill(Rect(x - 3.5, y - 3.5, 7.0, 7.0), ink)
            fill(Rect(x - 2, y - 2, 4.0, 4.0), paper)
        }
    }
}
