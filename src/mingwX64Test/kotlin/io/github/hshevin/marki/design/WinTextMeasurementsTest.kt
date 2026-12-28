@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import platform.windows.*
import kotlin.test.*

class WinTextMeasurementsTest {
    @Test fun directWriteFontAndSettingNotificationsInvalidateTheWindowEnvironment() {
        val options = DesignSystem().options("org.example.measure.${GetCurrentProcessId()}", "Measure")
        lateinit var ui: UiState
        withSystemWindow(options, { window ->
            ui = UiState(window, animate = false)
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    ui.paint(scene, bounds, Theme(false)) { text("caption", "DirectWrite") }
                }
            }
        }) { _, _ ->
            val hwnd = assertNotNull(FindWindowW(options.id, options.title))
            fun render(): TextMeasurementEnvironment {
                SendMessageW(hwnd, WM_PAINT.toUInt(), 0uL, 0)
                return assertNotNull(ui.textMeasurements.environment)
            }
            val first = render()
            assertEquals(first, render())
            SendMessageW(hwnd, WM_FONTCHANGE.toUInt(), 0uL, 0)
            val second = render()
            assertNotEquals(first, second)
            SendMessageW(hwnd, WM_SETTINGCHANGE.toUInt(), 0uL, 0)
            assertNotEquals(second, render())
        }
        assertEquals(0, ui.textMeasurements.count)
    }
}
