package io.github.hshevin.marki.drawing

import io.github.hshevin.marki.*
import kotlin.test.*

class GradientTest {
    private val red = Rgba(255, 0, 0)
    private val green = Rgba(0, 255, 0)
    private val blue = Rgba(0, 0, 255)
    private val box = Rect(0.0, 0.0, 100.0, 40.0)
    private val linear = LinearGradient(Pt.ZERO, Pt(100.0, 0.0),
        listOf(GradientStop(.1, red), GradientStop(.5, green), GradientStop(.9, blue)))

    @Test fun linearStopsClampOnBothSidesAcrossDeviceScales() {
        for (scale in listOf(1.0, 1.25, 2.0)) {
            offscreen((100 * scale).toInt(), (40 * scale).toInt(), scale) { canvas ->
                canvas.fill(box, linear)
            }.use { image ->
                fun at(x: Int) = image.pixel((x * scale).toInt(), 15)
                assertTrue(at(4).r > 248, "start ${at(4)}")
                assertTrue(at(50).g > 242, "middle ${at(50)}")
                assertTrue(at(96).b > 248, "end ${at(96)}")
                assertTrue(at(30).let { it.r in 106..150 && it.g in 106..150 && it.b < 8 && it.a == 255 }, "mix ${at(30)}")
            }
        }
    }

    @Test fun radialAlphaPathHoleAndTransformAreLocalAndRestoreTheCanvas() {
        val halo = RadialGradient(Pt(20.0, 20.0), 20.0, red, red.withAlpha(0))
        val mask = VectorPath(FillRule.EVEN_ODD) {
            moveTo(Pt.ZERO); lineTo(Pt(40.0, 0.0)); lineTo(Pt(40.0, 40.0)); lineTo(Pt(0.0, 40.0)); close()
            moveTo(Pt(24.0, 10.0)); lineTo(Pt(35.0, 10.0)); lineTo(Pt(35.0, 30.0)); lineTo(Pt(24.0, 30.0)); close()
        }
        offscreen(120, 80) { canvas ->
            val scene = Scene(canvas, palette, 1.0, mutableListOf(), null, null)
            scene.transformed(Affine.translation(10.0, 10.0) * Affine.scale(2.0, 1.0)) {
                scene.fill(mask, halo)
            }
            scene.fill(Rect(99.0, 10.0, 5.0, 5.0), blue)
        }.use { image ->
            assertTrue(image.pixel(50, 30).a > 230)
            assertTrue(image.pixel(30, 30).a in 110..150)
            assertTrue(image.pixel(50, 20).a in 110..150)
            assertEquals(0, image.pixel(70, 30).a)
            assertEquals(0, image.pixel(10, 10).a)
            assertEquals(0, image.pixel(4, 30).a)
            assertEquals(blue, image.pixel(100, 11))
        }
    }

    @Test fun modalReplayAndPartialRepaintUseTheOriginalAxisAndClip() {
        OffscreenBuffer(100, 40).use { buffer ->
            lateinit var expired: Canvas
            buffer.paint { canvas -> canvas.fill(box, blue) }
            buffer.paint(Rect(10.0, 0.0, 60.0, 40.0)) { canvas ->
                expired = canvas
                val modal = ModalCanvas(canvas, Rect(20.0, 0.0, 70.0, 40.0), Pt.ZERO)
                modal.sink.fill(box, linear)
                modal.seal()
                modal.submit(canvas)
                modal.discard()
            }
            assertFailsWith<IllegalStateException> { expired.fill(box, linear) }
            buffer.finish().use {
                assertEquals(blue, it.pixel(15, 20))
                assertTrue(it.pixel(50, 20).g > 242)
                assertEquals(blue, it.pixel(73, 20))
            }
        }
    }

    @Test fun rejectDegenerateGeometryAndTakeAStableCopyOfTheStops() {
        val stops = linear.stops.toMutableList()
        val gradient = RadialGradient(Pt.ZERO, 5.0, stops)
        stops.clear()
        assertEquals(3, gradient.stops.size)
        assertFailsWith<IllegalArgumentException> { LinearGradient(Pt.ZERO, Pt.ZERO, red, blue) }
        assertFailsWith<IllegalArgumentException> { RadialGradient(Pt.ZERO, Double.NaN, red, blue) }
        assertFailsWith<IllegalArgumentException> { RadialGradient(Pt.ZERO, 2.0, emptyList()) }
        assertFailsWith<IllegalArgumentException> { GradientStop(1.01, red) }
        assertFailsWith<IllegalArgumentException> { RadialGradient(Pt.ZERO, 2.0, linear.stops.reversed()) }
    }
}
