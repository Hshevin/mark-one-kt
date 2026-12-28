package io.github.hshevin.marki.drawing

import io.github.hshevin.marki.*
import kotlin.math.PI
import kotlin.test.*

private val red = Rgba(255, 0, 0)
private val green = Rgba(0, 255, 0)
private val blue = Rgba(0, 0, 255)
private val clear = Rgba(0, 0, 0, 0)
private val black = Rgba(0, 0, 0)

private fun VectorPath.Builder.square(start: Double, end: Double, closed: Boolean = true) {
    moveTo(Pt(start, start))
    lineTo(Pt(end, start))
    lineTo(Pt(end, end))
    lineTo(Pt(start, end))
    if (closed) close()
}

private fun rings(rule: FillRule) = VectorPath(rule) {
    square(1.0, 19.0)
    square(6.0, 14.0, false)
}

class GeometryPixelsTest {
    @Test fun fillRulesApplyToOpenContoursAndClips() {
        val even = rings(FillRule.EVEN_ODD)
        val winding = rings(FillRule.NON_ZERO)
        offscreen(44, 44) { canvas ->
            canvas.fill(even, red)
            canvas.transformed(Affine.translation(20.0, 0.0)) { canvas.fill(winding, blue) }
            for ((index, path) in listOf(even, winding).withIndex()) {
                canvas.transformed(Affine.translation(index * 20.0, 20.0)) {
                    canvas.clipped(path) { canvas.fill(Rect(0.0, 0.0, 21.0, 21.0), green) }
                }
            }
        }.use {
            assertEquals(red, it.pixel(3, 3))
            assertEquals(clear, it.pixel(10, 10))
            assertEquals(blue, it.pixel(30, 10))
            assertEquals(green, it.pixel(3, 23))
            assertEquals(clear, it.pixel(10, 30))
            assertEquals(green, it.pixel(30, 30))
            assertEquals(clear, it.pixel(40, 22))
        }
    }

    @Test fun quadraticAndCubicSegmentsStayOpenForStroke() {
        val line = VectorPath {
            moveTo(Pt(4.0, 20.0))
            quadTo(Pt(14.0, 0.0), Pt(24.0, 20.0))
            cubicTo(Pt(24.0, 36.0), Pt(44.0, 36.0), Pt(44.0, 20.0))
        }
        val two = VectorPath { square(6.0, 14.0, false) }
        offscreen(48, 56) { canvas ->
            canvas.stroke(line, red, width = 4.0)
            canvas.transformed(Affine.translation(0.0, 36.0)) { canvas.stroke(two, blue, width = 3.0) }
        }.use {
            assertEquals(red, it.pixel(14, 10))
            assertEquals(red, it.pixel(34, 32))
            assertEquals(clear, it.pixel(14, 20), "stroke must not close the Bézier contour")
            assertEquals(blue, it.pixel(14, 46))
            assertEquals(clear, it.pixel(6, 46))
        }
    }

    @Test fun nestedMasksAndTransformsRestoreAfterExceptionAtEveryDensity() {
        val triangle = VectorPath {
            moveTo(Pt.ZERO)
            lineTo(Pt(32.0, 0.0))
            lineTo(Pt(0.0, 32.0))
            close()
        }
        val mask = VectorPath { square(2.0, 22.0) }
        for (scale in listOf(1.0, 1.25, 2.0)) {
            offscreen((64 * scale).toInt(), (56 * scale).toInt(), scale) { canvas ->
                val targets = mutableListOf<Hit>()
                val scene = Scene(canvas, palette, scale, targets, null, null)
                assertTrue(scene.supportsDrawing)
                assertFailsWith<IllegalStateException> {
                    scene.inside(Rect(4.0, 4.0, 40.0, 44.0)) {
                        scene.transformed(Affine.translation(4.0, 4.0) * Affine.scale(1.5)) {
                            scene.clipped(triangle) {
                                canvas.save()
                                try {
                                    canvas.clip(Rect(4.0, 0.0, 24.0, 19.0))
                                    scene.clipped(mask) {
                                        scene.fill(Rect(0.0, 0.0, 36.0, 36.0), red)
                                        error("stop")
                                    }
                                } finally { canvas.restore() }
                            }
                        }
                    }
                }
                scene.fill(Rect(0.0, 0.0, 4.0, 4.0), blue)
                scene.inside(Rect(48.0, 4.0, 16.0, 16.0)) {
                    scene.fill(Rect(0.0, 0.0, 8.0, 8.0), green)
                    scene.hit("after", Rect(1.0, 1.0, 5.0, 5.0)) {}
                }
                assertEquals(Rect(49.0, 5.0, 5.0, 5.0), targets.single().at)
            }.use { frame ->
                fun at(x: Int, y: Int) = frame.pixel((x * scale).toInt(), (y * scale).toInt())
                assertEquals(blue, at(1, 1))
                assertEquals(green, at(51, 6))
                assertEquals(clear, at(10, 14))
                assertEquals(red, at(18, 16))
                assertEquals(clear, at(37, 35), "triangle excludes bottom right at $scale")
                assertEquals(clear, at(16, 39), "rectangle excludes bottom at $scale")
                assertEquals(clear, at(37, 9), "inner mask excludes top at $scale")
            }
        }
    }

    @Test fun rotationShearReflectionAndLocalTranslationUseTheCurrentCoordinateSystem() {
        val box = Rect(0.0, 0.0, 8.0, 4.0)
        offscreen(64, 64) { canvas ->
            canvas.transformed(Affine.translation(24.0, 0.0) * Affine.rotation(PI / 2)) {
                canvas.translate(4.0, 6.0)
                canvas.fill(box, red)
            }
            canvas.transformed(Affine(a = -2.0, d = 2.0, tx = 60.0, ty = 8.0)) { canvas.fill(box, blue) }
            canvas.transformed(Affine(c = 1.0, tx = 4.0, ty = 24.0)) {
                canvas.clip(Rect(0.0, 0.0, 12.0, 12.0))
                canvas.fill(Rect(-20.0, -20.0, 80.0, 80.0), green)
            }
            canvas.fill(Rect(10.0, 42.0, 4.0, 4.0), black)
        }.use {
            assertEquals(red, it.pixel(16, 6))
            assertEquals(clear, it.pixel(20, 4))
            assertEquals(blue, it.pixel(46, 10))
            assertEquals(clear, it.pixel(61, 10))
            assertEquals(green, it.pixel(16, 32))
            assertEquals(clear, it.pixel(6, 34), "clip must shear, too")
            assertEquals(clear, it.pixel(24, 26))
            assertEquals(black, it.pixel(12, 44))
        }
    }
}
