package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class ViewportUnboundedInkTest {
    private val theme = Theme(false)
    private val view = Rect(0.0, 0.0, 180.0, 32.0)
    private val accent = "A" + "\u0301".repeat(20)

    private fun compare(page: Rect, message: String, body: Ui.() -> Unit) {
        fun pixels(observer: LayoutObserver?) = offscreen(180, 32) { canvas ->
            val scene = Scene(canvas, theme.palette.colors(), 1.0, mutableListOf(), null, null)
            scene.inside(view) { UiState().paint(scene, page, theme, observer, body) }
        }.use { it.copyRgba() }
        val full = pixels(Trace())
        val fast = pixels(null)
        assertTrue(full.contentEquals(fast), message)
    }

    @Test fun stackedMarksCanReachTheViewportFromWellBelowTheGuardLine() {
        for (count in 4..20) compare(view, "marks=$count") {
            custom("space", Size(height = 52.0)) {}
            text("t", "A" + "\u0301".repeat(count), overflow = Overflow.ERROR)
        }
    }

    @Test fun buttonsAndTextMatchFullPixelsAcrossBothEdgesAndEmbeddedLineBreaks() {
        val words = listOf(accent, "A" + "\u0323".repeat(20), "A" + "\u0300\u0301\u0302".repeat(10),
            "A" + "\u0304".repeat(80), "A" + "\u0f71".repeat(16), "A" + "\u0f72".repeat(16),
            "A" + "\u05b1".repeat(16), "A" + "\u0652".repeat(16), "A" + "\u2028B".repeat(12),
            "A" + "\u2029B".repeat(12), "A" + "\rB".repeat(12), "Test")
        val offsets = listOf(-168.0, -166.0, -160.0, -148.0, -120.0, -270.0, -285.0, -320.0, -348.0)
        for ((i, word) in words.withIndex()) for (button in listOf(false, true)) for (y in offsets) {
            compare(view.copy(y = y, h = 580.0), "word=$i button=$button y=$y") {
                custom("space", Size(height = 220.0)) {}
                if (button) button("action", word, ButtonStyle.QUIET, size = Size(height = 22.0)) {}
                else text("t", word, overflow = Overflow.ERROR)
            }
        }
    }

    @Test fun aCustomNativeFallbackCanHaveInkOutsideItsPlaceholderBox() {
        val host = NativeViewHost { fail("Offscreen painting cannot create a platform child") }
        try {
            for (blank in listOf(false, true)) {
                var calls = 0
                compare(view, "useName=$blank") {
                    custom("space", Size(height = 52.0)) {}
                    nativeView("child", if (blank) accent else "View", host, Size(height = 22.0)) {
                        calls++
                        if (blank) "" else accent
                    }
                }
                assertEquals(2, calls)
            }
        } finally { host.close() }
    }

    @Test fun exceptionalLinesMergeInOrderWithoutRepaintingOrScanningTheOrdinaryLines() {
        val special = listOf(2, 2049, 4091)
        val lines = List(4096) { if (it in special) "$it$accent" else "Line $it" }
        val text = lines.joinToString("\r\n")
        val canvas = MeasuredCanvas()
        val area = view.copy(h = 3 * theme.type.body.lineHeight)
        val ui = UiState()
        val scene = Scene(canvas, theme.palette.colors(), 1.0, mutableListOf(), null, null)
        val reads = mutableListOf<Int>()
        val tracked = object : AbstractList<String>() {
            override val size = lines.size
            override fun get(index: Int): String {
                reads += index
                return lines[index]
            }
        }
        val style = theme.type.body
        val probe = Node("probe", "Text", theme, Size.Natural, unboundedInk = true, draw = { _, box, bg ->
            paragraph("probe", tracked, box, style, theme.palette.text, bg, Overflow.ERROR, special)
        })
        fun paint(observer: LayoutObserver?) = scene.describeControls {
            canvas.recording.labels.clear()
            ui.paint(scene, area, theme, observer) { text("doc", text, overflow = Overflow.ERROR) }
        }
        for (first in listOf(0, 2048, 4093)) {
            ui.scroll.scrollTo(first * theme.type.body.lineHeight)
            val controls = paint(null)
            assertEquals(text, controls.single { it.id == "doc" }.name)
            val expected = lines.indices.filter { it in first - 1..first + 3 || it in special }
            assertEquals(expected.map { lines[it] }, canvas.recording.labels, "first=$first")
            val trace = Trace()
            assertEquals(controls, paint(trace))
            assertEquals(lines, canvas.recording.labels)
            assertEquals(lines.size, trace.labels.size)
            reads.clear()
            probe.arrange(area.copy(y = -first * style.lineHeight, h = lines.size * style.lineHeight))
            Frame(scene, ui, area, null).paint(probe, null, theme.palette.background)
            assertEquals(expected, reads)
            println("mixed paragraph first=$first total=${lines.size} reads=${reads.size}")
        }
    }

    @Test fun wrappingRecomputesTheIndicesOfExceptionalLines() {
        val ui = UiState()
        val canvas = MeasuredCanvas()
        val scene = Scene(canvas, theme.palette.colors(), 1.0, mutableListOf(), null, null)
        val counts = mutableSetOf<Int>()
        for (width in listOf(120.0, 360.0, 120.0)) {
            fun words(observer: LayoutObserver?): List<String> {
                canvas.recording.labels.clear()
                ui.paint(scene, view.copy(w = width), theme, observer) {
                    custom("gap", Size(height = 128.0)) {}
                    text("wrapped", "word ".repeat(42) + accent)
                }
                return canvas.recording.labels.toList()
            }
            val full = words(Trace())
            counts += full.size
            assertTrue(full.last().endsWith(accent))
            assertEquals(listOf(full.last()), words(null))
        }
        assertEquals(2, counts.size)
    }

    @Test fun offscreenComplexLabelsDoNotExposeHiddenControlsOrInvalidateOrdinarySiblingRanges() {
        val field = TextField("field", "Plain", "Original")
        val search = TextField("search", "Search$accent")
        val secret = TextField("secret", "Password", accent, password = true)
        val hits = mutableListOf<Hit>()
        val canvas = MeasuredCanvas()
        val scene = Scene(canvas, theme.palette.colors(), 1.0, hits, null, null)
        val ui = UiState()
        fun draw(observer: LayoutObserver? = null) = scene.describeControls {
            hits.clear()
            canvas.recording.labels.clear()
            ui.paint(scene, view, theme, observer) {
                button("visible", "Visible", size = Size(height = 32.0)) {}
                custom("gap", Size(height = 128.0)) {}
                repeat(128) { i -> button("ordinary.$i", "Ordinary $i") {} }
                column("hidden") {
                    title("title", "Title$accent")
                    text("text", "Text$accent")
                    button("button", "Button$accent") {}
                    menuButton("menu", "Menu$accent") { emptyList() }
                    switch("toggle", "Toggle$accent", false) {}
                    textField(field)
                    searchField(search)
                    textField(secret)
                }
            }
        }
        val expected = listOf("Visible", "Title$accent", "Text$accent", "Button$accent",
            "Menu$accent", "Toggle$accent", "Search$accent")
        val controls = draw()
        val targets = hits.map { it.id }
        assertEquals(expected, canvas.recording.labels)
        assertEquals(listOf("visible"), controls.filter { it.role != Role.SCROLL_BAR }.map { it.id })
        assertEquals(listOf("visible"), hits.filter { it.role == Role.BUTTON }.map { it.id })
        assertTrue(field.update("Field$accent"))
        assertEquals(controls, draw())
        assertEquals(expected.dropLast(1) + listOf("Field$accent", "Search$accent"), canvas.recording.labels)
        assertEquals(controls, draw(Trace()))
        assertEquals(targets, hits.map { it.id })
        assertEquals(137, canvas.recording.labels.size)
        assertEquals("•".repeat(accent.length), canvas.recording.labels.last())
        assertTrue(field.update("Original"))
        assertEquals(controls, draw())
        assertEquals(expected, canvas.recording.labels)
    }
}
