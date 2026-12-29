package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.math.ceil
import kotlin.test.*

class TextMeasurementsTest {
    private class Meter(val output: TestCanvas = TestCanvas()) : Canvas by output, TextMeasurementCanvas {
        override var textMeasurementKey: Any? = Any()
        var factor = 1.0
        var calls = 0
        var unavailable: String? = null

        override fun labelWidth(words: String, size: Double, strong: Boolean, italic: Boolean): Double? =
            labelWidth(words, size, strong)?.plus(if (italic) 4.0 else 0.0)

        override fun labelWidth(words: String, size: Double, strong: Boolean): Double? {
            calls++
            if (unavailable == words) return null
            val units = words.sumOf { if (it == 'i') .25 else if (it == 'W') 1.0 else .5 }
            return units * size * factor + if (strong) 1.25 else 0.0
        }
    }

    private val theme = Theme(false)
    private lateinit var meter: Meter
    private lateinit var ui: UiState

    @BeforeTest fun freshRegion() {
        meter = Meter()
        ui = UiState()
    }

    private val bounds = Rect(0.0, 0.0, 200.0, 500.0)
    private fun scene(canvas: Canvas = meter, scale: Double = 1.0) =
        Scene(canvas, theme.palette.colors(), scale, mutableListOf(), null, null)

    @Test fun ordinaryComponentsReuseAdvancesAcrossNewScenesButStillDraw() {
        fun render() {
            ui.paint(scene(), bounds, theme) {
                repeat(8) { i ->
                    title("title.$i", "Heading")
                    button("save.$i", "Save") {}
                    switch("send.$i", "Send", false) {}
                    text("summary.$i", "Summary", overflow = Overflow.ELLIPSIS)
                }
            }
        }
        render()
        assertEquals(4, meter.calls)
        val painted = meter.output.labels.toList()
        assertTrue(painted.isNotEmpty())
        meter.output.labels.clear()
        render()
        assertEquals(4, meter.calls)
        assertEquals(painted, meter.output.labels)
        assertEquals(4, ui.textMeasurements.count)
        ui.clear()
        assertEquals(0, ui.textMeasurements.count)
        render()
        assertEquals(8, meter.calls)
    }

    @Test fun originalConstructorAndCopySignaturesRetainTheirDefaultsAndPreserveSlant() {
        val constructor: (Double, Double, Weight) -> TextStyle = ::TextStyle
        val upright = constructor(14.0, 22.0, Weight.REGULAR)
        assertEquals(TextStyle(14.0, 22.0), upright.copy())
        val slanted = upright.copy(italic = true)
        val copy: (Double, Double, Weight) -> TextStyle = slanted::copy
        assertTrue(copy(14.0, 24.0, Weight.BOLD).italic)
        assertTrue(slanted.copy(lineHeight = 28.0).italic)
        assertFalse(slanted.copy(italic = false).italic)
    }

    @Test fun slantAndWeightAreIndependentAcrossCachedMeasurementsAndLines() {
        val drawing = scene()
        val cache = ui.textMeasurements
        cache.within(drawing, null) {
            for (pass in 1..2) {
                for (bold in listOf(false, true)) for (italic in listOf(false, true)) {
                    val style = TextStyle(14.0, 18.0, if (bold) Weight.BOLD else Weight.REGULAR, italic)
                    val expected = 14.0 + (if (bold) 2 else 0) + (if (italic) 4 else 0)
                    assertEquals(expected, drawing.measure("ab", style))
                    val result = assertNotNull(cache.lookup(drawing, "ab", style))
                    if (pass == 1) result.remember(100.0, intArrayOf(expected.toInt()))
                    else assertEquals(expected.toInt(), result.breaks(100.0)?.single())
                }
            }
        }
        assertEquals(4, meter.calls)
        assertEquals(4, cache.count)
    }

