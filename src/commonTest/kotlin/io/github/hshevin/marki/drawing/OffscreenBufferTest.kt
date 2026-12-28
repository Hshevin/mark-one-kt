package io.github.hshevin.marki.drawing

import io.github.hshevin.marki.*
import kotlin.test.*

class OffscreenBufferTest {
    private val red = Rgba(255, 0, 0)
    private val blue = Rgba(0, 0, 255)
    private val white = Rgba(255, 255, 255)
    private val clear = Rgba(0, 0, 0, 0)

    @Test fun partialUpdatesPreserveImagesAndTranslucentContentAcrossTargetRecreation() {
        for (scale in listOf(1.0, 1.25, 2.0)) {
            val width = (40 * scale).toInt()
            val height = (32 * scale).toInt()
            OffscreenBuffer(width, height, scale).use { buffer ->
                val full = buffer.bounds
                assertEquals(Rect(0.0, 0.0, 40.0, 32.0), full)
                offscreen(16, 8) { canvas ->
                    canvas.fill(Rect(0.0, 0.0, 8.0, 8.0), red)
                    canvas.fill(Rect(8.0, 0.0, 8.0, 8.0), blue)
                }.use { source ->
                    buffer.paint { canvas ->
                        canvas.translate(4.0, 4.0)
                        canvas.image(source, Rect(0.0, 0.0, 16.0, 8.0))
                        canvas.image(source, Rect(0.0, 8.0, 16.0, 8.0))
                        canvas.fill(Rect(20.0, 0.0, 8.0, 8.0), red.withAlpha(128))
                        canvas.fill(Rect(4.0, 12.0, 4.0, 4.0), white)
                    }
                }
                buffer.paint(Rect(40.0, 0.0, 1.0, 1.0)) { fail("outside") }
                buffer.snapshot().use { original ->
                    val before = original.copyRgba()
                    // Change the previous image without repainting the rest of the bitmap.
                    buffer.paint(Rect(12.0, 4.0, 4.0, 4.0)) {
                        it.fill(full, red.withAlpha(128))
                    }
                    // Preserve half-transparent pixels even inside the update.
                    buffer.paint(Rect(20.0, 0.0, 20.0, 12.0)) {
                        it.fill(Rect(32.0, 0.0, 4.0, 4.0), white)
                    }
                    buffer.paint(Rect(36.0, 28.0, 8.0, 12.0)) { it.fill(full, blue) }
                    buffer.paint(Rect(0.0, 0.0, 1.0 / scale, 1.0 / scale)) { it.fill(full, white) }
                    buffer.finish().use { completed ->
                        assertTrue(buffer.isClosed)
                        fun at(x: Int, y: Int) = completed.pixel((x * scale).toInt(), (y * scale).toInt())
                        assertEquals(white, at(0, 0))
                        assertEquals(clear, completed.pixel(1, 0))
                        assertEquals(red, at(6, 6))
                        assertEquals(white, at(10, 18))
                        assertEquals(blue, at(18, 18))
                        assertEquals(blue, at(16, 6), "neighbour beyond the right edge")
                        assertEquals(blue, at(14, 8), "neighbour beyond the bottom edge")
                        val blend = at(14, 6)
                        assertTrue(blend.r in 127..129 && blend.b in 126..128 && blend.a == 255, "$scale: $blend")
                        assertEquals(red.withAlpha(128), at(27, 7))
                        assertEquals(white, at(34, 2))
                        assertEquals(blue, completed.pixel(width - 1, height - 1))
                        assertEquals(clear, at(35, 30))
                        assertEquals(clear, at(37, 27))
                        // Use the result as the backing for a different target. No original source remains.
                        offscreen(width, height, scale) { canvas ->
                            canvas.image(completed, full, sampling = ImageSampling.NEAREST)
                        }.use { rebuilt -> assertContentEquals(completed.copyRgba(), rebuilt.copyRgba()) }
                    }
                    assertContentEquals(before, original.copyRgba())
                }
                assertFailsWith<IllegalStateException> { buffer.paint { fail() } }
                assertFailsWith<IllegalStateException> { buffer.finish() }
            }
        }
    }

    @Test fun updateRoundsOutwardAndNeverConsumesAdjacentRowPadding() {
        OffscreenBuffer(19, 17, 1.25).use { buffer ->
            // Physical rectangle 2.25..6.25 by 13.5..16.25 becomes [2,7) x [13,17).
            buffer.paint(Rect(1.8, 10.8, 3.2, 2.2)) { it.fill(buffer.bounds, blue) }
            buffer.finish().use { result ->
                for (y in 0 until 17) for (x in 0 until 19) {
                    assertEquals(if (x in 2..6 && y >= 13) blue else clear, result.pixel(x, y), "pixel $x,$y")
                }
            }
        }
    }

    @Test fun failedRepaintReleasesTheWorkingBufferAndRetainsCompletedSnapshots() {
        val buffer = OffscreenBuffer(16, 8)
        buffer.paint { it.fill(buffer.bounds, red) }
        buffer.snapshot().use { snapshot ->
            val failure = IllegalStateException("paint")
            assertSame(failure, assertFailsWith<IllegalStateException> {
                buffer.paint { canvas ->
                    canvas.fill(buffer.bounds, blue)
                    assertFailsWith<IllegalStateException> { buffer.finish() }
                    assertFailsWith<IllegalStateException> { buffer.paint { fail() } }
                    throw failure
                }
            })
            assertTrue(buffer.isClosed)
            assertFailsWith<IllegalStateException> { buffer.snapshot() }
            assertEquals(red, snapshot.pixel(5, 3))
        }
        buffer.close()
        buffer.close()
    }
}
