package io.github.hshevin.marki

import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WinTextUpdateTest {
    @Test fun integerTileOffsetsPreserveTheDirectWriteBaseline() {
        val paper = Rgba(237, 242, 246)
        val ink = Rgba(23, 25, 35)
        val bounds = Rect(0.0, 0.0, 336.0, 240.0)
        for (scale in listOf(1.0, 1.25, 1.5, 1.75, 2.0)) {
            val width = (bounds.w * scale).toInt()
            val height = (bounds.h * scale).toInt()
            for (offset in listOf(0.0, 72.25)) {
                fun render(c: Canvas) {
                    c.fill(bounds, paper)
                    c.save()
                    c.translate(0.0, offset)
                    val advance = ceil(assertNotNull(c.labelWidth("Notes 1", 13.0, true)))
                    val box = Rect((bounds.w - advance) / 2, 180.0 - offset, advance, 36.0)
                    c.text("Notes 1", box, 13.0, ink, strong = true, center = true)
                    // The translation must still be in effect for the next primitive.
                    c.fill(Rect(200.0, 215.0 - offset, 36.0, 5.0), ink)
                    c.restore()
                }
                val expected = offscreen(width, height, scale, ::render).use { it.copyRgba() }
                val actual = OffscreenBuffer(width, height, scale).use { buffer ->
                    buffer.paint { it.fill(bounds, paper) }
                    val top = 176.0 - 1.0 / scale
                    buffer.paint(Rect(20.0, top, 300.0, bounds.h - top), ::render)
                    buffer.snapshot().use { it.copyRgba() }
                }
                assertEquals(expected.size, actual.size)
                assertTrue(actual.contentEquals(expected), "text moved at scale=$scale offset=$offset")
            }
        }
    }
}
