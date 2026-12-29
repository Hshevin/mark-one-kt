@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import platform.AppKit.*
import platform.Foundation.*
import kotlin.test.*
import kotlin.time.TimeSource

class MacFrameRecoveryTest {
    private fun background(window: NSWindow) {
        window.alphaValue = 0.0
        window.ignoresMouseEvents = true
        window.animationBehavior = NSWindowAnimationBehaviorNone
        window.orderBack(null)
    }

    private fun pump(until: () -> Boolean) {
        val start = TimeSource.Monotonic.markNow()
        while (!until() && start.elapsedNow().inWholeSeconds < 5)
            NSRunLoop.currentRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(.008))
        assertTrue(until())
    }

    @Test fun duplicateOnTheMainQueueStopsJustThisWindowUntilRetry() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val design = DesignSystem()
        val rows = stateOf(listOf("a", "b"))
        val errors = mutableListOf<Exception>()
        var alive = false
        var brokenPasses = 0
        val host = MacWindow(design.options("test.frame.loop", "Recovery", 400, 320)) { window ->
            window.frameRecovery.onFailure = { errors += it }
            window.after(300) { rows.value = listOf("a", "b", "b") }
            window.after(900) { alive = true }
            design.content(window) {
                val keys = rows.value
                if (keys.size > keys.distinct().size) brokenPasses++
                for (key in keys) button(key, key) {}
            }
        }
        try {
            val window = host.owner
            background(host.native)
            window.surface.enableSemantics()
            host.surface.run {
                cacheDisplayInRect(bounds, checkNotNull(bitmapImageRepForCachingDisplayInRect(bounds)))
            }
            assertEquals(2, window.surface.targets.size)
            pump { alive }
            assertTrue(window.frameRecovery.failed)
            assertTrue(errors.single().message.orEmpty().contains("Duplicate component id 'b'"))
            assertTrue(window.surface.targets.isEmpty())
            assertTrue(window.surface.semantics.nodes.isEmpty())
            repeat(3) { host.surface.display() }
            assertEquals(1, brokenPasses)
            rows.value = listOf("c", "d")
            assertTrue(window.frameRecovery.retry())
            host.surface.run {
                cacheDisplayInRect(bounds, checkNotNull(bitmapImageRepForCachingDisplayInRect(bounds)))
            }
            assertEquals(listOf("c", "d"), window.surface.targets.map { it.id })
            assertEquals(1, errors.size)
        } finally { host.native.close() }
    }

    @Test fun plainModelCorrectionCanRecoverAnEmbeddedDrawRect() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val size = NSMakeRect(0.0, 0.0, 400.0, 260.0)
        val window = NSWindow(size, NSWindowStyleMaskBorderless, NSBackingStoreBuffered, false)
        window.releasedWhenClosed = false
        val view = MacView(size)
        window.contentView = view
        var keys = listOf("a", "b")
        val theme = Theme(false)
        var attempts = 0
        lateinit var host: Surface
        lateinit var ui: UiState
        host = view.attach(object : SurfaceContent {}) { context, box, scale ->
            host.frame(scale) { hits, hover, pressed ->
                val scene = Scene(macCanvas(context), theme.palette.colors(), scale, hits, hover, pressed)
                host.describe(scene, box) {
                    ui.paint(scene, box, theme) {
                        attempts++
                        for (key in keys) button(key, key) {}
                    }
                }
            }
        }
        ui = UiState(host, animate = false)
        fun cache() = view.cacheDisplayInRect(view.bounds, checkNotNull(view.bitmapImageRepForCachingDisplayInRect(view.bounds)))
        try {
            background(window)
            host.enableSemantics()
            cache()
            keys = listOf("a", "a")
            cache()
            assertTrue(host.frameRecovery.failed)
            assertTrue(host.targets.isEmpty())
            assertTrue(host.semantics.nodes.isEmpty())
            val before = attempts
            keys = listOf("ready")
            repeat(5) {
                host.invalidate()
                cache()
            }
            assertEquals(before, attempts)
            var deadline = false
            host.after(1200) { deadline = true }
            pump { deadline || !host.frameRecovery.failed }
            cache()
            assertFalse(host.frameRecovery.failed, "A corrected plain model and invalidate() must unpause this view")
            assertEquals(listOf("ready"), host.targets.map { it.id })
            assertEquals(listOf("ready"), host.semantics.nodes.map { it.info.id })
        } finally {
            view.detach()
            ui.clear()
            host.close()
            window.close()
        }
    }

    @Test fun embeddedDrawRectCanReportAndRecoverWithoutUnwindingThroughAppKit() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val size = NSMakeRect(0.0, 0.0, 400.0, 260.0)
        val window = NSWindow(size, NSWindowStyleMaskBorderless, NSBackingStoreBuffered, false)
        window.releasedWhenClosed = false
        val view = MacView(size)
        window.contentView = view
        var keys = listOf("a", "b")
        val theme = Theme(false)
        lateinit var host: Surface
        lateinit var ui: UiState
        var errors = 0
        host = view.attach(object : SurfaceContent {}) { context, box, scale ->
            host.frame(scale) { hits, hover, pressed ->
                val scene = Scene(macCanvas(context), theme.palette.colors(), scale, hits, hover, pressed)
                host.describe(scene, box) {
                    ui.paint(scene, box, theme) { for (key in keys) button(key, key) {} }
                }
            }
        }
        ui = UiState(host, animate = false)
        host.frameRecovery.onFailure = { errors++ }
        fun cache() = view.cacheDisplayInRect(view.bounds, checkNotNull(view.bitmapImageRepForCachingDisplayInRect(view.bounds)))
        try {
            background(window)
            cache()
            assertEquals(2, host.targets.size)
            keys = listOf("a", "b", "b")
            cache()
            cache()
            assertEquals(1, errors)
            assertTrue(host.targets.isEmpty())
            keys = listOf("recovered")
            assertTrue(host.frameRecovery.retry())
            cache()
            assertEquals("recovered", host.targets.single().id)
        } finally {
            view.detach()
            ui.clear()
            host.close()
            window.close()
        }
    }
}
