package consumer

import io.github.hshevin.marki.*

/** A separate application. Exercise the public dependency, native linkage and real event loop. */
fun main() {
    val paper = Rgba(255, 255, 255)
    val ink = Rgba(32, 32, 32)
    val colors = Colors(paper, ink, ink, ink, ink, ink, ink, ink, ink, paper, ink)
    val options = WindowOptions("io.github.hshevin.marki.consumer", "MarkI consumer", 480, 320) { colors }
    var drawn = false
    var measured = false
    var closed = 0
    runWindow(options) { window ->
        object : WindowContent {
            private var preferred = 160.0
            private val scroll = ScrollState()

            override fun paint(scene: Scene, bounds: Rect) = with(scene) {
                fill(bounds, paper)
                val split = SplitPane(bounds, Axis.HORIZONTAL, preferred, 70.0, 120.0)
                val text = "0123456789".repeat(15)
                val width = fixedWidth(text) ?: 0.0
                measured = width > 0 && (labelWidth("MarkI") ?: 0.0) > 0
                label("MarkI", split.first, center = true)
                inside(split.second) {
                    scroll.layout(width, split.second.w)
                    fixed(text, Rect(-scroll.offset, 90.0, width + 4.0, 32.0))
                    scroll.bar(this, "code", "Code", Rect(0.0, 130.0, split.second.w, 12.0),
                        Axis.HORIZONTAL, window::invalidate)
                    curve(Pt(10.0, 174.0), Pt(85.0, 174.0), Pt(85.0, 230.0), Pt(200.0, 230.0), ink)
                }
                split.handle(scene, "divider", "Columns") { preferred = it; window.invalidate() }
                if (!drawn) {
                    drawn = true
                    // Closing without another user input must also return from runWindow.
                    window.after(200) { window.requestClose() }
                }
            }

            override fun closed() { closed++ }
        }
    }
    check(drawn && measured && closed == 1)
    println("MarkI consumer opened, measured, painted and closed once")
}
