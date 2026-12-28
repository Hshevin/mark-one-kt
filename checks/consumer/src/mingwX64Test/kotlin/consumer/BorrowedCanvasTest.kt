@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import consumer.win.*
import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import kotlin.test.*

class BorrowedCanvasTest {
    private val white = Rgba(255, 255, 255)
    private val red = Rgba(255, 0, 0)
    private val colors = Colors(red, white, white, white, white, white, white, white, white, white, white)
    private val large = Rect(-96.0, -96.0, 256.0, 256.0)

    @Test fun theHostKeepsItsDrawingSessionClipTransformAndDpi() {
        for (scale in listOf(1.0, 1.25, 1.5, 2.0)) for (matrix in 0..1) {
            val host = assertNotNull(host_open(scale, matrix))
            try {
                val target = assertNotNull(host_target(host))
                lateinit var escaped: Canvas
                val source = offscreen(8, 8) { it.fill(large, white) }
                source.use { bitmap ->
                    withWinCanvas(target) { frame ->
                        escaped = frame
                        val scene = Scene(frame, colors, scale, mutableListOf(), null, null)
                        assertTrue(scene.supportsDrawing)
                        assertTrue(assertNotNull(frame.labelWidth("Sample", 14.0, false)) > 0)
                        assertFailsWith<IllegalStateException> { frame.restore() }
                        frame.fill(large, red)
                        scene.inside(Rect(8.0, 8.0, 60.0, 52.0)) {
                            scene.inside(Rect(4.0, 8.0, 36.0, 24.0)) {
                                scene.image(bitmap, large, sampling = ImageSampling.NEAREST)
                            }
                        }
                        frame.clip(Rect(4.0, 4.0, 3.0, 3.0))
                        frame.translate(4.0, 5.0)
                    }
                    assertFailsWith<IllegalStateException> { escaped.fill(large, red) }
                    assertFailsWith<IllegalStateException> { escaped.fixedWidth("x", 12.0) }
                    assertFailsWith<IllegalStateException> { escaped.image(bitmap, large) }
                }
                assertEquals(1, host_unchanged(host))
                val problem = IllegalArgumentException("interrupted paint")
                val caught = assertFailsWith<IllegalArgumentException> {
                    withWinCanvas(target) { canvas ->
                        canvas.translate(8.0, 12.0)
                        canvas.save()
                        canvas.clip(Rect(1.0, 1.0, 4.0, 4.0))
                        canvas.translate(7.0, 4.0)
                        throw problem
                    }
                }
                assertSame(problem, caught)
                assertEquals(1, host_unchanged(host))
                val side = (96 * scale).toInt()
                val buffer = IntArray(side * side)
                buffer.usePinned { assertEquals(1, host_finish(host, it.addressOf(0), buffer.size * 4)) }
                for (y in 0 until side) for (x in 0 until side) {
                    val px = (x + .5) / scale
                    val py = (y + .5) / scale
                    val expected = when {
                        px !in 12.0..84.0 || py !in 16.0..80.0 -> 0
                        px >= 72 && py >= 68 -> 0x00ff00
                        px in 20.0..56.0 && py in 28.0..52.0 -> 0xffffff
                        else -> 0xff0000
                    }
                    val actual = buffer[y * side + x] and 0xffffff
                    if (actual != expected) fail("scale=$scale matrix=$matrix ($x,$y) got $actual, expected $expected")
                }
            } finally { host_close(host) }
        }
    }
}
