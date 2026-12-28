@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import kotlin.test.*

class MacNativeViewTest {
    private class Shell {
        val window = NSWindow(NSMakeRect(0.0, 0.0, 360.0, 220.0), NSWindowStyleMaskTitled or
            NSWindowStyleMaskResizable, NSBackingStoreBuffered, false).apply {
            releasedWhenClosed = false
            alphaValue = 0.0
            ignoresMouseEvents = true
            animationBehavior = NSWindowAnimationBehaviorNone
        }
        val view = MacView(window.contentRectForFrameRect(window.frame))
        val surface = view.attach(object : SurfaceContent {}) { _, _, _ -> }
        init {
            window.contentView = view
            window.orderFront(null)
            surface.enableSemantics()
        }
        fun paint(host: NativeViewHost, cover: Boolean = false) {
            surface.frame(2.0) { hits, over, down ->
                val scene = Scene(TestCanvas(), palette, 2.0, hits, over, down)
                surface.describe(scene, Rect(0.0, 0.0, 360.0, 220.0)) {
                    scene.inside(Rect(48.0, 24.0, 180.0, 60.0)) {
                        scene.nativeView("entry", "Native note", host, Rect(-16.0, 8.0, 240.0, 36.0))
                    }
                    if (cover) scene.modal()
                }
            }
        }
        fun close() {
            view.detach()
            window.close()
        }
    }

    @Test fun twoRealWindowsRetainOneLiveControlAndHideItFromAppKitWhileCovered() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val a = Shell()
        val b = Shell()
        var ends = 0
        val entries = mutableListOf<NSTextField>()
        val host = NativeViewHost { parent ->
            val container = interpretObjCPointer<NSView>(parent.handle.rawValue)
            assertEquals(NativeViewPlatform.APPKIT, parent.platform)
            val entry = NSTextField(NSMakeRect(0.0, 0.0, 1.0, 1.0))
            entry.editable = true
            entry.stringValue = "Native"
            entries += entry
            container.addSubview(entry)
            object : NativeView {
                override val focusable = true
                override fun focus() = entry.window?.makeFirstResponder(entry) == true
                override fun layout(layout: NativeViewLayout) {
                    entry.setFrame(NSMakeRect(0.0, 0.0, layout.width, layout.height))
                    entry.setAccessibilityLabel(layout.name)
                }
                override fun close() {
                    ends++
                    entry.removeFromSuperview()
                }
            }
        }
        try {
            repeat(3) { a.paint(host) }
            val entry = entries.single()
            assertEquals(a.window.objcPtr(), assertNotNull(entry.window).objcPtr())
            val inner = assertNotNull(entry.superview)
            val clip = assertNotNull(inner.superview)
            assertEquals(-16.0, inner.frame.useContents { origin.x })
            assertEquals(240.0, inner.frame.useContents { size.width })
            assertEquals(180.0, clip.frame.useContents { size.width })
            assertEquals(48.0, clip.frame.useContents { origin.x })
            assertTrue(entry in a.view.accessibilityChildren())
            assertTrue(host.requestFocus())
            assertTrue(host.focused)
            a.paint(host, cover = true)
            assertTrue(clip.hidden)
            assertFalse(host.focused)
            assertFalse(entry in a.view.accessibilityChildren())
            assertFalse(host.requestFocus())
            a.paint(host)
            assertFalse(clip.hidden)
            assertEquals(1, entries.size)
            b.paint(host)
            assertEquals(1, ends)
            assertNull(entry.superview)
            assertEquals(b.window.objcPtr(), assertNotNull(entries.last().window).objcPtr())
            assertTrue(a.view.childViews.isEmpty())
            assertEquals(1, b.view.childViews.size)
            a.close()
            assertTrue(host.requestFocus())
            host.close()
            assertTrue(b.view.childViews.isEmpty())
            assertEquals(2, ends)
        } finally {
            if (!a.surface.closed) a.close()
            b.close()
            host.close()
        }
    }
}
