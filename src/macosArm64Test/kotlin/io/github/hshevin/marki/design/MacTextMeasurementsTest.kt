@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import platform.AppKit.NSFontSetChangedNotification
import platform.CoreFoundation.*
import platform.CoreText.kCTFontManagerRegisteredFontsChangedNotification
import platform.Foundation.*
import kotlin.test.*

class MacTextMeasurementsTest {
    @Test fun firstGlyphRunSurvivesNewBitmapContextsAndFontEviction() {
        fun frame(scale: Double): Pair<Double, ByteArray> {
            var width = 0.0
            val pixels = offscreen((176 * scale).toInt(), (48 * scale).toInt(), scale) { canvas ->
                canvas.text("Field 1", Rect(8.5, 5.25, 148.0, 36.0), 14.0, Rgba(23, 25, 35), false, false)
                width = assertNotNull(canvas.labelWidth("Field 1", 14.0, false))
            }.use { it.copyRgba() }
            return width to pixels
        }
        for (scale in listOf(1.0, 1.25, 1.5, 2.0)) {
            val (advance, reference) = frame(scale)
            assertTrue(advance > 0 && reference.any { it != 0.toByte() })
            repeat(8) { iteration ->
                if (iteration == 3) {
                    offscreen(32, 32) { c ->
                        repeat(20) { c.labelWidth("替换 é", 17.25 + it, false) }
                    }.close()
                }
                if (iteration == 6) NSNotificationCenter.defaultCenter.postNotificationName(NSFontSetChangedNotification, null)
                val (width, image) = frame(scale)
                assertEquals(advance, width)
                assertTrue(reference.contentEquals(image), "Font changed at scale=$scale iteration=$iteration")
            }
        }
    }

    @Test fun localFontAndLocaleChangesInvalidateWithoutChangingTheDisplayScale() {
        val ui = UiState()
        fun render(): TextMeasurementEnvironment {
            offscreen(160, 40) { canvas ->
                val scene = Scene(canvas, Scheme.light.colors(), 1.0, mutableListOf(), null, null)
                ui.paint(scene, Rect(0.0, 0.0, 160.0, 40.0), Theme(false)) { text("caption", "System") }
            }.close()
            return assertNotNull(ui.textMeasurements.environment)
        }
        val first = render()
        assertEquals(first, render())
        NSNotificationCenter.defaultCenter.postNotificationName(NSFontSetChangedNotification, null)
        val second = render()
        assertNotEquals(first, second)
        NSNotificationCenter.defaultCenter.postNotificationName(NSCurrentLocaleDidChangeNotification, null)
        val third = render()
        assertNotEquals(second, third)
        CFNotificationCenterPostNotificationWithOptions(CFNotificationCenterGetLocalCenter(),
            kCTFontManagerRegisteredFontsChangedNotification, null, null, 0uL)
        assertNotEquals(third, render())
    }
}