    @Test fun exactKeysIncludeTextFaceScaleAndEnvironmentButNotLineSpacing() {
        val cache = ui.textMeasurements
        fun measure(value: String, size: Double = 14.0, lineHeight: Double = 24.0, weight: Weight = Weight.REGULAR,
                    scale: Double = 1.0, canvas: Canvas = meter): Double {
            val drawing = scene(canvas, scale)
            var result = -1.0
            cache.within(drawing, null) { result = drawing.measure(value, TextStyle(size, lineHeight, weight)) }
            return result
        }
        assertEquals("Ai".hashCode(), "BJ".hashCode())
        assertEquals(11.0, measure("Ai"))
        assertEquals(14.0, measure("BJ"))
        assertEquals(2, meter.calls)
        assertEquals(14.0, measure("BJ", lineHeight = 40.0))
        assertEquals(2, meter.calls)
        assertEquals(15.0, measure("BJ", size = 14.01))
        assertEquals(16.0, measure("BJ", weight = Weight.BOLD))
        assertEquals(4, meter.calls)
        val old = cache.environment
        assertEquals(14.0, measure("BJ", scale = 1.25))
        assertNotEquals(old, cache.environment)
        meter.factor = 2.0
        meter.textMeasurementKey = Any()
        assertEquals(28.0, measure("BJ", scale = 1.25))
        assertEquals(6, meter.calls)
        val other = Meter().apply { factor = 3.0 }
        assertEquals(42.0, measure("BJ", scale = 1.25, canvas = other))
        assertEquals(1, other.calls)
        assertEquals(1, cache.count)
        // Delegating Canvas alone cannot promise stable metrics.
        val unknown = object : Canvas by other {}
        assertEquals(42.0, measure("BJ", canvas = unknown))
        other.factor = .5
        assertEquals(7.0, measure("BJ", canvas = unknown))
        assertNull(cache.environment)
        assertEquals(0, cache.count)
    }

    @Test fun wrappedLinesAreReusedOnlyAtTheRequestedWidthAndKeepTheOriginalSemantics() {
        val value = "开发者  iiii  WWWW  助手👩‍💻  abc  かな  done "
        val actual = Meter()
        val reference = Meter().apply { textMeasurementKey = null }
        fun lines(state: UiState, canvas: Meter, width: Double): List<String> {
            canvas.output.labels.clear()
            val drawing = scene(canvas)
            val descriptions = drawing.describeControls {
                state.paint(drawing, Rect(0.0, 0.0, width, 35.0), theme) { text("p", value) }
            }
            assertEquals(value, descriptions.single { it.id == "p" }.name)
            return canvas.output.labels.toList()
        }
        for (width in listOf(81.0, 80.99, 140.0, 42.0, 340.0)) {
            val expected = lines(UiState(), reference, width)
            assertEquals(expected, lines(ui, actual, width))
            val before = actual.calls
            assertEquals(expected, lines(ui, actual, width))
            assertEquals(before, actual.calls, "Both reflows, including the scrollbar, should be hot at $width")
        }
    }

    @Test fun longParagraphsAndTheirShortSearchProbesBypassTheBoundedCache() {
        val long = "标".repeat(TextMeasurements.MAX_LENGTH + 1)
        ui.paint(scene(), bounds, theme) { text("long", long) }
        assertTrue(meter.calls > 5)
        assertEquals(0, ui.textMeasurements.count)
        ui.paint(scene(), bounds, theme) { text("lines", "a\nb\n".repeat(100)) }
        assertEquals(0, ui.textMeasurements.count)
        val max = long.dropLast(1)
        ui.paint(scene(), bounds, theme) { text("limit", max) }
        assertEquals(1, ui.textMeasurements.count)
        val drawing = scene()
        val keys = List(TextMeasurements.CAPACITY * 10) { "row-$it" }
        ui.textMeasurements.within(drawing, null) {
            for (key in keys) drawing.measure(key, theme.type.body)
        }
        assertEquals(TextMeasurements.CAPACITY, ui.textMeasurements.count)
        val before = meter.calls
        ui.textMeasurements.within(drawing, null) {
            assertEquals(ceil(7.0 * keys.last().length), drawing.measure(keys.last(), theme.type.body))
        }
        assertEquals(before, meter.calls)
    }

    @Test fun aCollidingBucketChecksExactContentAndEvictsItsLeastRecentlyUsedLabel() {
        val keys = List(5) { row ->
            (0..2).joinToString("") { bit -> if ((row shr bit) and 1 == 0) "Ai" else "BJ" }
        }
        assertEquals(1, keys.map { it.hashCode() }.distinct().size)
        val drawing = scene()
        ui.textMeasurements.within(drawing, null) {
            fun measure(index: Int) = drawing.measure(keys[index], theme.type.body)
            repeat(4) { measure(it) }
            assertEquals(32.0, measure(0))
            assertEquals(4, meter.calls)
            measure(4)
            assertEquals(32.0, measure(0))
            assertEquals(5, meter.calls)
            assertEquals(35.0, measure(1))
            assertEquals(6, meter.calls)
        }
        assertEquals(4, ui.textMeasurements.count)
    }

    @Test fun observerAndAllFieldValuesBypassTheCacheEvenForOneCharacter() {
        val password = TextField("pw", "Password", "x", password = true)
        val code = TextField("code", "Code", "7")
        val query = TextField("query", "Search", "q")
        repeat(2) {
            val drawing = scene()
            val controls = drawing.describeControls {
                ui.paint(drawing, bounds, theme, Trace()) {
                    textField(password)
                    textField(code)
                    searchField(query)
                }
            }
            assertNull(controls.single { it.id == "pw" }.value)
        }
        assertEquals(6, meter.calls)
        assertEquals(listOf("•", "7", "q", "•", "7", "q"), meter.output.labels)
        assertEquals(0, ui.textMeasurements.count)
    }

