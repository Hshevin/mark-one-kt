@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import platform.AppKit.*
import platform.Foundation.*
import platform.QuartzCore.CATransaction
import kotlin.test.*

class MacDamageTest {
    private val tile = Rect(26.0, 28.0, 56.0, 24.0)
    private val other = Rect(610.0, 432.0, 80.0, 36.0)
    private val white = Rgba(255, 255, 255)
    private val blue = Rgba(0, 52, 116)
    private val orange = Rgba(220, 76, 0)

    private fun Scene.content(bounds: Rect, changed: Boolean) {
        fill(bounds, white)
        fill(tile, if (changed) blue else orange)
        fill(other, blue)
        hit("far", other) {}
    }

    private fun show(window: NSWindow) {
        window.alphaValue = 0.0
        window.ignoresMouseEvents = true
        window.animationBehavior = NSWindowAnimationBehaviorNone
        window.orderFront(null)
    }

    private fun MacView.present() {
        window?.displayIfNeeded()
        displayIfNeeded()
        layer?.displayIfNeeded()
        CATransaction.flush()
    }

    @Test fun appKitDisplaysTheRequestedRegionAndTheSameSurfaceStillOwnsAllControls() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        var changed = false
        val host = MacWindow(options) {
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) = scene.content(bounds, changed)
            }
        }
        try {
            show(host.native)
            val owner = host.owner
            val view = host.surface
            view.present()
            val first = assertNotNull(owner.surface.lastPaint)
            assertFalse(first.partial)
            changed = true
            repeat(10) { owner.surface.invalidateObserved(tile) }
            owner.surface.flushRedraw()
            view.present()
            val local = assertNotNull(owner.surface.lastPaint)
            assertTrue(local.partial, local.toString())
            assertTrue(local.area.contains(tile.center))
            assertTrue(local.pixels < first.pixels / 10)
            assertEquals(2, local.submitted)
            assertEquals(1, local.skipped)
            assertEquals("far", owner.surface.targets.hitAt(other.center)?.id)
            println("AppKit window fullPixels=${first.pixels} local=$local")
            owner.invalidate()
            view.present()
            assertFalse(assertNotNull(owner.surface.lastPaint).partial)
        } finally { host.native.close() }
    }

    @Test fun anEmbeddedAppKitViewUsesTheBorrowedContextAndCurrentNativeDirtyRect() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val size = NSMakeRect(0.0, 0.0, 840.0, 600.0)
        val window = NSWindow(size, NSWindowStyleMaskBorderless, NSBackingStoreBuffered, false)
        window.releasedWhenClosed = false
        val view = MacView(size)
        window.contentView = view
        var changed = false
        lateinit var host: Surface
        host = view.attach(object : SurfaceContent {}) { context, bounds, scale ->
            host.frame(scale) { hits, hover, down ->
                val scene = Scene(macCanvas(context), palette, scale, hits, hover, down)
                host.describe(scene, bounds) { scene.content(bounds, changed) }
            }
        }
        try {
            show(window)
            view.present()
            changed = true
            host.invalidateArea(tile)
            host.flushRedraw()
            view.present()
            val local = assertNotNull(host.lastPaint)
            assertTrue(local.partial, local.toString())
            assertEquals(0, local.layoutPasses)
            assertEquals(1, local.skipped)
            assertEquals("far", host.targets.hitAt(other.center)?.id)
            println("AppKit embedded local=$local")
        } finally {
            view.detach()
            window.close()
        }
    }
}
