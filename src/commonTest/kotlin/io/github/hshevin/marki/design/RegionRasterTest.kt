package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class RegionRasterTest {
    private class Result(val pixels: ByteArray, val controls: List<ControlInfo>, val measurements: Int)
    private val fonts = Any()
    private val count = stateOf(1)
    private var background = Theme(false)
    private var showExtra = false

    private fun draw(page: UiState, width: Int, height: Int): Result {
        var measurements = 0
        lateinit var controls: List<ControlInfo>
        val pixels = offscreen(width, height, 1.25) { native ->
            val canvas = object : Canvas by native, TextMeasurementCanvas {
                override val textMeasurementKey = fonts
                override fun labelWidth(words: String, size: Double, strong: Boolean): Double? {
                    measurements++
                    return native.labelWidth(words, size, strong)
                }
            }
            val scene = Scene(canvas, background.palette.colors(), 1.25, mutableListOf(), null, null)
            val area = Rect(0.0, 0.0, width / 1.25, height / 1.25)
            controls = scene.describeControls {
                page.paint(scene, area, background) {
                    region("top", Unit) {
                        button("add", "Print " + count.value) { count.value++ }
                    }
                    region("reading", Unit) {
                        panel("body") {
                            text("copy", "A long line with spaces and fallback 字体，".repeat(3))
                            button("done", "Done") {}
                        }
                    }
                    if (showExtra) custom("extra", Size(height = 380.0)) {}
                }
            }
        }.use { it.copyRgba() }
        return Result(pixels, controls, measurements)
    }

    @Test fun nativePixelsAndSemanticsMatchColdLayoutThroughWidthThemeAndScrollbarChanges() {
        val page = UiState()
        fun compare(width: Int, height: Int): Int {
            val retained = draw(page, width, height)
            val fresh = draw(UiState(), width, height)
            assertContentEquals(fresh.pixels, retained.pixels)
            assertEquals(fresh.controls, retained.controls)
            assertTrue(fresh.measurements > 0)
            assertEquals(0, count.observerCount)
            return retained.measurements
        }
        assertTrue(compare(450, 380) > 0)
        assertEquals(0, compare(450, 380))
        count.value++
        assertTrue(compare(450, 380) > 0)
        showExtra = true
        compare(450, 380)
        assertEquals(0, compare(450, 380))
        compare(190, 260)
        showExtra = false
        compare(190, 620)
        background = Theme(true).withDensity(Density.COMPACT)
        compare(245, 340)
        assertEquals(0, compare(245, 340))
        page.clear()
        assertTrue(compare(245, 340) > 0)
    }
}
