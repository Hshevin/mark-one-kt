package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

internal class MeasuredCanvas(val recording: TestCanvas = TestCanvas()) : Canvas by recording {
    val calls = mutableListOf<Triple<String, Double, Boolean>>()
    override fun labelWidth(words: String, size: Double, strong: Boolean): Double {
        calls += Triple(words, size, strong)
        return words.sumOf { if (it == 'i') 0.25 else if (it == 'W') 1.0 else 0.65 } * size
    }
}

internal class Trace : LayoutObserver {
    val items = mutableListOf<Placement>()
    val labels = mutableListOf<LabelMetrics>()
    override fun placed(item: Placement) { items += item }
    override fun label(item: LabelMetrics) { labels += item }
    operator fun get(id: String) = items.single { it.id == id }.bounds
}

class LayoutTest {
    private val canvas = MeasuredCanvas()
    private val colors = Scheme.light
    private val hits = mutableListOf<Hit>()
    private val scene = Scene(canvas, colors, 1.25, hits, null, null)
    private val ui = UiState()
    private val search = TextField("search", "Search")

    private fun render(width: Double, height: Double = 400.0, body: Ui.() -> Unit) = Trace().also {
        hits.clear()
        ui.paint(scene, Rect(17.0, 21.0, width, height), Theme(false), it, body)
        assertEquals(0, canvas.recording.depth)
    }

    @Test fun textAreaPreservesBlankLinesAndMarksHiddenContent() {
        val field = TextField("body", "Message", "a\r\n\n\tb\n", multiline = true, readOnly = true)
        val trace = render(240.0) { textArea(field, rows = 3) }
        assertEquals(listOf("a", "\tb…"), canvas.recording.labels)
        assertEquals(2 * trace.labels.first().style.lineHeight,
            trace.labels.last().bounds.y - trace.labels.first().bounds.y)
        canvas.recording.labels.clear()
        val full = render(240.0) { textArea(field) }
        assertEquals(listOf("a", "\tb"), canvas.recording.labels)
        assertTrue(full["body"].h > trace["body"].h)
        canvas.recording.labels.clear()
        render(240.0) { textArea(TextField("empty", "Placeholder", multiline = true)) }
        assertEquals(listOf("Placeholder"), canvas.recording.labels)
        assertFailsWith<IllegalArgumentException> { render(240.0) { textArea(search) } }
        assertFailsWith<IllegalArgumentException> { render(240.0) { textArea(field, rows = 0) } }
        assertFailsWith<IllegalArgumentException> { render(240.0) { textField(field) } }
    }

    @Test fun textAreaWrapsWordsCjkAndWholeEmojiEvenAtTinyWidths() {
        val style = Theme(false).type.body
        fun first(value: String, width: Double) = value.take(scene.areaLineEnd(value, 0, width, style))
        assertEquals("one ", first("one two", 50.0))
        assertEquals("中文", first("中文かな한글", 20.0))
        for (cluster in listOf("👩🏽‍💻", "🇯🇵", "e\u0301", "❤️", "👍")) {
            assertEquals(cluster, first(cluster + "x", 1.0))
        }
    }

    @Test fun textAreaProbesOnlyVisiblePrefixesOfMultiMegabyteTokens() {
        val field = TextField("paste", "Paste", "W".repeat(3 * 1024 * 1024), multiline = true)
        for (width in listOf(240.0, 240.0, 160.0)) {
            canvas.calls.clear()
            canvas.recording.labels.clear()
            render(width) { textArea(field) }
            assertEquals(4, canvas.recording.labels.size)
            assertTrue(canvas.recording.labels.last().endsWith("…"))
            assertTrue(canvas.calls.size in 1..60)
            assertTrue(canvas.calls.sumOf { it.first.length } < 2048)
        }
    }

    private fun Ui.actions() = toolbar {
        iconButton("back", Icon.BACK, "Back") {}
        title("title", "WWW" + " very long".repeat(10))
        spacer()
        searchField(search)
        button("refresh", "Refresh") {}
    }

