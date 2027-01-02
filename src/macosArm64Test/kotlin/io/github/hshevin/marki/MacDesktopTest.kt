@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import platform.AppKit.*
import kotlin.test.*

class MacDesktopTest {
    private class Probe : WindowContent {
        var accept = false
        var asks = 0
        var closes = 0
        override fun paint(scene: Scene, bounds: Rect) {}
        override fun mayClose(reason: CloseReason): Boolean {
            asks++
            return accept
        }
        override fun closed() { closes++ }
    }

    @Test fun childIsASeparateToplevelAndOnlyAnAcceptedRootCloseCascades() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val root = Probe()
        val host = MacWindow(options) { root }
        host.native.alphaValue = 0.0
        host.native.animationBehavior = NSWindowAnimationBehaviorNone
        host.native.ignoresMouseEvents = true
        host.native.orderFront(null)
        val desktop = assertNotNull(host.owner.desktop)
        val screen = assertNotNull(desktop.screen(Pt.ZERO))
        val childOptions = WindowOptions(options.id, "A separate palette", 320, 260, 140, 90) { palette }
        val offscreen = Rect(-4_000_000.0, 3_000_000.0, 320.0, 260.0)
        val first = Probe()
        val second = Probe()
        try {
            val child = assertNotNull(desktop.openChild(childOptions, offscreen) { first })
            val peer = assertNotNull(child.desktop)
            assertNotSame(host.owner.surface, child.surface)
            val actual = assertNotNull(peer.frame)
            assertTrue(actual.visible)
            assertNotNull(desktop.screen(actual.bounds.topLeft))
            val next = Rect(screen.work.x + 100, screen.work.y + 100, 340.0, 290.0)
            assertTrue(peer.place(next))
            assertEquals(next, peer.frame?.bounds)
            assertTrue(host.owner.hide())
            assertFalse(assertNotNull(peer.frame).visible)
            host.owner.show()
            assertTrue(assertNotNull(peer.frame).visible)
            assertEquals(next, peer.frame?.bounds)
            assertTrue(child.hide())
            assertTrue(host.owner.hide())
            host.owner.show()
            assertFalse(assertNotNull(peer.frame).visible)
            child.show()
            assertTrue(assertNotNull(peer.frame).visible)
            child.requestClose()
            assertEquals(1, first.asks)
            assertEquals(0, first.closes)
            assertNotNull(child.desktop)
            first.accept = true
            child.requestClose()
            child.requestClose()
            assertEquals(1, first.closes)
            assertNull(child.desktop)
            val another = assertNotNull(desktop.openChild(childOptions, next) { second })
            host.owner.requestClose()
            assertEquals(1, root.asks)
            assertEquals(0, root.closes)
            assertEquals(0, second.closes)
            assertNotNull(another.desktop)
            root.accept = true
            host.owner.requestClose()
            assertEquals(1, root.closes)
            assertEquals(1, second.closes)
            assertNull(another.desktop)
            assertNull(host.owner.desktop)
        } finally { if (host.native.visible) host.native.close() }
    }
}
