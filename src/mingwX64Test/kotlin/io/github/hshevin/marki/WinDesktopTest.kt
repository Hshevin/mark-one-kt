@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.marki_run
import kotlinx.cinterop.*
import platform.windows.*
import kotlin.test.*

class WinDesktopTest {
    private class Probe : WindowContent {
        var keys = ""
        var accept = false
        var asks = 0
        var closes = 0
        override fun paint(scene: Scene, bounds: Rect) {}
        override fun mayClose(reason: CloseReason): Boolean { asks++; return accept }
        override fun closed() { closes++ }
        override fun key(event: Key): Boolean { keys += event.name; return true }
    }

    @Test fun oneLoopDispatchesToTheRightHwndSurvivesVetoAndRetiresSharedClassOnce() {
        val id = "org.example.desktop.${GetCurrentProcessId()}"
        val options = WindowOptions(id, "Owner", colors = { palette })
        val childOptions = WindowOptions(id, "Palette", 300, 240, 180, 100) { palette }
        val parent = Probe()
        val first = Probe()
        val second = Probe()
        val pos = Rect(110.0, 140.0, 300.0, 240.0)
        withSystemWindow(options, { parent }) { owner, handle ->
            val desktop = assertNotNull(owner.desktop)
            val root = assertNotNull(FindWindowW(id, options.title))
            val child = assertNotNull(desktop.openChild(childOptions, pos) { first })
            val hwnd = assertNotNull(FindWindowW(id, childOptions.title))
            assertNotEquals(root, hwnd)
            assertTrue(assertNotNull(child.desktop?.frame).visible)
            assertNotNull(desktop.screen(pos.topLeft))
            PostMessageW(hwnd, WM_KEYDOWN.toUInt(), 'A'.code.toULong(), 0)
            PostMessageW(root, WM_KEYDOWN.toUInt(), 'B'.code.toULong(), 0)
            child.requestClose()
            owner.requestClose()
            MainLoop.post {
                first.accept = true
                child.requestClose()
                MainLoop.post {
                    desktop.openChild(childOptions, pos) { second }
                    parent.accept = true
                    owner.requestClose()
                }
            }
            marki_run(handle)
            assertNull(child.desktop)
        }
        assertEquals("a", first.keys)
        assertEquals("b", parent.keys)
        assertEquals(2, first.asks)
        assertEquals(2, parent.asks)
        assertEquals(1, first.closes)
        assertEquals(1, second.closes)
        assertEquals(1, parent.closes)
        withSystemWindow(options, { Probe() }) { _, _ -> assertNotNull(FindWindowW(id, options.title)) }
    }
}
