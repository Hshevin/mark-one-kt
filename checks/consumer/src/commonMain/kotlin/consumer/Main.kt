package consumer

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

/** A separate application. Exercise the public dependency, native linkage and real event loop. */
fun main(args: Array<String>) {
    checkDocumentTabs()
    val paper = Rgba(255, 255, 255)
    val ink = Rgba(32, 32, 32)
    val colors = SceneStyle(paper, ink, ink)
    if ("--background-probe" in args) return backgroundProbe()
    if ("--quit-probe" in args) return quitProbe()
    if ("--file-probe" in args) return fileProbe(colors)
    if ("--modal-probe" in args) return modalProbe(colors, "--compose" in args)
    checkAccessRegions(colors)
    val options = WindowOptions("io.github.hshevin.marki.consumer", "MarkI consumer", 480, 320) { colors }
    var drawn = false
    var measured = false
    var closed = 0
    runWindow(options) { window ->
        object : WindowContent {
            private val ui = UiState(window)
            private val layout = SplitLayout(minFirst = 70.0, minSecond = 120.0)
            private var ratio = 1.0 / 3
            private val scroll = ScrollState()

            override fun paint(scene: Scene, bounds: Rect) = with(scene) {
                fill(bounds, paper)
                val text = "0123456789".repeat(15)
                val width = fixedWidth(text) ?: 0.0
                measured = width > 0 && (labelWidth("MarkI") ?: 0.0) > 0
                ui.paintOverlay(scene, bounds, bounds, Theme(window.dark)) {
                    splitView("columns", "Columns", ratio, layout, onPreview = { ratio = it }, onCommit = { ratio = it },
                        first = { custom("title", Size.Grow) { label("MarkI", it, center = true) } },
                        second = {
                            custom("code", Size.Grow) { box ->
                                scroll.layout(width, box.w)
                                fixed(text, Rect(-scroll.offset, 90.0, width + 4.0, 32.0))
                                scroll.bar(this, "code", "Code", Rect(0.0, 130.0, box.w, 12.0),
                                    Axis.HORIZONTAL, window::invalidate)
                                curve(Pt(10.0, 174.0), Pt(85.0, 174.0), Pt(85.0, 230.0), Pt(200.0, 230.0), ink)
                            }
                        })
                }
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
private fun fileProbe(colors: SceneStyle) {
    var count = 0
    runWindow(WindowOptions("io.github.hshevin.marki.fileprobe", "MarkI File Probe", 480, 320) { colors }) { window ->
        window.after(30_000) { window.requestClose() }
        object : FileWindowContent {
            override fun paint(scene: Scene, bounds: Rect) {
                scene.fill(bounds, scene.colors.surface)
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
internal fun checkDocumentTabs() {
    val tabs = listOf(DocumentTab("left", "Draft", closable = false), DocumentTab("right", "Draft"))
    val area = Rect(12.0, 6.0, 360.0, 32.0)
    val style = DocumentTabStyle(gap = 3.0)
    val normal = DocumentTabs(tabs, "right", style).bounds(area)
    val selected = normal.visible.single { it.id == "right" }
    check(normal.tabAt(selected.bounds.center) == selected)
    check(normal.tabAt(checkNotNull(selected.close).center) == selected)
    val narrow = DocumentTabs(tabs, "right", style, forceCompact = true).bounds(area)
    check(narrow.compact && narrow.visible.single().id == "right")
    check(!narrow.draggable(checkNotNull(narrow.overflow).center))
}
