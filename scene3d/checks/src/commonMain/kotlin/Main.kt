package checks

import io.github.hshevin.marki.*
import io.github.hshevin.marki.scene3d.*
import kotlin.math.*

private fun ring(): Model {
    val columns = 96
    val rows = 36
    val positions = FloatArray(columns * rows * 3)
    val normals = FloatArray(positions.size)
    val indices = IntArray(columns * rows * 6)
    fun index(x: Int, y: Int) = (x % columns) * rows + y % rows
    for (x in 0 until columns) for (y in 0 until rows) {
        val u = (2 * PI * x / columns).toFloat()
        val v = (2 * PI * y / rows).toFloat()
        val radius = 1f + .37f * cos(v)
        val i = index(x, y)
        positions[i*3] = radius * cos(u)
        positions[i*3+1] = .37f * sin(v)
        positions[i*3+2] = radius * sin(u)
        normals[i*3] = cos(v) * cos(u)
        normals[i*3+1] = sin(v)
        normals[i*3+2] = cos(v) * sin(u)
        val b = index(x, y+1)
        val c = index(x+1, y+1)
        val d = index(x+1, y)
        intArrayOf(i,b,c,c,d,i).copyInto(indices, i*6)
    }
    val copper = Material(floatArrayOf(.88f,.26f,.08f,1f), metallic = .62f, roughness = .32f)
    return Model(listOf(Part(Mesh(positions, indices, normals), copper)),
        floatArrayOf(-1.37f,-.37f,-1.37f,1.37f,.37f,1.37f))
}

private val paper = Rgba(23,30,41)
private val ink = Rgba(242,245,251)
private fun palette() = Colors(paper,ink,ink,ink,ink,ink,ink,ink,ink,paper,ink)

private class Viewer(val renderer: Renderer, val invalidate: () -> Unit) : WindowContent {
    private var camera = Camera(pitch = .66f, yaw = .5f)
    private var previous: Pt? = null
    private var cached: RasterImage? = null
    private var rendered: Camera? = null
    var frames = 0
        private set

    override fun paint(scene: Scene, bounds: Rect) = with(scene) {
        if (supportsDrawing) {
            val w = (bounds.w * density).roundToInt().coerceIn(1,4096)
            val h = (bounds.h * density).roundToInt().coerceIn(1,4096)
            if (cached?.width != w || cached?.height != h || rendered != camera) {
                val frame = renderer.render(camera, w, h, paper, grid = true)
                cached?.close()
                cached = frame
                rendered = camera
                frames++
            }
            image(checkNotNull(cached), bounds)
        }
        val start = camera
        drag("rotate", bounds, "旋转模型", finish = { previous = null }, cancel = {
            previous = null
            camera = start
            invalidate()
        }) { at ->
            previous?.let { p ->
                camera = camera.copy(yaw = camera.yaw - (at.x - p.x).toFloat() * .01f,
                    pitch = (camera.pitch + (at.y - p.y).toFloat() * .01f).coerceIn(-1.55f,1.55f))
                invalidate()
            }
            previous = at
        }
    }

    override fun scroll(at: Pt, by: Pt) {
        camera = camera.copy(distance = (camera.distance * exp(by.y * .007)).toFloat().coerceIn(1.5f,16f))
        invalidate()
    }

    override fun closed() {
        cached?.close()
        cached = null
    }
}

fun main(args: Array<String>) {
    val smoke = "--smoke" in args
    val output = args.indexOf("--output")
    Renderer(ring()).use { renderer ->
        if (output >= 0) {
            val viewer = Viewer(renderer) {}
            try {
                offscreen(960, 640, 1.0) { canvas ->
                    val scene = Scene(canvas, palette(), 1.0, mutableListOf(), null, null)
                    repeat(2) { viewer.paint(scene, Rect(0.0,0.0,960.0,640.0)) }
                    check(viewer.frames == 1)
                }.use {
                    check(it.pixel(480, 200) != paper)
                    check(it.writePng(args[output + 1]))
                }
            } finally { viewer.closed() }
        } else {
            val options = WindowOptions("io.github.hshevin.marki.scene3d", "MarkI · 拖动旋转，滚轮缩放", 960, 640) { palette() }
            var painted = false
            runWindow(options) { window ->
                val viewer = Viewer(renderer, window::invalidate)
                if (smoke) {
                    window.after(300) { viewer.scroll(Pt.ZERO, Pt(0.0,20.0)) }
                    window.after(900) { painted = viewer.frames >= 2; window.requestClose() }
                }
                viewer
            }
            if (smoke) check(painted)
        }
    }
}