    @Test fun unmeasurableValuesAndAbortedPassesDoNotBecomeStaleHits() {
        val drawing = scene()
        val cache = ui.textMeasurements
        meter.unavailable = "i"
        cache.within(drawing, null) {
            assertEquals(14.0, drawing.measure("i", theme.type.body))
        }
        assertNull(cache.environment)
        meter.unavailable = null
        cache.within(drawing, null) { assertEquals(4.0, drawing.measure("i", theme.type.body)) }
        assertEquals(2, meter.calls)
        assertFailsWith<IllegalStateException> {
            cache.within(drawing, null) {
                drawing.measure("before", theme.type.body)
                error("aborted")
            }
        }
        assertNull(drawing.textMeasurements)
        assertNull(cache.environment)
        assertEquals(0, cache.count)
    }

    @Test fun fractionalWidthsOnEitherSideOfABreakPreserveSpacesAndLineHeight() {
        fun render(width: Double, lineHeight: Double, dark: Boolean): List<String> {
            meter.output.labels.clear()
            ui.paint(scene(), bounds.copy(w = width), Theme(dark)) {
                text("phrase", "ab cd", TextStyle(14.0, lineHeight))
            }
            return meter.output.labels.toList()
        }
        assertEquals(listOf("ab cd"), render(35.0, 22.0, false))
        assertEquals(listOf("ab", "cd"), render(34.999, 22.0, false))
        val before = meter.calls
        assertEquals(listOf("ab cd"), render(35.0, 42.0, true))
        assertEquals(listOf("ab", "cd"), render(34.999, 42.0, true))
        assertEquals(before, meter.calls)
    }

    @Test fun nestedRegionsRestoreTheirOwnCanvasAndNeverMixAnOffscreenLayer() {
        val inner = UiState()
        val other = Meter().apply { factor = 2.0 }
        val drawing = scene()
        val nested = scene(other)
        val face = theme.type.body
        ui.textMeasurements.within(drawing, null) {
            assertEquals(14.0, drawing.measure("W", face))
            inner.textMeasurements.within(nested, null) {
                assertEquals(28.0, nested.measure("W", face))
                assertNull(drawing.textMeasurements)
            }
            drawing.groupLayer(bounds, null, other) {
                assertNull(drawing.textMeasurements)
                assertEquals(28.0, drawing.measure("W", face))
            }
            assertEquals(14.0, drawing.measure("W", face))
        }
        assertNull(drawing.textMeasurements)
        assertEquals(1, meter.calls)
        assertEquals(2, other.calls)
    }

    @Test fun anIndirectlyReentrantPreviewCannotOverwriteTheOuterEnvironment() {
        val intermediate = TextMeasurements()
        val alternate = Meter().apply { factor = 2.0 }
        val outer = scene()
        val inner = scene(alternate)
        val a = ui.textMeasurements
        val face = theme.type.body
        a.within(outer, null) {
            assertEquals(14.0, outer.measure("W", face))
            intermediate.within(inner, null) {
                a.within(inner, null) { assertEquals(28.0, inner.measure("W", face)) }
            }
            assertEquals(14.0, outer.measure("W", face))
        }
        assertNull(a.environment)
        assertEquals(0, a.count)
    }

    @Test fun hostMismatchZeroAreaAndSurfaceClosureRetireTheRegionCache() {
        fun host() = Surface(object : SurfacePeer {
            override fun redraw() {}
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit() = null
            override fun copy(text: String) = false
        }, object : SurfaceContent {})
        val first = host()
        val second = host()
        val state = UiState(first, animate = false)
        fun render(surface: Surface, width: Double = bounds.w) {
            val drawing = scene()
            surface.describe(drawing, bounds) {
                state.paint(drawing, bounds.copy(w = width), theme) { title("heading", "Hello") }
            }
        }
        try {
            render(first)
            render(first)
            assertEquals(1, meter.calls)
            render(second)
            assertNull(state.textMeasurements.environment)
            assertEquals(0, state.textMeasurements.count)
            render(first)
            assertEquals(3, meter.calls)
            render(first, 0.0)
            assertEquals(0, state.textMeasurements.count)
            render(first)
            assertEquals(1, state.textMeasurements.count)
            first.close()
            assertEquals(0, state.textMeasurements.count)
            assertNull(state.textMeasurements.environment)
        } finally {
            first.close()
            second.close()
        }
    }
}
