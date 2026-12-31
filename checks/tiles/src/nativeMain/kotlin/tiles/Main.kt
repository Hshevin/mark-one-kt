package tiles

import io.github.hshevin.marki.*

private const val WIDTH = 16381
private const val HEIGHT = 12287
private val levels = listOf(0.5, 0.75, 1.0, 1.5, 2.0, 3.0, 4.0)

internal fun palette(dark: Boolean): Colors {
    val paper = if (dark) Rgba(21, 36, 44) else Rgba(249, 248, 242)
    val text = if (dark) Rgba(246, 243, 225) else Rgba(19, 48, 60)
    val muted = if (dark) Rgba(172, 193, 196) else Rgba(81, 104, 113)
    val teal = if (dark) Rgba(140, 220, 202) else Rgba(22, 102, 101)
    return Colors(paper, text, muted, muted, muted.scaleAlpha(0.3), teal,
        teal.scaleAlpha(0.15), teal.scaleAlpha(0.28), teal, paper, Rgba(187, 74, 57))
}

fun main(args: Array<String>) {
    if ("--check" in args) return checkTiles()
    val smoke = "--smoke" in args
    val worker = SerialQueue("terrain")
    var complete = false
    val options = WindowOptions("io.github.hshevin.marki.tiles", "等高线图块 · MarkI", 900, 600, colors = ::palette)
    runWindow(options) { window -> MapView(window, worker, smoke) { complete = true } }
    // A closed window releases an in-flight image even when its delivery callback never runs.
    worker.run {}
    if (smoke) {
        check(complete) { "Window closed before the final revision was displayed" }
        println("Tiles window painted the viewport, zoom preview and new revision")
    }
}

private class MapView(
    private val window: Window, worker: SerialQueue, private val smoke: Boolean, private val finish: () -> Unit,
) : WindowContent {
    private val tiles = TileSet(WIDTH, HEIGHT)
    private val loader = TileLoader(tiles, worker, window::invalidate)
    private var level = 2
    private val zoom get() = levels[level]
    private var revision = 0L
    private var center = Pt(WIDTH / 2.0, HEIGHT / 2.0)
    private var viewport = Rect(0.0, 0.0, 0.0, 0.0)
    private var previous: Pt? = null
    private var stage = 0
    private var sawPreview = false

    init { if (smoke) window.after(30_000) { window.requestClose() } }

    override fun paint(scene: Scene, bounds: Rect) = with(scene) {
        fill(bounds, colors.paper)
        val top = 54.0
        val next = Rect(0.0, top, bounds.w, bounds.h - top)
        val origin = center - Pt(next.w, next.h) / (2.0 * zoom)
        val world = Rect(origin.x, origin.y, next.w / zoom, next.h / zoom)
        if (supportsDrawing) {
            viewport = next
            tiles.update(world, zoom * density, revision)
            loader.request()
            drawTiles(tiles, next, origin, zoom)
            if (smoke) advance()
        }
        val right = bounds.right - 14.0
        val refresh = maxOf(76.0, (labelWidth("新地形") ?: 48.0) + 24.0)
        val x = right - refresh - 156.0
        label("等高线", Rect(18.0, 0.0, x - 24.0, top), size = 16.0, strong = true)
        if (x > 310.0) {
            val note = when {
                tiles.missing > 0 -> "部分图块不可用"
                tiles.showingPreview -> "正在更新清晰度"
                else -> "拖动平移 · 滚轮缩放"
            }
            val status = Rect(100.0, 0.0, x - 108.0, top)
            label(note, status, color = colors.secondary)
            if (describing) describe(ControlInfo("map-status", status, note, Role.STATUS))
        }
        label("−", Rect(x, 10.0, 34.0, 34.0), center = true)
        item("minus", Rect(x, 10.0, 34.0, 34.0), "缩小", role = Role.BUTTON, enabled = level > 0) { scale(-1) }
        val percent = "${(zoom * 100).toInt()}%"
        val readout = Rect(x + 34.0, 10.0, 70.0, 34.0)
        label(percent, readout, center = true)
        if (describing) describe(ControlInfo("scale", readout, "缩放 $percent", Role.TEXT))
        label("+", Rect(x + 104.0, 10.0, 34.0, 34.0), center = true)
        item("plus", Rect(x + 104.0, 10.0, 34.0, 34.0), "放大", role = Role.BUTTON, enabled = level < levels.lastIndex) { scale(1) }
        label("新地形", Rect(right - refresh, 10.0, refresh, 34.0), center = true)
        item("regenerate", Rect(right - refresh, 10.0, refresh, 34.0), "新地形", role = Role.BUTTON) { regenerate() }
    }

    private fun scale(by: Int, anchor: Pt = viewport.center) {
        val old = zoom
        level = (level + by).coerceIn(levels.indices)
        move((anchor - viewport.center) * (1 / old - 1 / zoom))
    }

    private fun move(by: Pt) {
        center = Pt((center.x + by.x).coerceIn(0.0, WIDTH.toDouble()),
            (center.y + by.y).coerceIn(0.0, HEIGHT.toDouble()))
        window.invalidate()
    }

    private fun regenerate() { revision++; window.invalidate() }
    override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) {
        previous = at.takeIf(viewport::contains)
    }
    override fun drag(at: Pt) {
        val start = previous ?: return
        previous = at
        move((start - at) / zoom)
    }
    override fun release(at: Pt) { previous = null }
    override fun cancel() { previous = null }
    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {
        if (dy != 0.0 && viewport.contains(at)) scale(if (dy < 0) 1 else -1, at)
    }
    override fun key(event: Key): Boolean {
        val step = 80.0 / zoom
        when (event.name) {
            "left" -> move(Pt(-step, 0.0))
            "right" -> move(Pt(step, 0.0))
            "up" -> move(Pt(0.0, -step))
            "down" -> move(Pt(0.0, step))
            else -> return false
        }
        return true
    }

    private fun advance() {
        if (tiles.showingPreview) sawPreview = true
        if (!tiles.ready || tiles.count == 0) return
        when (stage) {
            0 -> { stage = 1; window.post { scale(1) } }
            1 -> if (sawPreview) { stage = 2; window.post { regenerate() } }
            2 -> if (revision == 1L) {
                stage = 3
                window.post { finish(); window.requestClose() }
            }
        }
    }

    override fun closed() = loader.close()
}
