@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import platform.AppKit.NSFontSetChangedNotification
import platform.CoreFoundation.*
import platform.CoreText.kCTFontManagerRegisteredFontsChangedNotification
import platform.Foundation.*
import kotlin.test.*

class MacTextMeasurementsTest {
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
