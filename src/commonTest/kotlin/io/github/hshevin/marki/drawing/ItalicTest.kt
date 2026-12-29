package io.github.hshevin.marki.drawing

import io.github.hshevin.marki.*
import kotlin.test.*

class ItalicTest {
    @Test fun nativeFacesDrawDistinctInkAndMatchTheSceneAdvanceIncludingTrailingSpaces() {
        val area = Rect(6.0, 6.0, 220.0, 42.0)
        val words = "Flair 42 "
        for (fixed in listOf(false, true)) {
            fun render(bold: Boolean, italic: Boolean) = offscreen(300, 70, 1.25) { canvas ->
                val scene = Scene(canvas, palette, 1.25, mutableListOf(), null, null)
                val size = 24.0
                val line = "$words\nignored"
                if (fixed) {
                    val width = assertNotNull(canvas.fixedWidth(words, size, bold, italic))
                    assertTrue(width > 0)
                    assertEquals(width, scene.fixedWidth(line, size, bold, italic))
                    scene.fixed(line, area, size, strong = bold, italic = italic)
                } else {
                    val width = assertNotNull(canvas.labelWidth(words, size, bold, italic))
                    assertTrue(width > 0)
                    assertEquals(width, scene.labelWidth(line, size, bold, italic))
                    scene.label(line, area, size, strong = bold, italic = italic)
                }
            }.use { it.copyRgba() }
            for (bold in listOf(false, true)) {
                val plain = render(bold, false)
                val slanted = render(bold, true)
                assertTrue(slanted.any { it != 0.toByte() })
                assertFalse(plain.contentEquals(slanted), "fixed=$fixed bold=$bold")
                assertContentEquals(slanted, render(bold, true))
            }
        }
    }

    @Test fun oldCanvasReceivesItsOriginalCallsAndModalReplayPreservesBothFlags() {
        val old = TestCanvas()
        val box = Rect(0.0, 0.0, 220.0, 42.0)
        old.text("fallback", box, 13.0, palette.text, true, false, true)
        assertEquals(listOf("fallback"), old.labels)
        var calls = 0
        val recorder = object : Canvas by old {
            override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean, italic: Boolean) {
                assertTrue(strong && center && italic)
                calls++
            }
        }
        val modal = ModalCanvas(recorder, box, Pt.ZERO)
        modal.sink.text("draw", box, 13.0, palette.text, true, true, true)
        modal.seal()
        assertEquals(0, calls)
        modal.submit(recorder)
        assertEquals(1, calls)
    }
}
