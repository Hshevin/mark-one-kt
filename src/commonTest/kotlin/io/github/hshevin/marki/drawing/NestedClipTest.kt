package io.github.hshevin.marki.drawing

import io.github.hshevin.marki.*
import kotlin.test.*

class NestedClipTest {
    private val white = Rgba(255, 255, 255)
    private val large = Rect(-128.0, -128.0, 384.0, 384.0)

    @Test fun nestedLogicalOriginsClipTheSamePixelsAsTheReaderAndPointer() {
        for (scale in listOf(1.0, 1.25, 1.5, 1.75, 2.0, 2.5)) {
            val hits = mutableListOf<Hit>()
            val box = Rect(28.0, 36.0, 40.0, 32.0)
            val side = (scale * 96).toInt()
            offscreen(side, side, scale) { canvas ->
                val scene = Scene(canvas, palette, scale, hits, null, null)
                val controls = scene.describeControls {
                    scene.inside(Rect(12.0, 20.0, 72.0, 64.0)) {
                        scene.inside(Rect(16.0, 16.0, box.w, box.h)) {
                            scene.transformed(Affine.translation(-10.0, -12.0)) {
                                scene.fill(large, white)
                            }
                            scene.hit("inside", large) {}
                        }
                    }
                }
                assertEquals(box, controls.single().at)
            }.use { image ->
                assertEquals(box, hits.single().at)
                assertNull(hits.hitAt(Pt(box.centerX, box.top - 1)))
                assertEquals("inside", hits.hitAt(Pt(box.centerX, box.bottom - 1))?.id)
                for (y in 0 until side) for (x in 0 until side) {
                    val expected = box.contains(Pt((x + .5) / scale, (y + .5) / scale))
                    if (expected != (image.pixel(x, y).a > 127)) fail("Wrong clip at $x,$y for scale $scale")
                }
            }
        }
    }

    @Test fun mirroredLogicalClipAndPartialUpdatesKeepTheTargetOriginAndSavedTransform() {
        val ink = Rgba(0, 0, 255)
        for (scale in listOf(1.0, 1.25, 2.0)) {
            val n = (96 * scale).toInt()
            OffscreenBuffer(n, n, scale).use { buffer ->
                buffer.paint { it.fill(buffer.bounds, ink) }
                buffer.paint(Rect(12.0, 20.0, 68.0, 64.0)) { canvas ->
                    canvas.transformed(Affine.translation(72.0, 76.0) * Affine.scale(-2.0)) {
                        // Local (6, 8) to (22, 20) maps to (28, 36) to (60, 60).
                        canvas.clip(Rect(6.0, 8.0, 16.0, 12.0))
                        canvas.fill(large, white)
                    }
                    canvas.fill(Rect(68.0, 68.0, 4.0, 4.0), white)
                }
                buffer.finish().use { image ->
                    for (y in 0 until n) for (x in 0 until n) {
                        val px = (x + .5) / scale
                        val py = (y + .5) / scale
                        val inside = px in 28.0..60.0 && py in 36.0..60.0 || px in 68.0..72.0 && py in 68.0..72.0
                        val actual = image.pixel(x, y)
                        if (actual != if (inside) white else ink) fail("Wrong color at $x,$y for $scale, got $actual")
                    }
                }
            }
        }
    }
}