    @Test fun responsiveToolbarUsesMatchingFontsAndNeverOverlaps() {
        for (width in listOf(1080.0, 500.0, 340.0, 280.0, 220.0, 160.0)) {
            val trace = render(width) { actions() }
            val items = listOf("back", "title", "search", "refresh").map { trace[it] }
            val bar = trace["toolbar"]
            for ((i, box) in items.withIndex()) {
                assertTrue(box.w > 0 && box.h > 0)
                assertTrue(box.left >= bar.left && box.right <= bar.right + 0.001, "$box in $bar")
                assertTrue(box.top >= bar.top && box.bottom <= bar.bottom + 0.001)
                for (other in items.drop(i + 1)) assertNull(box.intersection(other), "$box and $other at $width")
            }
            assertTrue(trace["search"].w >= Theme(false).sizes.minField - 0.001)
            assertEquals(trace["back"], hits.single { it.id == "back" }.at)
            if (width == 220.0) assertTrue(trace["refresh"].top > trace["back"].bottom)
            if (width == 280.0) assertEquals(trace["search"].centerY, trace["refresh"].centerY)
        }
        assertTrue(canvas.calls.any { it.first.startsWith("WWW") && it.second == 22.0 && it.third })
        assertTrue(canvas.calls.any { it == Triple("Refresh", 13.0, true) })
    }

    @Test fun widthsDependOnNativeAdvancesAndNotCharacterCount() {
        val trace = render(400.0) {
            row("row") {
                button("small", "iiiiii") {}
                button("large", "WWWWWW") {}
            }
        }
        assertTrue(trace["large"].w > trace["small"].w)
    }

    @Test fun surplusRedistributesAfterAMaximumAndHonorsCrossAxis() {
        val trace = render(500.0) {
            row("row", gap = Space.NONE, align = Align.END, size = Size(height = 80.0)) {
                custom("a", Size(maxWidth = 80.0, height = 20.0, weight = 1.0)) {}
                custom("b", Size(height = 30.0, weight = 1.0)) {}
                custom("c", Size(height = 40.0, weight = 3.0)) {}
            }
        }
        assertEquals(80.0, trace["a"].w, 0.01)
        assertEquals(105.0, trace["b"].w, 0.01)
        assertEquals(315.0, trace["c"].w, 0.01)
        assertEquals(trace["row"].bottom, trace["a"].bottom)
        assertEquals(trace["b"].bottom, trace["c"].bottom)
        assertFailsWith<IllegalArgumentException> { Size(width = 40.0, minWidth = 80.0) }
        assertFailsWith<IllegalArgumentException> { Size(weight = Double.NaN) }
    }

    @Test fun bodyWrapsBeforeComputingThePositionOfTheNextRow() {
        val words = "接入界面工具栏中文标题 " + "a short line ".repeat(4)
        val trace = render(150.0) {
            text("help", words)
            button("ok", "OK") {}
        }
        val labels = trace.labels.filter { it.id == "help" }
        assertTrue(labels.size > 1)
        assertTrue(labels.all { it.advance!! <= it.bounds.w })
        assertEquals(labels.size * Theme(false).type.body.lineHeight, trace["help"].h)
        assertEquals(trace["help"].bottom, trace["ok"].top)
    }

    @Test fun aSingleValueMovesIntactAndLongCjkTextDoesNotRemeasureTheWholeSuffix() {
        val trace = render(160.0) {
            row("tokens") {
                custom("colors", Size(width = 108.0, height = 28.0)) {}
                text("hex", "#235CC7", theme.type.caption)
            }
            text("body", "汉字".repeat(800))
        }
        assertTrue(trace["hex"].top >= trace["colors"].bottom)
        val labels = trace.labels.filter { it.id == "body" }
        assertTrue(labels.size > 50 && labels.all { it.advance!! <= it.bounds.w })
        assertTrue(canvas.calls.sumOf { it.first.length } < 40000)
    }

