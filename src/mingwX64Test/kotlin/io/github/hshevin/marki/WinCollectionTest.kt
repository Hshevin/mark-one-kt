@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.design.KeyboardProbe
import io.github.hshevin.marki.system.marki_run
import platform.windows.*
import kotlin.test.*

class WinCollectionTest {
    @Test fun consecutiveWindowKeysOpenOnlyTheNewlyFocusedRows() {
        val page = KeyboardProbe()
        val options = WindowOptions("org.example.navigation.${GetCurrentProcessId()}", "Navigation", colors = { palette })
        withSystemWindow(options, page::content) { window, handle ->
            val hwnd = assertNotNull(FindWindowW(options.id, options.title))
            MainLoop.post {
                SendMessageW(hwnd, WM_PAINT.toUInt(), 0uL, 0)
                for (key in listOf(VK_F6, VK_RIGHT, VK_RIGHT, VK_RIGHT, VK_RETURN, VK_NEXT, VK_NEXT, VK_SPACE))
                    PostMessageW(hwnd, WM_KEYDOWN.toUInt(), key.toULong(), 0)
                // Layout refreshes between keys do not draw. Paint once more to check the visible focus.
                MainLoop.post {
                    SendMessageW(hwnd, WM_PAINT.toUInt(), 0uL, 0)
                    window.requestClose()
                }
            }
            marki_run(handle)
        }
        assertEquals(listOf(3, 11), page.opened)
        assertEquals(11, page.marker)
    }
}
