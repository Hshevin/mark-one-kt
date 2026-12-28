package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class PaintViewportTest {
    private val theme = Theme(false)
    private val canvas = MeasuredCanvas()
    private val hits = mutableListOf<Hit>()
    private val scene = Scene(canvas, theme.palette.colors(), 1.25, hits, null, null)

    @Test fun indexedRangeReadsOnlyNearbySiblingsAndRebuildsAfterMoves() {
        val page = Node("rows", "Column", theme, Size.Natural, Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0))
        val count = 2048
        with(Ui(page, theme, IdRegistry(page.id))) {
            repeat(count) { i ->
                button("open.$i", "Open $i", size = Size(height = 32.0 + (i % 3) * 8)) {}
            }
        }
        val rows = object : AbstractList<Node>() {
            var reads = 0
            override val size get() = page.children.size
            override fun get(index: Int): Node {
                reads++
                return page.children[index]
            }
        }
        val view = Rect(0.0, 0.0, 310.0, 150.0)
        val frame = Frame(scene, UiState(), view, null)
        fun checkPage(offset: Double) {
            page.measureTree(scene)
            page.reflow(scene, view.w)
            page.arrange(Rect(0.0, -offset, view.w, page.height))
            rows.reads = 0
            val visible = rows.filter { it.bounds.intersection(view) != null }
            val full = rows.reads
            rows.reads = 0
            val found = mutableListOf<Node>()
            val index = page.paintIndex
            if (index == null) rows.filterTo(found) { it.bounds.intersection(view) != null }
            else index.visit(rows, view) { if (it.bounds.intersection(view) != null) found += it }
            assertEquals(visible, found)
            assertEquals(rows.size, full)
            assertTrue(rows.reads in visible.size..(visible.size + 14), "read ${rows.reads} of $full")
            println("viewport index offset=$offset linearReads=$full indexedReads=${rows.reads} visible=${found.size}")
            hits.clear()
            canvas.recording.labels.clear()
            scene.inside(view) { frame.paint(page, null, theme.palette.background) }
            assertEquals(visible.map { it.id }, hits.map { it.id })
            assertEquals(visible.map { "Open " + it.id.substringAfter('.') }, canvas.recording.labels)
        }
        checkPage(0.0)
        checkPage(40971.5)
        checkPage(page.height - view.h)
        page.children.reverse()
        checkPage(25.5)
        page.children.removeAt(0)
        checkPage(25.5)
        page.children.subList(5, page.children.size).clear()
        checkPage(0.0)
        assertNull(page.paintIndex)
    }

    @Test fun horizontalAndVerticalClipsUseLocalCoordinatesAndKeepPartialRows() {
        val ui = UiState()
        val outer = Rect(21.0, 13.0, 200.0, 72.0)
        val page = Rect(-350.0, -2035.0, 900.0, 5000.0)
        fun paint(observer: LayoutObserver?) = scene.describeControls {
            scene.inside(outer) {
                ui.paint(scene, page, theme, observer) {
                    row("columns", gap = Space.NONE, wrap = false) {
                        repeat(3) { x ->
                            column("c$x", gap = Space.NONE, size = Size(width = 300.0)) {
                                repeat(100) { y -> button("p$x.$y", "$x.$y", size = Size(height = 40.0)) {} }
                            }
                        }
                    }
                }
            }
        }
        val controls = paint(null)
        assertEquals(listOf("1.50", "1.51", "1.52"), canvas.recording.labels)
        assertEquals(listOf(5.0, 40.0, 27.0), controls.map { it.at.h })
        assertEquals(listOf(13.0, 18.0, 58.0), controls.map { it.at.top })
        assertEquals(controls.map { it.at }, hits.map { it.at })
        assertEquals(controls.map { it.name }, canvas.recording.labels)
        hits.clear()
        canvas.recording.labels.clear()
        val trace = Trace()
        assertEquals(controls, paint(trace))
        assertEquals(300, trace.labels.size)
        assertEquals(300, canvas.recording.labels.size)
        assertEquals(0, canvas.recording.depth)
    }

    @Test fun compressedParagraphOverflowsItsPanelButOnlyItsVisibleLinesAreDrawn() {
        val outer = Rect(17.0, 10.0, 180.0, 44.0)
        val page = Rect(0.0, -66.0, 180.0, 500.0)
        val lines = List(16) { "Line $it" }
        scene.inside(outer) {
            UiState().paint(scene, page, theme) {
                panel("short", padding = Space.NONE, size = Size(height = 22.0)) {
                    text("body", lines.joinToString("\n"), size = Size(height = 22.0))
                }
            }
        }
        assertEquals(lines.subList(3, 5), canvas.recording.labels)
    }

    @Test fun aMovingDescendantCanEnterTheViewportFromAnOtherwiseInvisibleBranch() {
        val view = Rect(40.0, 20.0, 240.0, 96.0)
        val controls = scene.describeControls {
            UiState().paint(scene, view, theme) {
                repeat(100) { i -> button("ordinary.$i", "Ordinary $i", size = Size(height = 40.0)) {} }
                column("outside") {
                    motionLayer("slide", MotionPose(y = -3980.0)) {
                        button("moving", "Moving") {}
                    }
                }
            }
        }
        assertEquals(listOf("Ordinary 0", "Ordinary 1", "Ordinary 2", "Moving"), canvas.recording.labels)
        val moving = controls.single { it.id == "moving" }
        assertEquals(40.0, moving.at.y)
        assertEquals("moving", hits.hitAt(moving.at.center)?.id)
    }

    @Test fun wrappedGroupsAndFractionalScrollMatchTheFullNativeFrame() {
        val view = Rect(0.0, 0.0, 236.0, 120.0)
        val ui = UiState()
        val body: Ui.() -> Unit = {
            row("flow", align = Align.END, gap = Space.XS) {
                repeat(40) { i ->
                    val size = Size(width = 58.0 + i % 3 * 9, height = 30.0 + i % 4 * 5)
                    if (i % 2 == 0) button("row.$i", "R$i", size = size) {}
                    else switch("row.$i", "$i", i % 3 == 0, size = size) {}
                }
            }
        }
        fun pixels(scale: Double, observer: LayoutObserver?): Pair<ByteArray, List<ControlInfo>> {
            val style = Theme(dark = scale > 1.0)
            var items = emptyList<ControlInfo>()
            val image = offscreen((view.w * scale).toInt(), (view.h * scale).toInt(), scale) { sink ->
                val live = Scene(sink, style.palette.colors(), scale, mutableListOf(), null, null)
                items = live.describeControls { ui.paint(live, view, style, observer, body) }
            }
            return image.use { it.copyRgba() } to items
        }
        for (scale in listOf(1.0, 1.25, 2.0)) {
            ui.scroll.layout(10000.0, view.h)
            for (offset in listOf(0.0, 296.25, 9999.0)) {
                ui.scroll.scrollTo(offset)
                val reference = pixels(scale, Trace())
                val culled = pixels(scale, null)
                assertEquals(reference.second, culled.second)
                assertTrue(reference.first.contentEquals(culled.first), "pixels at $offset, scale $scale")
            }
        }
    }
}