    @Test fun twoEmbeddedRegionsUseIndependentScrollTargetsAndCoordinates() {
        val left = UiState(regionId = "left")
        val right = UiState(regionId = "right")
        val nodes = scene.describeControls {
            for ((index, region) in listOf(left, right).withIndex()) {
                region.paint(scene, Rect(index * 240.0, 18.0, 236.0, 112.0), Theme(false)) {
                    custom("graph.$index", Size(height = 500.0)) {}
                }
            }
        }
        assertEquals(listOf("left.scroll", "right.scroll"), nodes.map { it.id })
        right.wheel(Pt(300.0, 40.0), 0.0, 25.0, false)
        assertEquals(25.0, right.scroll.offset)
        assertEquals(0.0, left.scroll.offset)
    }

    @Test fun localThemeDoesNotReplaceALegacyScenesPaletteOrChangeItsOrigin() {
        class Legacy : Scene(canvas, colors, 2.0, hits, null, null) {
            fun legacy() { item("legacy", Rect(0.0, 0.0, 70.0, 25.0), "Existing", role = Role.BUTTON) {} }
        }
        val old = Legacy()
        val trace = Trace()
        old.legacy()
        old.inside(Rect(20.0, 60.0, 500.0, 300.0)) {
            ui.paint(old, Rect(5.0, 8.0, 400.0, 275.0), Theme(false), trace) {
                themed(Theme(true).withDensity(Density.COMPACT)) {
                    panel("dark") { button("inside", "Save", ButtonStyle.PRIMARY) {} }
                }
                button("outside", "Cancel") {}
            }
        }
        assertSame(colors, old.colors)
        assertSame(colors, scene.colors)
        assertEquals(Pt.ZERO, canvas.recording.origin)
        assertEquals("legacy", hits.first().id)
        assertEquals(trace["inside"].translate(20.0, 60.0), hits.single { it.id == "inside" }.at)
        assertTrue(trace["inside"].h < trace["outside"].h)
        assertEquals(Scheme.dark.onAccent, trace.labels.single { it.id == "inside" }.foreground)
        assertEquals(Scheme.light.text, trace.labels.single { it.id == "outside" }.foreground)
    }

    @Test fun masterDetailStacksAndScrollsAndCustomDrawingStaysLocal() {
        var tapped = false
        fun draw(width: Double) = render(width, 150.0) {
            masterDetail("workspace", master = {
                text("first", "Navigation")
            }) {
                custom("graph", Size(height = 300.0)) { box ->
                    assertEquals(Pt.ZERO, box.topLeft)
                    hit("node", Rect(4.0, 180.0, 50.0, 30.0)) { tapped = true }
                }
            }
        }
        val wide = draw(860.0)
        assertTrue(wide["first"].right < wide["graph"].left)
        val narrow = draw(360.0)
        assertTrue(narrow["first"].bottom < narrow["graph"].top)
        assertTrue(hits.none { it.id == "node" })
        assertTrue(ui.key(Key("pageDown")))
        draw(360.0)
        hits.single { it.id == "node" }.run()
        assertTrue(tapped)
        ui.wheel(Pt(40.0, 70.0), 0.0, -500.0, false)
        assertEquals(0.0, ui.scroll.offset)
    }

    @Test fun passwordDoesNotEnterMeasurementDrawingOrAccessibilityValues() {
        val secret = TextField("secret", "Private", "hidden value", password = true)
        val controls = scene.describeControls { render(400.0) { textField(secret) } }
        assertTrue(controls.single().password)
        assertNull(controls.single().value)
        assertTrue(canvas.calls.none { it.first == secret.text })
        assertEquals("•".repeat(secret.text.length), canvas.recording.labels.single())
        assertFailsWith<IllegalArgumentException> { render(300.0) { searchField(secret) } }
    }

    @Test fun sameFrameMustNotSilentlyPublishAmbiguousIdentities() {
        assertFailsWith<IllegalArgumentException> {
            render(350.0) {
                title("name", "Title")
                row("tools") { button("name", "Open") {} }
            }
        }
    }
}
