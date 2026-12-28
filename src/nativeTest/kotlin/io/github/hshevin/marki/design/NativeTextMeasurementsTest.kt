package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.math.ceil
import kotlin.test.*

class NativeTextMeasurementsTest {
    private class Meter(private val system: Canvas, cache: Boolean) : Canvas by system, TextMeasurementCanvas {
        override val textMeasurementKey = if (cache) (system as TextMeasurementCanvas).textMeasurementKey else null
        var calls = 0
        val lines = mutableListOf<Pair<String, Rect>>()

        override fun labelWidth(words: String, size: Double, strong: Boolean): Double? {
            calls++
            return system.labelWidth(words, size, strong)
        }

        override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {
            lines += words to box
            system.text(words, box, size, color, strong, center)
        }
    }

    private val theme = Theme(false)
    private val body = "Open  文件  café e\u0301  🌊  iiii WWWW  👩‍💻  한국어  かな  更多内容  "
    private val heading = "End truncation · 带尾部省略的标题 · WWWW…"
    private class Frame(val calls: Int, val lines: List<Pair<String, Rect>>, val pixels: ByteArray)

    private fun render(ui: UiState, scale: Double, width: Double, reuse: Boolean): Frame {
        var calls = 0
        val lines = mutableListOf<Pair<String, Rect>>()
        val pixels = offscreen((width * scale).toInt(), (272 * scale).toInt(), scale) { canvas ->
            val meter = Meter(canvas, reuse)
            if (reuse) assertNotNull(meter.textMeasurementKey)
            val scene = Scene(meter, theme.palette.colors(), scale, mutableListOf(), null, null)
            ui.paint(scene, Rect(0.0, 0.0, width, 272.0), theme) {
                title("heading", heading)
                text("summary", body, overflow = Overflow.ELLIPSIS)
                text("body", body)
                text("bold", body, style = TextStyle(14.25, 23.0, Weight.BOLD))
                row("actions") {
                    button("save", "Save") {}
                    button("saveAgain", "Save") {}
                }
                switch("toggle", "自动保存", true) {}
            }
            calls = meter.calls
            lines += meter.lines
        }.use { it.copyRgba() }
        return Frame(calls, lines, pixels)
    }

    @Test fun cachedWrapAndNativeTailTruncationMatchUncachedGeometryAndEveryPixel() {
        val ui = UiState()
        for ((scale, width) in listOf(1.0 to 164.0, 1.25 to 216.0, 2.0 to 360.0)) {
            val reference = render(UiState(), scale, width, false)
            val cold = render(ui, scale, width, true)
            val hot = render(ui, scale, width, true)
            assertTrue(cold.calls in 1 until reference.calls)
            assertEquals(0, hot.calls)
            assertTrue(reference.lines.size > 7)
            assertEquals(heading, reference.lines.first().first)
            for (frame in listOf(cold, hot)) {
                assertEquals(reference.lines, frame.lines)
                assertContentEquals(reference.pixels, frame.pixels)
            }
            println("NativeTextMeasurements scale=$scale width=$width labels=${hot.lines.size} " +
                "uncached=${reference.calls} cold=${cold.calls} hot=${hot.calls} entries=${ui.textMeasurements.count}")
        }
    }

    @Test fun oneAdvancePerControlGivesAnExactColdHotAndEditedHitRate() {
        val titles = MutableList(12) { "Document $it" }
        val ui = UiState()
        fun render(reuse: Boolean): Int {
            var calls = 0
            offscreen(320, 240) { canvas ->
                val meter = Meter(canvas, reuse)
                val scene = Scene(meter, theme.palette.colors(), 1.0, mutableListOf(), null, null)
                ui.paint(scene, Rect(0.0, 0.0, 320.0, 240.0), theme) {
                    for ((index, name) in titles.withIndex()) {
                        title("name.$index", name)
                        text("state.$index", if (index % 2 == 0) "Draft" else "Published", overflow = Overflow.ELLIPSIS)
                        button("open.$index", "Open") {}
                        switch("pin.$index", "Pinned", false) {}
                    }
                }
                calls = meter.calls
            }.close()
            return calls
        }
        val requests = render(false)
        val cold = render(true)
        val hot = render(true)
        titles[0] = "Renamed"
        val edited = render(true)
        assertEquals(48, requests)
        assertEquals(16, cold)
        assertEquals(0, hot)
        assertEquals(1, edited)
        println("NativeTextMeasurements requests=$requests coldCalls=$cold hotCalls=$hot editedCalls=$edited")
    }

    @Test fun styleAndWhitespaceMatchTheSystemIncludingCeilAndSingleLineRules() {
        val samples = listOf("iii", "WWW", "A  ", "X\nY", "同一文字", "e\u0301", "👨‍👩‍👧", "العربية")
        val cache = TextMeasurements()
        offscreen(180, 100) { canvas ->
            val meter = Meter(canvas, true)
            val scene = Scene(meter, theme.palette.colors(), 1.0, mutableListOf(), null, null)
            val expected = Scene(canvas, theme.palette.colors(), 1.0, mutableListOf(), null, null)
            for (style in listOf(theme.type.body, TextStyle(14.0, 24.0, Weight.BOLD), TextStyle(14.125, 22.0))) {
                cache.within(scene, null) {
                    for (text in samples) {
                        val raw = assertNotNull(expected.labelWidth(text, style.size, style.strong))
                        val before = meter.calls
                        repeat(2) { assertEquals(ceil(raw), scene.measure(text, style)) }
                        assertEquals(before + 1, meter.calls)
                    }
                }
            }
        }.close()
    }
}
