@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.CoreGraphics.*
import platform.Foundation.*
import kotlin.test.*

class MacViewTest {
    private fun window() = NSWindow(NSMakeRect(0.0, 0.0, 360.0, 220.0), NSWindowStyleMaskTitled or
        NSWindowStyleMaskClosable or NSWindowStyleMaskResizable, NSBackingStoreBuffered, false).apply {
        releasedWhenClosed = false
        alphaValue = 0.0
        ignoresMouseEvents = true
        animationBehavior = NSWindowAnimationBehaviorNone
        tabbingMode = NSWindowTabbingMode.NSWindowTabbingModePreferred
    }

    private fun embedded(
        content: SurfaceContent = object : SurfaceContent {},
        backing: MacBacking? = null,
        draw: MacPaint = { _, _, _ -> },
        check: (NSWindow, MacView, Surface) -> Unit,
    ) {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val native = window()
        val view = MacView(native.contentRectForFrameRect(native.frame), backing)
        val surface = view.attach(content, draw)
        try {
            native.contentView = view
            native.makeFirstResponder(view)
            native.orderFront(null)
            check(native, view, surface)
        } finally {
            view.detach()
            native.close()
        }
    }

    @Test fun aQueuedReaderPressCannotCrossAnAccessibilityOverlay() = embedded { _, view, surface ->
        val area = Rect(0.0, 0.0, 180.0, 48.0)
        var called = 0
        fun paint() = surface.frame(1.0) { hits, over, down ->
            val scene = Scene(TestCanvas(), palette, 1.0, hits, over, down)
            surface.describe(scene, area) { scene.item("remove", area, "Remove", role = Role.BUTTON) { called++ } }
        }
        fun nextTurn() {
            var done = false
            MainLoop.post { done = true }
            val deadline = NSDate.dateWithTimeIntervalSinceNow(3.0)
            while (!done && deadline.timeIntervalSinceNow > 0) {
                NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01))
            }
            assertTrue(done)
        }
        view.accessibilityChildren()
        paint()
        val button = view.accessibilityChildren().single() as NSAccessibilityElement
        surface.invalidate()
        assertTrue(button.accessibilityPerformPress())
        paint()
        view.accessibilityOverlay(NSView())
        assertFalse(button.accessibilityPerformPress())
        view.accessibilityOverlay(null)
        nextTurn()
        assertEquals(0, called)
        surface.invalidate()
        assertTrue(button.accessibilityPerformPress())
        paint()
        view.hidden = true
        nextTurn()
        assertEquals(0, called)
        view.hidden = false
        surface.invalidate()
        assertTrue(button.accessibilityPerformPress())
        paint()
        nextTurn()
        assertEquals(1, called)
    }

    @Test fun anUnavailableBackingFallsBackToTheWindowContextWithoutLosingTheFrame() {
        val space = checkNotNull(CGColorSpaceCreateWithName(kCGColorSpaceSRGB))
        var allocations = 0
        var frames = 0
        try {
            val backing = MacBacking(space) { _, _ -> allocations++; null }
            embedded(backing = backing, draw = { context, bounds, scale ->
                assertEquals(360.0, bounds.w)
                assertTrue(scale > 0)
                CGContextFillRect(context, bounds.native())
                frames++
            }) { window, view, surface ->
                fun awaitFrame(count: Int) {
                    val deadline = NSDate.dateWithTimeIntervalSinceNow(2.0)
                    while (frames < count && deadline.timeIntervalSinceNow > 0) {
                        NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01))
                        window.displayIfNeeded()
                    }
                    assertTrue(frames >= count, "expected a fallback frame")
                }
                awaitFrame(1)
                assertFalse(view.wantsUpdateLayer())
                val next = frames + 1
                surface.invalidate()
                awaitFrame(next)
                assertEquals(1, allocations)
            }
        } finally { CGColorSpaceRelease(space) }
    }

    @Test fun firstClickIsOptInAndBothMenuGesturesLeavePrimaryInputAlone() {
        val menus = mutableListOf<Pair<Pt, String?>>()
        var handle = true
        var primary = 0
        val content = object : SurfaceContent {
            override fun context(at: Pt, hit: Hit?): Boolean {
                menus += at to hit?.id
                return handle
            }
        }
        embedded(content) { window, view, surface ->
            val point = Pt(44.0, 22.0)
            surface.frame(2.0) { hits, _, _ ->
                hits += Hit("item", Rect(30.0, 10.0, 50.0, 20.0), "Item", Role.BUTTON, { primary++ })
            }
            fun mouse(kind: NSEventType, flags: NSEventModifierFlags = 0uL) = checkNotNull(
                NSEvent.mouseEventWithType(kind, view.convertPoint(NSMakePoint(point.x, point.y), toView = null),
                    flags, NSProcessInfo.processInfo.systemUptime, window.windowNumber, null, 0, 1, 1f))
            val down = mouse(NSEventTypeLeftMouseDown, NSEventModifierFlagControl)
            val up = mouse(NSEventTypeLeftMouseUp, NSEventModifierFlagControl)
            assertFalse(view.acceptsFirstMouse(down))
            view.acceptsFirstClick = true
            assertTrue(view.acceptsFirstMouse(down))
            view.acceptsFirstClick = false
            assertFalse(view.acceptsFirstMouse(null))
            view.rightMouseDown(mouse(NSEventTypeRightMouseDown))
            view.mouseDown(down)
            assertFalse(surface.pressed)
            view.mouseUp(up)
            view.accessibilityOverlay(NSView(NSMakeRect(0.0, 0.0, 100.0, 100.0)))
            view.rightMouseDown(mouse(NSEventTypeRightMouseDown))
            view.mouseDown(down)
            view.mouseUp(up)
            view.accessibilityOverlay(null)
            assertEquals(listOf<Pair<Pt, String?>>(point to "item", point to "item"), menus)
            assertEquals(0, primary)
            handle = false
            view.mouseDown(down)
            assertTrue(surface.pressed)
            view.mouseUp(up)
            assertEquals(1, primary)
        }
    }

    @Test fun nativeDragAndKeyboardUseTheCurrentSurfaceOnly() {
        val events = mutableListOf<String>()
        val points = mutableListOf<Pt>()
        val content = object : SurfaceContent {
            override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) {
                points += at
                events += "press $clicks $shift $middle"
            }
            override fun drag(at: Pt) { events += "drag" }
            override fun release(at: Pt) { events += "release" }
            override fun cancel() { events += "cancel" }
            override fun key(event: Key): Boolean { events += event.name; return true }
            override fun keyUp(event: Key) { events += "up ${event.name}" }
        }
        embedded(content) { window, view, surface ->
            fun mouse(kind: NSEventType) = checkNotNull(NSEvent.mouseEventWithType(kind,
                view.convertPoint(NSMakePoint(44.0, 22.0), toView = null), NSEventModifierFlagShift,
                NSProcessInfo.processInfo.systemUptime, window.windowNumber, null, 0, 2, 1f))
            fun space(kind: NSEventType) = checkNotNull(NSEvent.keyEventWithType(kind, NSMakePoint(0.0, 0.0), 0u,
                NSProcessInfo.processInfo.systemUptime, window.windowNumber, null, " ", " ", false, 49u))

            view.keyDown(space(NSEventTypeKeyDown))
            view.keyUp(space(NSEventTypeKeyUp))
            view.keyUp(checkNotNull(NSEvent.keyEventWithType(NSEventTypeKeyUp, NSMakePoint(0.0, 0.0), 0u,
                NSProcessInfo.processInfo.systemUptime, window.windowNumber, null, "a", "a", false, 0u)))
            view.mouseDown(mouse(NSEventTypeLeftMouseDown))
            view.mouseDragged(mouse(NSEventTypeLeftMouseDragged))
            surface.blur()
            view.mouseDragged(mouse(NSEventTypeLeftMouseDragged))
            view.mouseUp(mouse(NSEventTypeLeftMouseUp))
            assertEquals(listOf(Pt(44.0, 22.0)), points)
            assertEquals(listOf("space", "up space", "up a", "press 2 true false", "drag", "cancel"), events)
            view.detach()
            view.mouseDown(mouse(NSEventTypeLeftMouseDown))
            view.mouseUp(mouse(NSEventTypeLeftMouseUp))
            assertEquals(6, events.size)
            assertTrue(surface.closed)
        }
    }

    @Test fun functionAndZoomKeysUsePortableNames() {
        embedded { window, _, _ ->
            fun read(code: Int, text: String) = assertNotNull(NSEvent.keyEventWithType(NSEventTypeKeyDown,
                NSMakePoint(0.0, 0.0), 0u, NSProcessInfo.processInfo.systemUptime, window.windowNumber,
                null, text, text, false, code.toUShort())).key()?.name
            assertEquals("f3", read(99, "\uf706"))
            assertEquals("f6", read(97, "\uf709"))
            assertEquals("f9", read(101, "\uf70c"))
            assertEquals("f11", read(103, "\uf70e"))
            assertEquals("+", read(24, "="))
        }
    }

    @Test fun systemTabsEndEditingEvenWhenNeitherWindowIsKey() {
        val ended = mutableListOf<String>()
        embedded { window, view, surface ->
            val other = window()
            try {
                view.watchTabGroup()
                window.addTabbedWindow(other, NSWindowAbove)
                repeat(3) { number ->
                    window.makeKeyAndOrderFront(null)
                    view.watchTabGroup()
                    val field = TextField("title", "Title", onChange = { ended += it })
                    surface.focus(field)
                    surface.frame(1.0) { hits, over, down ->
                        val scene = Scene(TestCanvas(), palette, 1.0, hits, over, down)
                        surface.field(scene, field, Rect(8.0, 10.0, 120.0, 30.0), FieldStyle(false, palette.surface, palette.text))
                    }
                    val editor = assertNotNull(view.editor)
                    editor.string = "第${number + 1}次"
                    other.makeKeyAndOrderFront(null)
                    assertEquals(other, window.tabGroup?.selectedWindow)
                    assertNull(editor.delegate)
                    assertNull(surface.focused)
                    assertEquals(number + 1, ended.size)
                }
                view.detach()
                window.makeKeyAndOrderFront(null)
                other.makeKeyAndOrderFront(null)
                assertEquals(listOf("第1次", "第2次", "第3次"), ended)
            } finally { other.close() }
        }
    }

    @Test fun movingATabTransfersItsSelectionObserver() {
        var blurred = 0
        embedded(object : SurfaceContent {
            override fun blur() { blurred++ }
        }) { tab, view, surface ->
            val a = window()
            val b = window()
            val destination = window()
            try {
                tab.addTabbedWindow(a, NSWindowAbove)
                tab.addTabbedWindow(b, NSWindowAbove)
                tab.makeKeyAndOrderFront(null)
                view.watchTabGroup()
                val first = assertNotNull(tab.tabGroup)
                // Open the destination separately regardless of the system's tab preference.
                destination.tabbingMode = NSWindowTabbingMode.NSWindowTabbingModeDisallowed
                destination.makeKeyAndOrderFront(null)
                destination.tabbingMode = NSWindowTabbingMode.NSWindowTabbingModePreferred
                assertNotNull(destination.tabGroup).addWindow(tab)
                tab.makeKeyAndOrderFront(null)
                view.watchTabGroup()
                assertNotEquals(first, tab.tabGroup)

                val before = blurred
                surface.press(Pt.ZERO)
                a.makeKeyAndOrderFront(null)
                b.makeKeyAndOrderFront(null)
                assertTrue(surface.pressed)
                assertEquals(before, blurred)
                destination.makeKeyAndOrderFront(null)
                assertFalse(surface.pressed)
                assertEquals(before + 1, blurred)
                view.detach()
                tab.makeKeyAndOrderFront(null)
                destination.makeKeyAndOrderFront(null)
                assertEquals(before + 1, blurred)
            } finally {
                destination.close()
                b.close()
                a.close()
            }
        }
    }

    @Test fun escapeRightAfterOpeningFindReachesThePendingFieldOnce() {
        val query = TextField("find", "Find")
        var finding = true
        var calls = 0
        lateinit var host: Surface
        embedded(object : SurfaceContent {
            override fun fieldKey(field: TextField, event: Key): Boolean {
                if (field !== query || event.name != "escape") return false
                calls++
                finding = false
                host.finishText()
                return true
            }
        }) { window, view, surface ->
            host = surface
            surface.focus(query, selectAll = true)
            assertNull(view.editor)
            view.keyDown(checkNotNull(NSEvent.keyEventWithType(NSEventTypeKeyDown, NSMakePoint(0.0, 0.0),
                0uL, NSProcessInfo.processInfo.systemUptime, window.windowNumber, null, "\u001b", "\u001b", false, 53u)))
            assertFalse(finding)
            assertEquals(1, calls)
            assertNull(surface.focused)
            assertNull(view.editor)
        }
    }

    @Test fun findCommandsPreserveTheNativeEditorAndReselectUnicodeTextWithoutRestartingUndo() {
        val field = TextField("query", "Find", "文🌊A", onSubmit = { fail("submitted") })
        val commands = mutableListOf<Key>()
        val content = object : SurfaceContent {
            override fun fieldKey(field: TextField, event: Key): Boolean { commands += event; return true }
        }
        embedded(content) { window, view, surface ->
            if (!window.keyWindow) window.becomeKeyWindow()
            val box = Rect(12.0, 8.0, 200.0, 28.0)
            surface.focus(field, selectAll = true)
            surface.frame(1.0) { hits, hover, pressed ->
                surface.field(Scene(TestCanvas(), palette, 1.0, hits, hover, pressed), field, box,
                    FieldStyle(false, palette.surface, palette.text))
            }
            val editor = assertNotNull(view.editor)
            assertEquals(4uL, editor.selectedRange.useContents { length })
            editor.insertText("abc", NSMakeRange(NSNotFound.toULong(), 0u))
            editor.didChangeText()
            editor.breakUndoCoalescing()
            val undo = assertNotNull(editor.undoManager())
            editor.setSelectedRange(NSMakeRange(1u, 0u))
            assertEquals(editor, window.firstResponder)
            fun send(code: UShort, text: String, shift: Boolean = false) {
                val event = checkNotNull(NSEvent.keyEventWithType(NSEventTypeKeyDown, NSMakePoint(0.0, 0.0),
                    if (shift) NSEventModifierFlagShift else 0uL, NSProcessInfo.processInfo.systemUptime,
                    window.windowNumber, null, text, text, false, code))
                window.sendEvent(event)
            }
            send(36u, "\r")
            send(36u, "\r", shift = true)
            send(53u, "\u001b")
            assertEquals(listOf(Key("enter"), Key("enter", shift = true), Key("escape")), commands)
            assertEquals(1uL, editor.selectedRange.useContents { location })
            surface.focus(field, selectAll = true)
            assertEquals(3uL, editor.selectedRange.useContents { length })
            assertEquals(editor, window.firstResponder)
            assertEquals(editor, view.editor)
            assertEquals(undo, editor.undoManager())
            assertTrue(undo.canUndo)
            assertEquals("abc", field.text)
        }
    }

    @Test fun finalNativeTextMayChangeLayoutBeforeSubmitOrMovingButtonAction() {
        lateinit var host: Surface
        val box = Rect(20.0, 8.0, 212.0, 32.0)
        val style = FieldStyle(false, palette.surface, palette.text)
        val events = mutableListOf<String>()
        var installed = false
        val body = TextField("edit", "Body", multiline = true, onEnd = { host.invalidate() }) {
            events += it
            host.invalidate()
        }
        val title = TextField("edit", "Title", onEnd = { host.invalidate() }, onSubmit = {
            events += "submit"
            host.focus(body, box, style)
        }) { events += it; host.invalidate() }
        val paint: MacPaint = { context, area, scale ->
            if (installed) host.frame(scale) { hits, hover, down ->
                val scene = Scene(MacCanvas(context), palette, scale, hits, hover, down)
                host.describe(scene, area) {
                    host.focused?.let { host.field(scene, it, box, style) }
                    val moved = when (host.focused) {
                        title -> box.translate(0.0, 42.0)
                        body -> box.translate(0.0, 86.0)
                        else -> box
                    }
                    scene.item("add", moved, "Add", role = Role.BUTTON, subject = "record") { events += "add" }
                }
            }
        }
        embedded(draw = paint) { window, view, surface ->
            if (!window.keyWindow) window.becomeKeyWindow()
            host = surface
            installed = true
            fun showFrame() {
                view.needsDisplay = true
                window.displayIfNeeded()
                view.displayIfNeeded()
                view.layer?.displayIfNeeded()
                assertTrue(host.targets.any { it.id == "add" })
            }
            host.focus(title, box, style)
            showFrame()
            assertNotNull(view.editor).string = "新标题"
            window.sendEvent(checkNotNull(NSEvent.keyEventWithType(NSEventTypeKeyDown, NSMakePoint(0.0, 0.0),
                0uL, NSProcessInfo.processInfo.systemUptime, window.windowNumber, null, "\r", "\r", false, 36u)))
            assertSame(body, host.editing)
            assertEquals(listOf("新标题", "submit"), events)
            // Only the native editor has been seen. No displayIfNeeded between Return and this click.
            assertEquals(box.translate(0.0, 86.0), host.targets.single { it.id == "add" }.at)
            assertNotNull(view.editor).string = "正文"
            val point = host.targets.single { it.id == "add" }.at.center
            host.press(point)
            host.release(point)
            assertEquals(listOf("新标题", "submit", "正文", "add"), events)
            assertNull(host.focused)
            assertNull(view.editor)
        }
    }

    @Test fun geometryAndAppearanceChangesKeepTheEditorSelectionAndHistory() {
        val field = TextField("title", "Title", "原文")
        val box = Rect(15.0, 10.0, 210.0, 30.0)
        embedded { window, view, surface ->
            fun frame(scale: Double, area: Rect, dark: Boolean) = surface.frame(scale) { hits, over, down ->
                val scene = Scene(TestCanvas(), palette, scale, hits, over, down)
                surface.field(scene, field, area, FieldStyle(dark, palette.surface, palette.text, selectAll = true))
            }
            surface.focus(field)
            frame(1.0, box, false)
            val editor = assertNotNull(view.editor)
            assertEquals(2uL, editor.selectedRange.useContents { length })
            editor.insertText("潮汐", NSMakeRange(NSNotFound.toULong(), 0u))
            editor.didChangeText()
            editor.breakUndoCoalescing()
            editor.setSelectedRange(NSMakeRange(1u, 1u))
            val undo = assertNotNull(editor.undoManager())
            assertTrue(undo.canUndo)
            frame(2.0, box.translate(8.0, 10.0), true)
            assertEquals(editor, view.editor)
            assertEquals(1uL, editor.selectedRange.useContents { location })
            assertEquals(1uL, editor.selectedRange.useContents { length })
            assertEquals("潮汐", field.text)
            assertEquals(undo, editor.undoManager())
            surface.cover(box)
            assertTrue(editor.hiddenOrHasHiddenAncestor)
            surface.cover(null)
            assertEquals(editor, window.firstResponder)
            assertTrue(editor.tryToPerform(NSSelectorFromString("undo:"), null))
            assertEquals("原文", field.text)
            surface.finishText()
            assertNull(editor.delegate)
            assertFalse(undo.canUndo)
        }
    }
}
