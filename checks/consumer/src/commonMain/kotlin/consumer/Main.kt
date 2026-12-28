package consumer

import io.github.hshevin.marki.*

/** A separate application. Exercise the public dependency, native linkage and real event loop. */
fun main(args: Array<String>) {
    checkTabStrip()
    val paper = Rgba(255, 255, 255)
    val ink = Rgba(32, 32, 32)
    val colors = Colors(paper, ink, ink, ink, ink, ink, ink, ink, ink, paper, ink)
    if ("--file-probe" in args) return fileProbe(colors)
    if ("--modal-probe" in args) return modalProbe(colors, "--compose" in args)
    checkAccessRegions(colors)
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

/** Exercise two native batches without opening their contents or using the clipboard. */
private fun fileProbe(colors: Colors) {
    var count = 0
    runWindow(WindowOptions("io.github.hshevin.marki.fileprobe", "MarkI File Probe", 480, 320) { colors }) { window ->
        window.after(30_000) { window.requestClose() }
        object : FileWindowContent {
            override fun paint(scene: Scene, bounds: Rect) {
                scene.fill(bounds, scene.colors.paper)
                scene.label("Received $count batches", bounds, center = true)
            }
            override fun openFiles(paths: List<String>): Boolean {
                println("FILES ${++count} " + paths.joinToString(" | ") { it.substringAfterLast('/').substringAfterLast('\\') })
                if (count == 2) window.post { window.requestClose() }
                return true
            }
        }
    }
    check(count == 2)
}

/** An embedded host can measure and hit-test a dynamic strip before opening a native window. */
private fun checkTabStrip() {
    val tabs = listOf(TabItem("left", "Draft", closable = false), TabItem("right", "Draft"))
    val area = Rect(12.0, 6.0, 360.0, 32.0)
    val style = TabStripStyle(gap = 3.0)
    val normal = TabStrip(area, tabs, "right", style)
    val selected: TabSlot = normal.visible.single { it.selected }
    check(normal.hit(selected.label.center) == TabHit.Body("right"))
    check(normal.hit(checkNotNull(selected.close).center) == TabHit.Close("right"))
    val narrow = TabStrip(area, tabs, "right", style, forceCompact = true)
    check(narrow.compact && narrow.visible.single().item.id == "right")
    check(narrow.hit(checkNotNull(narrow.overflow).center) == TabHit.Overflow)
}
