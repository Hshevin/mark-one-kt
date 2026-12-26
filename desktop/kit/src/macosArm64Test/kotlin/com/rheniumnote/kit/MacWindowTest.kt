@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class,
    kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Rect
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*

class MacWindowTest {
    private fun closeEditor(): Pair<WeakReference<MacWindow>, WeakReference<WindowContent>> {
        val field = TextField("name", "Name")
        lateinit var view: WindowContent
        val host = MacWindow(options) { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    win.field(scene, field, Rect(5.0, 5.0, 140.0, 30.0))
                }
            }.also { view = it }
        }
        host.native.alphaValue = 0.0
        host.native.ignoresMouseEvents = true
        host.native.animationBehavior = NSWindowAnimationBehaviorNone
        host.native.orderFront(null)
        host.owner.paint(Surface(), Rect(0.0, 0.0, 500.0, 300.0), 1.0, false)
        host.owner.focus(field)
        assertNotNull(host.editor)
        host.native.close()
        assertNull(host.editor)
        return WeakReference(host) to WeakReference(view)
    }

    @Test fun closingWithAnActiveEditorReleasesTheHostAndContent() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val windows = List(3) { autoreleasepool { closeEditor() } }
        val end = NSDate.dateWithTimeIntervalSinceNow(5.0)
        while (end.timeIntervalSinceNow > 0) {
            autoreleasepool {
                NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.02))
                GC.collect()
            }
            if (windows.all { it.first.get() == null && it.second.get() == null }) return
        }
        fail("Closed windows retained their host or content")
    }

    @Test fun nativeEditorRemainsAttachedUntilTheApplicationFinishesTheEdit() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        var frames = 0
        var accepted = false
        var closed = 0
        val values = mutableListOf<String>()
        val field = TextField("note", "Note", multiline = true) { values += it }
        val box = Rect(30.0, 55.0, 300.0, 80.0)
        val host = MacWindow(options) { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    frames++
                    scene.fill(bounds, scene.colors.paper)
                    win.field(scene, field, box)
                }
                override fun mayClose(reason: CloseReason) = accepted
                override fun closed() { closed++ }
            }
        }
        val window = host.native
        window.alphaValue = 0.0
        window.ignoresMouseEvents = true
        window.animationBehavior = NSWindowAnimationBehaviorNone
        try {
            window.orderFront(null)
            val end = NSDate.dateWithTimeIntervalSinceNow(5.0)
            while (frames == 0 && end.timeIntervalSinceNow > 0) {
                NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01))
                window.displayIfNeeded()
            }
            assertTrue(frames > 0, "missing first paint")
            host.owner.press(box.center)
            host.owner.release(box.center)
            val editor = assertNotNull(host.editor)
            window.displayIfNeeded()
            assertEquals(editor, host.editor)
            editor.setMarkedText("pin", NSMakeRange(3u, 0u), NSMakeRange(NSNotFound.toULong(), 0u))
            editor.didChangeText()
            assertTrue(editor.hasMarkedText())
            assertTrue(values.isEmpty())
            editor.insertText("拼", NSMakeRange(NSNotFound.toULong(), 0u))
            editor.didChangeText()
            assertEquals(listOf("拼"), values)
            editor.string = "文本\n第二行"
            editor.didChangeText()
            assertEquals(editor.string, field.text)
            host.owner.requestClose()
            assertTrue(window.visible)
            assertEquals(0, closed)
            assertNull(host.editor)
            window.displayIfNeeded()
            host.owner.focus(field)
            assertEquals("文本\n第二行", host.editor?.string)
            accepted = true
            host.owner.requestClose()
            assertEquals(1, closed)
            assertNull(host.surface.host)
            assertNull(host.editor)
            assertEquals(listOf("拼", "文本\n第二行"), values)
        } finally {
            if (closed == 0) window.close()
        }
    }
}
