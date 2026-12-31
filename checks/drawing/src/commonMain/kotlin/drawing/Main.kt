package drawing

import io.github.hshevin.marki.*

private const val WIDTH = 864
private const val HEIGHT = 618

fun main(args: Array<String>) {
    fun option(name: String): String? {
        val i = args.indexOf(name)
        if (i < 0) return null
        return requireNotNull(args.getOrNull(i + 1)?.takeUnless { it.startsWith("--") }) { "Missing value for $name" }
    }

    val input = option("--input")
    val output = option("--output")
    val smoke = "--smoke" in args
    val dark = "--dark" in args
    val image = if (input == null) lake() else checkNotNull(RasterImage.load(input)) { "Cannot load $input" }
    image.use { source ->
        if (output != null) {
            val sceneBounds = Rect(0.0, 0.0, WIDTH.toDouble(), HEIGHT.toDouble())
            val viewer = Viewer(source) {}
            if ("--mirror" in args) viewer.flip()
            offscreen(WIDTH * 2, HEIGHT * 2, 2.0) { canvas ->
                val scene = Scene(canvas, palette(dark), 2.0, mutableListOf(), null, null)
                viewer.paint(scene, sceneBounds)
            }.use { result ->
                check(result.writePng(output)) { "Cannot export $output" }
                checkNotNull(RasterImage.load(output)).use { decoded ->
                    check(decoded.width == result.width && decoded.height == result.height)
                    check(decoded.pixel(0, 0) == palette(dark).surface)
                }
            }
            println("Wrote $output at ${WIDTH * 2} × ${HEIGHT * 2} px")
        } else {
            openViewer(source, smoke, dark, "--mirror" in args)
        }
    }
    check(image.isClosed)
}

private fun openViewer(source: RasterImage, smoke: Boolean, dark: Boolean, mirror: Boolean) {
    var painted = false
    var closed = 0
    val options = WindowOptions("io.github.hshevin.marki.drawing", "MarkI Lens", WIDTH, HEIGHT, 340, 300, ::palette)
    runWindow(options) { window ->
        val viewer = Viewer(source, window::invalidate)
        if (mirror) viewer.flip()
        if (dark) window.appearance = Appearance.DARK
        if (smoke) {
            window.after(200) { viewer.flip() }
            window.after(650) { window.requestClose() }
        }
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) {
                viewer.paint(scene, bounds)
                if (scene.supportsDrawing) painted = true
            }
            override fun key(event: Key): Boolean {
                if (event.name != "escape") return viewer.key(event)
                window.requestClose()
                return true
            }
            override fun closed() { closed++ }
        }
    }
    if (smoke) {
        check(painted && closed == 1)
        println("MarkI Lens painted and closed once")
    }
}
