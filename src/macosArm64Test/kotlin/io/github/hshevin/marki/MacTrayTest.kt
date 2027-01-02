@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class,
    kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*

class MacTrayTest {
    private val icon = TrayIcon { icon(Icon.SEND, it) }

    @Test fun statusButtonAndImage() {
        NSApplication.sharedApplication
        assertTrue(Tray.isAvailable)
        val host = MacTray()
        val content = TrayContent(icon, "Transfers")
        Tray(content, host).use { tray ->
            val button = assertNotNull(host.item.button)
            val image = assertNotNull(button.image)
            assertTrue(image.template)
            image.size.useContents { assertEquals(18.0, width); assertEquals(18.0, height) }
            val reps = image.representations.filterIsInstance<NSBitmapImageRep>()
            assertEquals(listOf(18L, 36L), reps.map { it.pixelsWide }.sorted())
            reps.forEach {
                assertEquals(it.pixelsWide, it.pixelsHigh)
                assertEquals(18.0, it.size.useContents { width })
            }
            tray.update(content.copy(title = "1 MB/s", tooltip = "Sending"))
            assertEquals(image.objcPtr(), assertNotNull(button.image).objcPtr())
            assertEquals("Sending", button.toolTip)
            assertEquals("Sending", button.accessibilityLabel())
            assertEquals("1 MB/s", button.title)
            tray.update(content.copy(icon = icon.copy(template = false)))
            assertFalse(assertNotNull(button.image).template)
        }
    }

    @Test fun nativeMenuDispatchAndRemoval() {
        val app = NSApplication.sharedApplication
        var chosen = 0
        var previous: NSMenuItem? = null
        val host = MacTray { menu, _ ->
            val items = menu.itemArray.filterIsInstance<NSMenuItem>()
            assertEquals(3, items.size)
            assertFalse(items[0].enabled)
            assertTrue(items[1].separatorItem)
            val action = assertNotNull(items[2].submenu?.itemAtIndex(0))
            assertEquals(NSControlStateValueOn, action.state)
            previous?.let {
                assertNull(it.target)
                app.sendAction(it.action, action.target, it)
                assertEquals(0, chosen)
                assertTrue(app.sendAction(action.action, action.target, action))
            }
            previous = action
        }
        lateinit var tray: Tray
        val content = TrayContent(icon, "Transfer") {
            listOf(TrayEntry.Action(MenuEntry("pause", "Pause", enabled = false) { fail() }),
                TrayEntry.Separator, TrayEntry.Submenu("More", listOf(
                    TrayEntry.Action(MenuEntry("quit", "Quit", checked = true) { chosen++; tray.close() }))))
        }
        tray = Tray(content, host)
        tray.use {
            val button = assertNotNull(host.item.button)
            repeat(2) { assertTrue(app.sendAction(button.action, button.target, button)) }
            assertEquals(1, chosen)
            assertNull(button.target)
            assertNull(button.action)
            assertNull(previous?.target)
        }
    }

    /** A menu consumes the release, so the button must not keep waiting for it. */
    @Test fun mouseTrackingEndsWithMenu() {
        val app = NSApplication.sharedApplication
        val presses = listOf(
            Triple(NSEventTypeRightMouseDown, NSEventTypeRightMouseUp, 0uL),
            Triple(NSEventTypeLeftMouseDown, NSEventTypeLeftMouseUp, 0uL),
            Triple(NSEventTypeLeftMouseDown, NSEventTypeLeftMouseUp, NSEventModifierFlagControl),
        )
        for ((down, up, flags) in presses) {
            var opened = 0
            val host = MacTray { _, _ -> opened++ }
            Tray(TrayContent(icon, "Transfer") {
                listOf(TrayEntry.Action(MenuEntry("go", "Go") {}))
            }, host).use {
                val button = assertNotNull(host.item.button)
                val window = assertNotNull(button.window)
                fun event(type: NSEventType) = assertNotNull(NSEvent.mouseEventWithType(type,
                    button.convertPoint(button.bounds.useContents { NSMakePoint(size.width / 2, size.height / 2) }, toView = null),
                    flags, NSProcessInfo.processInfo.systemUptime, window.windowNumber, null, 0, 1, 1f))
                var released = false
                // Unblocks a stuck tracking loop, so a regression fails instead of hanging.
                val rescue = NSTimer.timerWithTimeInterval(1.0, false) {
                    released = true
                    app.postEvent(event(up), false)
                }
                NSRunLoop.mainRunLoop.addTimer(rescue, NSRunLoopCommonModes)
                app.postEvent(event(down), true)
                val mask = NSEventMaskLeftMouseDown or NSEventMaskRightMouseDown
                app.sendEvent(assertNotNull(app.nextEventMatchingMask(mask,
                    NSDate.dateWithTimeIntervalSinceNow(1.0), NSDefaultRunLoopMode, true)))
                rescue.invalidate()
                assertEquals(1, opened)
                assertFalse(released, "Mouse tracking outlived the menu: $down")
            }
        }
    }

    @Test fun postedUpdateDuringTracking() {
        NSApplication.sharedApplication
        val content = TrayContent(icon, "Transfer") { listOf(TrayEntry.Action(MenuEntry("go", "Go") {})) }
        lateinit var tray: Tray
        val host = MacTray { _, button ->
            MainLoop.post { tray.update(content.copy(title = "2 MB/s")) }
            val deadline = NSDate.dateWithTimeIntervalSinceNow(1.0)
            while (button.title.isEmpty() && deadline.timeIntervalSinceNow > 0)
                NSRunLoop.mainRunLoop.runMode(NSEventTrackingRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01))
            assertEquals("2 MB/s", button.title)
        }
        tray = Tray(content, host)
        tray.use { tray.click(true) }
    }

    @Test fun closeReleasesCallbacks() {
        NSApplication.sharedApplication
        fun cycle(): WeakReference<Any> = autoreleasepool {
            val token = Any()
            Tray(TrayContent(icon, "Transfer", onClick = { token.hashCode() })).use { assertTrue(it.isActive) }
            WeakReference(token)
        }
        val refs = List(12) { cycle() }
        repeat(3) { GC.collect() }
        assertTrue(refs.all { it.get() == null })
    }
}
