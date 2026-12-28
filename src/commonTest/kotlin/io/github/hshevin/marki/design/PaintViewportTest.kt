package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class PaintViewportTest {
    private val theme = Theme(false)
    private lateinit var canvas: MeasuredCanvas
    private val hits = mutableListOf<Hit>()
    private lateinit var scene: Scene

    @BeforeTest fun resetScene() {
        hits.clear()
        canvas = MeasuredCanvas()
        scene = Scene(canvas, theme.palette.colors(), 1.25, hits, null, null)
    }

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
        fun checkPage(offset: Double, drawn: IntProgression) {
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
            assertEquals(drawn.map { "Open $it" }, canvas.recording.labels)
        }
        checkPage(0.0, 0..4)
        checkPage(40971.5, 1024..1028)
        checkPage(page.height - view.h, 2043..2047)
        page.children.reverse()
        checkPage(25.5, 2047 downTo 2043)
        page.children.removeAt(0)
        checkPage(25.5, 2046 downTo 2042)
        page.children.subList(5, page.children.size).clear()
        checkPage(0.0, 2046 downTo 2042)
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

    @Test fun compressedParagraphOverflowsItsPanelAndKeepsInkFromAdjacentLines() {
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
        assertEquals(lines.subList(2, 6), canvas.recording.labels)
    }

    @Test fun aLongParagraphFetchesOnlyTheVisibleSliceAndKeepsItsFullReaderName() {
        val lines = object : AbstractList<String>() {
            var reads = 0
            override val size = 4096
            override fun get(index: Int): String {
                reads++
                return "Line $index"
            }
        }
        val value = lines.joinToString("\n")
        val style = theme.type.body
        val view = Rect(0.0, 0.0, 220.0, 3 * style.lineHeight)
        val ui = UiState()
        val probe = Node("probe", "Text", theme, Size.Natural, measure = { Extent(view.w, style.lineHeight) },
            heightAt = { _, _ -> lines.size * style.lineHeight }, draw = { _, box, background ->
                paragraph("probe", lines, box, style, theme.palette.text, background, Overflow.ERROR)
            })
        probe.measureTree(scene)
        probe.reflow(scene, view.w)
        for (first in listOf(0, 2048, 4093)) {
            val offset = first * style.lineHeight
            ui.scroll.scrollTo(offset)
            canvas.recording.labels.clear()
            val controls = scene.describeControls {
                ui.paint(scene, view, theme) { text("doc", value, overflow = Overflow.ERROR) }
            }
            assertEquals(value, controls.single { it.id == "doc" }.name)
            assertEquals(probe.height - view.h, ui.scroll.maximum)
            val ink = maxOf(0, first - 1)..minOf(first + 3, lines.lastIndex)
            val expected = ink.map { "Line $it" }
            assertEquals(expected, canvas.recording.labels)
            probe.arrange(Rect(0.0, -offset, view.w, probe.height))
            for (observer in listOf(null, Trace())) {
                canvas.recording.labels.clear()
                lines.reads = 0
                Frame(scene, ui, view, observer).paint(probe, null, theme.palette.background)
                if (observer == null) {
                    assertEquals(expected, canvas.recording.labels)
                    assertEquals(expected.size, lines.reads)
                    println("paragraph first=$first total=${lines.size} reads=${lines.reads} text=${canvas.recording.labels.size}")
                } else {
                    assertEquals(lines.size, lines.reads)
                    assertEquals(lines.size, observer.labels.size)
                }
            }
        }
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

    @Test fun transformedCustomContentPaintsEvenWhenItsHitAreaIsOutsideTheInputClip() {
        val outer = Rect(0.0, 0.0, 180.0, 60.0)
        val theme = Theme(false)
        val calls = mutableListOf<Int>()
        val hits = mutableListOf<Hit>()
        offscreen(180, 60) { canvas ->
            val scene = Scene(canvas, theme.palette.colors(), 1.0, hits, null, null)
            val labels = scene.describeControls {
                scene.inside(outer) {
                    scene.transformed(Affine.translation(0.0, -120.0)) {
                        UiState().paint(scene, outer.copy(h = 240.0), theme) {
                            repeat(4) { i ->
                                custom("region$i", Size(height = 60.0)) { box ->
                                    calls += i
                                    fill(box, if (i == 2) Scheme.dark.surface else Scheme.light.surface)
                                    if (i == 2) modal()
                                    hit("action$i", box) {}
                                }
                            }
                        }
                    }
                }
            }
            assertEquals(listOf("action0"), hits.map { it.id })
            assertEquals(listOf("action0"), labels.map { it.id })
        }.use { assertEquals(Scheme.dark.surface, it.pixel(90, 30)) }
        assertEquals(listOf(0, 1, 2, 3), calls)
    }

    @Test fun drawingOnlyTransformsCanExposeRowsOutsideTheInputClip() {
        val outer = Rect(0.0, 0.0, 180.0, 60.0)
        val page = outer.copy(h = 240.0)
        val translated = Affine.translation(0.0, -120.0)
        val rotated = Affine.translation(180.0, 180.0) * Affine.rotation(kotlin.math.PI)
        for (transform in listOf(translated, rotated)) {
            fun draw(observer: LayoutObserver?): ByteArray {
                val targets = mutableListOf<Hit>()
                val image = offscreen(180, 60) { sink ->
                    val live = Scene(sink, theme.palette.colors(), 1.0, targets, null, null)
                    val descriptions = live.describeControls {
                        live.inside(outer) {
                            live.transformed(transform) {
                                UiState().paint(live, page, theme, observer) {
                                    repeat(4) { i ->
                                        val colors = if (i == 2) Scheme.dark else Scheme.light
                                        themed(theme.copy(palette = colors)) {
                                            panel("panel.$i", padding = Space.NONE, size = Size(height = 60.0)) {
                                                button("action.$i", "", ButtonStyle.QUIET) {}
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    assertEquals(listOf("action.0"), targets.map { it.id })
                    assertEquals(listOf("action.0"), descriptions.map { it.id })
                }
                return image.use {
                    assertEquals(Scheme.dark.surface, it.pixel(90, 30))
                    it.copyRgba()
                }
            }
            assertTrue(draw(Trace()).contentEquals(draw(null)), "transform=$transform")
        }
    }

    @Test fun scrollingDuringExitCanRevealAPreviouslyOffscreenPartOfTheRetainedImage() {
        var now = 0L
        val ui = UiState(MotionClock { now })
        val view = Rect(0.0, 0.0, 180.0, 80.0)
        fun draw(visible: Boolean): Rgba {
            hits.clear()
            return offscreen(180, 80) { sink ->
                val live = Scene(sink, theme.palette.colors(), 1.0, hits, null, null)
                ui.paint(live, view, theme) {
                    custom("space", Size(height = 300.0)) {}
                    animatedVisibility("sheet", visible, exit = fadeOut(100)) {
                        button("open", "Open", ButtonStyle.PRIMARY, size = Size(height = 40.0)) {}
                    }
                }
            }.use { it.pixel(12, 60) }
        }
        try {
            assertEquals(theme.palette.background, draw(true))
            assertTrue(ui.scroll.scrollTo(ui.scroll.maximum))
            assertEquals(theme.palette.accent, draw(false))
            assertFalse(hits.any { it.id == "open" })
            now = 120
            assertEquals(theme.palette.background, draw(false))
        } finally { ui.clear() }
    }

    @Test fun aFractionalClipKeepsAntialiasingAndInkBeyondTheNominalBox() {
        val style = Theme(false, icons = IconStyle(120.0, 45.0))
        val ui = UiState()
        fun compare(height: Double, delta: Double, item: Ui.(Int) -> Unit) {
            val outer = Rect(5.0, 8.25, 166.0, 2 * height)
            val page = Rect(0.0, -(2 * height + delta), 180.0, 6 * height)
            fun draw(observer: LayoutObserver?) = offscreen(225, ((outer.bottom + 2) * 1.25).toInt(), 1.25) { sink ->
                val live = Scene(sink, style.palette.colors(), 1.25, mutableListOf(), null, null)
                live.inside(outer) {
                    ui.paint(live, page, style, observer) { repeat(6) { item(it) } }
                }
            }.use { it.copyRgba() }
            assertTrue(draw(Trace()).contentEquals(draw(null)), "height=$height delta=$delta")
        }
        compare(40.0, .1) { button("b$it", "Open", ButtonStyle.PRIMARY, size = Size(height = 40.0)) {} }
        compare(28.0, 1.0) { text("t$it", if (it % 2 == 0) "你好" else "Çg", TextStyle(28.0, 28.0)) }
        compare(120.0, 1.0) { iconButton("i$it", Icon.SUN, "Sun", size = Size(height = 120.0)) {} }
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
