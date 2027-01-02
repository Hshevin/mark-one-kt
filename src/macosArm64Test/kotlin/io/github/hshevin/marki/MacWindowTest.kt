@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class,
    kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.darwin.NSObject
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*

class MacWindowTest {
    @Test fun hiddenLaunchCloseRestoreAndQuitKeepTheSameContentView() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val reasons = mutableListOf<CloseReason>()
        var version = 0
        val paints = mutableListOf<Int>()
        var attachments = 0
        var releases = 0
        val child = NativeViewHost {
            attachments++
            object : NativeView {
                override fun layout(layout: NativeViewLayout) {}
                override fun close() { releases++ }
            }
        }
        val host = MacWindow(WindowOptions("test.background", "Background").startHidden()) { window ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    paints += version
                    scene.nativeView("child", "Child", child, Rect(0.0, 0.0, 64.0, 32.0))
                }
                override fun mayClose(reason: CloseReason): Boolean {
                    reasons += reason
                    return reason == CloseReason.QUIT || !window.hide()
                }
            }
        }
        host.native.alphaValue = 0.0
        host.native.ignoresMouseEvents = true
        host.native.animationBehavior = NSWindowAnimationBehaviorNone
        fun awaitPaint() {
            val end = NSDate.dateWithTimeIntervalSinceNow(5.0)
            while (paints.isEmpty() && end.timeIntervalSinceNow > 0) {
                NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01))
                host.native.displayIfNeeded()
            }
            assertEquals(version, paints.firstOrNull())
            assertEquals(NativeViewState.VISIBLE, child.state)
        }
        try {
            assertFalse(host.native.visible)
            host.owner.show()
            awaitPaint()
            assertTrue(host.native.visible)
            host.native.performClose(null)
            assertFalse(host.native.visible)
            assertEquals(NativeViewState.COVERED, child.state)
            paints.clear()
            version++
            host.owner.invalidate()
            host.owner.show()
            awaitPaint()
            assertEquals(1, attachments)
            assertEquals(0, releases)
            assertSame(host.surface, host.native.contentView)
            assertTrue(host.owner.hide())
            host.owner.requestClose(CloseReason.QUIT)
            assertTrue(host.owner.surface.closed)
            assertEquals(1, releases)
            assertEquals(listOf(CloseReason.WINDOW, CloseReason.QUIT), reasons)
        } finally { if (!host.owner.surface.closed) host.native.close() }
    }

    @Test fun hiddenQuitQuestionRestoresTheRealWindowAndSetTextReachesTheLiveEditor() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val changes = mutableListOf<String>()
        val message = TextField("message", "Message", "draft", multiline = true) { changes += it }
        var asked = false
        val host = MacWindow(WindowOptions("test.ask", "Ask").startHidden()) { window ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) = window.field(scene, message, Rect(8.0, 8.0, 200.0, 80.0))
                override fun mayClose(reason: CloseReason): Boolean {
                    window.show()
                    asked = window.visible && !window.focused
                    return false
                }
            }
        }
        host.native.alphaValue = 0.0
        host.native.ignoresMouseEvents = true
        host.native.animationBehavior = NSWindowAnimationBehaviorNone
        try {
            host.owner.requestClose(CloseReason.QUIT)
            assertTrue(asked)
            assertTrue(host.native.visible && host.owner.visible)
            host.drawFields()
            host.owner.focus(message)
            assertEquals("draft", assertNotNull(host.editor).string)
            assertTrue(host.owner.setText(message, "next\nline"))
            assertEquals("next\nline", assertNotNull(host.editor).string)
            host.owner.finishText()
            assertEquals("next\nline", message.text)
            assertTrue(changes.isEmpty())
        } finally { host.native.close() }
    }

    /** AppKit owns the pasteboard. No synthetic mouse input or access to the user's clipboard. */
    private class FileDrag(
        private val target: NSWindow, private val board: NSPasteboard, private val mask: NSDragOperation,
    ) : NSObject(), NSDraggingInfoProtocol {
        var x = 5.0
        var source: Any? = null
        override fun draggingDestinationWindow() = target
        override fun draggingPasteboard() = board
        override fun draggingSourceOperationMask() = mask
        override fun draggingLocation() = NSMakePoint(x, 10.0)
        override fun draggedImageLocation() = draggingLocation()
        override fun draggedImage(): NSImage? = null
        override fun draggingSource(): Any? = source
        override fun draggingSequenceNumber() = 1L
        override fun slideDraggedImageTo(screenPoint: CValue<NSPoint>) {}
        override fun namesOfPromisedFilesDroppedAtDestination(dropDestination: NSURL): List<*>? = null
        override fun draggingFormation() = 0L
        override fun setDraggingFormation(draggingFormation: NSDraggingFormation) {}
        override fun animatesToDestination() = false
        override fun setAnimatesToDestination(animatesToDestination: Boolean) {}
        override fun numberOfValidItemsForDrop() = 0L
        override fun setNumberOfValidItemsForDrop(numberOfValidItemsForDrop: Long) {}
        override fun enumerateDraggingItemsWithOptions(
            enumOpts: NSDraggingItemEnumerationOptions, forView: NSView?, classes: List<*>,
            searchOptions: Map<Any?, *>, usingBlock: (NSDraggingItem?, Long, CPointer<BooleanVar>?) -> Unit,
        ) {}
        override fun springLoadingHighlight() = 0L
        override fun resetSpringLoading() {}
    }

    @Test fun openUrlsAndDragPasteboardsAcceptOnlyLocalFilesInOrder() {
        val app = NSApplication.sharedApplication
        app.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val batches = mutableListOf<List<String>>()
        val host = MacWindow(options) {
            object : FileWindowContent {
                override fun paint(scene: Scene, bounds: Rect) {}
                override fun openFiles(paths: List<String>) = batches.add(paths)
            }
        }
        val board = NSPasteboard.pasteboardWithUniqueName()
        try {
            val paths = listOf("/tmp/带 空格#1.txt", "/tmp/two 🌊")
            val urls = listOf(NSURL.fileURLWithPath(paths[0]), assertNotNull(NSURL.URLWithString("https://example.org/x")),
                assertNotNull(NSURL.URLWithString("file://other-host/share/file")), NSURL.fileURLWithPath(paths[1]))
            host.application(app, openURLs = urls)
            assertEquals(listOf(paths), batches)
            host.application(app, openURLs = urls.subList(1, 3))
            assertEquals(1, batches.size)
            val items = urls.map { url ->
                NSPasteboardItem().apply { assertTrue(setString(assertNotNull(url.absoluteString), NSPasteboardTypeFileURL)) }
            }
            assertTrue(board.writeObjects(items))
            val move = FileDrag(host.native, board, NSDragOperationMove)
            assertEquals(NSDragOperationNone, host.draggingEntered(move))
            assertFalse(host.performDragOperation(move))
            val copy = FileDrag(host.native, board, NSDragOperationCopy)
            assertEquals(NSDragOperationCopy, host.draggingEntered(copy))
            assertTrue(host.prepareForDragOperation(copy))
            assertEquals(1, batches.size)
            assertTrue(host.performDragOperation(copy))
            assertEquals(listOf(paths, paths), batches)
            board.clearContents()
            assertTrue(board.setString("file:///tmp/text-only", NSPasteboardTypeString))
            assertEquals(NSDragOperationNone, host.draggingEntered(copy))
            assertFalse(host.performDragOperation(copy))
            host.application(app, openURLs = listOf(urls.last()))
            assertEquals(listOf(paths, paths, listOf(paths.last())), batches)
        } finally {
            board.releaseGlobally()
            host.native.close()
        }
    }

    @Test fun fileDragTracksLocalCoordinatesAndCleansUpOnExitHideAndClose() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val points = mutableListOf<Pt>()
        var exits = 0
        var own = false
        var dropped: Pt? = null
        val host = MacWindow(options) {
            object : FileWindowContent {
                override fun paint(scene: Scene, bounds: Rect) {}
                override fun openFiles(paths: List<String>) = false
                override val acceptsOwnFileDrags get() = own
                override fun fileDragMoved(paths: List<String>, at: Pt): Boolean {
                    points += at
                    return paths == listOf("/tmp/file") && at.x > 10
                }
                override fun fileDragExited() { exits++ }
                override fun dropFiles(paths: List<String>, at: Pt): Boolean {
                    dropped = at
                    return true
                }
            }
        }
        val board = NSPasteboard.pasteboardWithUniqueName()
        try {
            fun write() {
                board.clearContents()
                assertTrue(board.setString("file:///tmp/file", NSPasteboardTypeFileURL))
            }
            write()
            val drag = FileDrag(host.native, board, NSDragOperationCopy)
            drag.source = host.surface
            assertEquals(NSDragOperationNone, host.draggingEntered(drag))
            assertTrue(points.isEmpty())
            own = true
            assertEquals(NSDragOperationNone, host.draggingEntered(drag))
            assertFalse(host.prepareForDragOperation(drag))
            assertEquals(Pt(5.0, options.height - 10.0), points.single())
            drag.x = 20.0
            board.clearContents()
            assertEquals(NSDragOperationCopy, host.draggingUpdated(drag))
            assertTrue(host.performDragOperation(drag))
            assertEquals(points.last(), dropped)
            assertEquals(1, exits)
            write()
            assertEquals(NSDragOperationCopy, host.draggingEntered(drag))
            host.draggingExited(drag)
            assertEquals(2, exits)
            assertFalse(host.performDragOperation(drag))
            assertEquals(NSDragOperationCopy, host.draggingEntered(drag))
            assertTrue(host.owner.hide())
            assertEquals(3, exits)
            assertFalse(host.performDragOperation(drag))
            host.owner.show()
            assertEquals(NSDragOperationCopy, host.draggingEntered(drag))
            host.native.close()
            assertEquals(4, exits)
            assertFalse(host.performDragOperation(drag))
        } finally {
            board.releaseGlobally()
            if (!host.owner.surface.closed) host.native.close()
        }
    }

    @Test fun fileDragItemsAreLocalCopyWritersAndBorrowTheImageOnlyDuringSetup() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val path = NSBundle.mainBundle.executablePath!!
        for (invalid in listOf("", "relative", "//server/share", "/tmp/bad\u0000name", "$path/missing"))
            assertNull(macDragItems(listOf(path, invalid), null, Pt.ZERO))
        val items = assertNotNull(macDragItems(listOf(path, path), null, Pt.ZERO))
        assertEquals(2, items.size)
        val writer = items.first().item as NSPasteboardItem
        assertEquals(fileUri(path), writer.stringForType(NSPasteboardTypeFileURL))
        val image = RasterImage.fromRgba(2, 2, ByteArray(16))
        val single = assertNotNull(macDragItems(listOf(path), image, Pt.ZERO)).single()
        image.close()
        assertEquals(2.0, single.draggingFrame.useContents { size.width })
        assertNull(macDragItems(listOf(path), image, Pt.ZERO))
    }

    @Test fun textMetricsSurvivePrePaintHitTesting() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val probe = TextProbe()
        val host = MacWindow(options) { probe }
        host.native.alphaValue = 0.0
        host.native.ignoresMouseEvents = true
        host.native.animationBehavior = NSWindowAnimationBehaviorNone
        try {
            host.native.orderFront(null)
            val view = host.surface
            val image = assertNotNull(view.bitmapImageRepForCachingDisplayInRect(view.bounds))
            view.cacheDisplayInRect(view.bounds, image)
            probe.check(host.owner)
        } finally { host.native.close() }
    }

    private fun withEditor(fields: (Window, Scene) -> Unit, check: (MacWindow) -> Unit) {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val host = MacWindow(options) { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) = fields(win, scene)
            }
        }
        val window = host.native
        window.alphaValue = 0.0
        window.ignoresMouseEvents = true
        window.animationBehavior = NSWindowAnimationBehaviorNone
        try {
            window.orderFront(null)
            host.drawFields()
            check(host)
        } finally { window.close() }
    }

    private fun MacWindow.drawFields() = owner.paint(TestCanvas(), Rect(0.0, 0.0, 800.0, 360.0), 1.0, false)
    private fun NSTextView.type(text: String) {
        insertText(text, NSMakeRange(NSNotFound.toULong(), 0u))
        didChangeText()
    }

    @Test fun secondaryClickAndControlClickPreserveSelectionAndLeaveMarkedTextToAppKit() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val field = TextField("title", "Title", "AB")
        val point = Pt(280.0, 24.0)
        val menus = mutableListOf<Pt>()
        val host = MacWindow(options) { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    win.field(scene, field, Rect(5.0, 5.0, 220.0, 30.0))
                }
                override fun context(at: Pt, hit: Hit?): Boolean { menus += at; return true }
            }
        }
        val window = host.native
        window.alphaValue = 0.0
        window.ignoresMouseEvents = true
        window.animationBehavior = NSWindowAnimationBehaviorNone
        try {
            window.orderFront(null)
            host.drawFields()
            if (!window.keyWindow) window.becomeKeyWindow()
            host.owner.focus(field)
            val editor = assertNotNull(host.editor)
            editor.setSelectedRange(NSMakeRange(1u, 0u))
            fun send(type: NSEventType, flags: NSEventModifierFlags = 0uL) {
                val at = host.surface.convertPoint(NSMakePoint(point.x, point.y), toView = null)
                window.sendEvent(checkNotNull(NSEvent.mouseEventWithType(type, at, flags,
                    NSProcessInfo.processInfo.systemUptime, window.windowNumber, null, 0, 1, 1f)))
            }
            fun request() {
                send(NSEventTypeRightMouseDown)
                send(NSEventTypeRightMouseUp)
                send(NSEventTypeLeftMouseDown, NSEventModifierFlagControl)
                send(NSEventTypeLeftMouseUp, NSEventModifierFlagControl)
            }
            request()
            assertEquals(listOf(point, point), menus)
            assertEquals(editor, window.firstResponder)
            assertEquals(1uL, editor.selectedRange.useContents { location })
            editor.setMarkedText("pin", NSMakeRange(3u, 0u), NSMakeRange(NSNotFound.toULong(), 0u))
            request()
            assertTrue(editor.hasMarkedText())
            assertEquals(listOf(point, point), menus)
            assertFalse(host.owner.surface.pressed)
            assertEquals(editor, window.firstResponder)
        } finally { window.close() }
    }

    @Test fun markedTextSurvivesMeasurementUntilAValidButtonRelease() {
        for (tick in listOf(false, true)) {
            val title = TextField("name", "Name")
            val button = Rect(240.0, 5.0, 100.0, 30.0)
            val actions = mutableListOf<Int>()
            var clock = 0
            withEditor({ win, scene ->
                val version = clock
                win.field(scene, title, Rect(5.0, 5.0, 220.0, 30.0))
                scene.label("Time $version", Rect(360.0, 4.0, 180.0, 32.0))
                scene.item("done", button, "Done", role = Role.BUTTON) { actions += version }
            }) { host ->
                host.owner.focus(title)
                val window = host.native
                if (!window.keyWindow) window.becomeKeyWindow()
                val editor = assertNotNull(host.editor)
                host.drawFields()
                editor.setMarkedText("pin", NSMakeRange(3u, 0u), NSMakeRange(NSNotFound.toULong(), 0u))
                val at = host.surface.convertPoint(NSMakePoint(button.centerX, button.centerY), toView = null)
                fun mouse(type: NSEventType) = window.sendEvent(checkNotNull(NSEvent.mouseEventWithType(
                    type, at, 0u, NSProcessInfo.processInfo.systemUptime, window.windowNumber, null, 0, 1, 1f)))
                mouse(NSEventTypeLeftMouseDown)
                assertTrue(editor.hasMarkedText())
                if (tick) {
                    clock++
                    host.owner.invalidate()
                }
                assertFalse(host.owner.surface.key(Key("enter")))
                assertFalse(host.owner.surface.context(button.center))
                assertTrue(editor.hasMarkedText())
                mouse(NSEventTypeLeftMouseUp)
                assertEquals(listOf(clock), actions)
                assertNull(host.editor)
                assertEquals("pin", title.text)
            }
        }
    }

    @Test fun draggingOffAButtonLeavesTheOriginalEditorFocused() {
        val title = TextField("title", "Title", "AB")
        val button = Rect(240.0, 5.0, 100.0, 30.0)
        var actions = 0
        withEditor({ win, scene ->
            win.field(scene, title, Rect(5.0, 5.0, 220.0, 30.0))
            scene.item("done", button, "Done", role = Role.BUTTON) { actions++ }
        }) { host ->
            host.owner.focus(title)
            val window = host.native
            if (!window.keyWindow) window.becomeKeyWindow()
            val editor = assertNotNull(host.editor)
            editor.setSelectedRange(NSMakeRange(1u, 0u))
            assertEquals(editor, window.firstResponder)
            fun mouse(type: NSEventType, x: Double) {
                val at = host.surface.convertPoint(NSMakePoint(x, button.centerY), toView = null)
                window.sendEvent(checkNotNull(NSEvent.mouseEventWithType(type, at, 0u,
                    NSProcessInfo.processInfo.systemUptime, window.windowNumber, null, 0, 1, 1f)))
            }
            mouse(NSEventTypeLeftMouseDown, button.centerX)
            assertTrue(host.owner.surface.pressed)
            assertEquals(editor, window.firstResponder)
            mouse(NSEventTypeLeftMouseDragged, button.right + 20)
            mouse(NSEventTypeLeftMouseUp, button.right + 20)
            assertFalse(host.owner.surface.pressed)
            assertEquals(0, actions)
            assertEquals(editor, window.firstResponder)
            editor.type("X")
            assertEquals("AXB", title.text)
            mouse(NSEventTypeLeftMouseDown, button.centerX)
            mouse(NSEventTypeLeftMouseUp, button.centerX)
            assertEquals(1, actions)
            assertNull(host.editor)
            assertEquals(host.surface, window.firstResponder)
        }
    }

    @Test fun modalPageFieldAcceptsImmediateTypingAndOwnsNativeCommands() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val page = TextField("page", "Page", "128")
        val body = TextField("search", "Search", "unchanged")
        val box = Rect(12.0, 16.0, 180.0, 32.0)
        val commands = mutableListOf<String>()
        var visible = false
        val host = MacWindow(options) { window ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    window.field(scene, body, box)
                    if (!visible) return
                    scene.modal()
                    scene.shield("shade", bounds)
                    window.field(scene, page, box)
                }
                override fun key(event: Key): Boolean {
                    if (event.name != "j") return false
                    visible = true
                    window.invalidate()
                    window.focus(page, selectAll = true)
                    return true
                }
                override fun fieldKey(field: TextField, event: Key): Boolean {
                    assertSame(page, field)
                    commands += event.name + " " + field.text
                    visible = false
                    window.finishText()
                    window.invalidate()
                    return true
                }
            }
        }
        val native = host.native
        fun send(code: UShort, text: String) {
            native.sendEvent(assertNotNull(NSEvent.keyEventWithType(NSEventTypeKeyDown, NSMakePoint(0.0, 0.0),
                0uL, NSProcessInfo.processInfo.systemUptime, native.windowNumber, null, text, text, false, code)))
        }
        try {
            native.alphaValue = 0.0
            native.ignoresMouseEvents = true
            native.animationBehavior = NSWindowAnimationBehaviorNone
            native.orderFront(null)
            if (!native.keyWindow) native.becomeKeyWindow()
            native.makeFirstResponder(host.surface)
            host.surface.accessibilityChildren()
            host.drawFields()
            send(38u, "j")
            assertTrue(visible)
            val editor = assertNotNull(host.editor, "the opening key must focus the modal field before repaint")
            assertEquals(editor, native.firstResponder)
            assertEquals(3uL, editor.selectedRange.useContents { length })
            send(26u, "7")
            assertEquals("7", page.text)
            host.drawFields()
            assertEquals(editor, host.surface.accessibilityFocusedUIElement())
            assertEquals(listOf<Any>(editor), host.surface.accessibilityChildren())
            editor.setMarkedText("pin", NSMakeRange(3u, 0u), NSMakeRange(NSNotFound.toULong(), 0u))
            assertTrue(editor.hasMarkedText())
            val range = editor.selectedRange
            host.owner.focus(page, selectAll = true)
            assertTrue(NSEqualRanges(range, editor.selectedRange))
            assertFalse(host.owner.surface.key(Key("enter")))
            assertFalse(host.owner.surface.key(Key("escape")))
            assertTrue(commands.isEmpty())
            editor.type("2")
            assertEquals("72", page.text)
            send(36u, "\r")
            assertNull(host.editor)
            assertEquals(host.surface, native.firstResponder)
            host.drawFields()
            send(38u, "j")
            assertEquals(2uL, assertNotNull(host.editor).selectedRange.useContents { length })
            send(53u, "\u001b")
            assertNull(host.editor)
            assertEquals(listOf("enter 72", "escape 72"), commands)
            assertEquals("unchanged", body.text)
        } finally { native.close() }
    }

    @Test fun tabImmediatelyAfterSwitchingContentEditsTheNewField() {
        val first = TextField("first", "First", "原文")
        val next = TextField("next", "Next")
        var current = first
        withEditor({ win, scene ->
            win.field(scene, current, Rect(5.0, 5.0, 220.0, 30.0))
        }) { host ->
            host.owner.focus(first)
            host.owner.finishText()
            current = next
            host.owner.invalidate()
            assertTrue(host.owner.surface.key(Key("tab", false, false, false, false), false))
            val editor = assertNotNull(host.editor)
            editor.type("X")
            host.drawFields()
            assertEquals("原文", first.text)
            assertEquals("X", next.text)
            assertEquals(editor, host.editor)
        }
    }

    @Test fun aLongSingleLineScrollsToTheCaretEvenAfterResizeAndReopening() {
        val title = TextField("title", "Title")
        var width = 360.0
        withEditor({ win, scene ->
            win.field(scene, title, Rect(5.0, 5.0, width, 30.0))
        }) { host ->
            fun assertEndVisible(view: NSTextView) {
                host.native.displayIfNeeded()
                val layout = assertNotNull(view.layoutManager)
                val container = assertNotNull(view.textContainer)
                layout.ensureLayoutForTextContainer(container)
                val glyphs = layout.glyphRangeForTextContainer(container)
                val end = layout.characterRangeForGlyphRange(glyphs, null).useContents { location + length }
                assertEquals(100uL, end, "single line was truncated by the original viewport")
                assertEquals(end, view.selectedRange.useContents { location })
                val caret = layout.boundingRectForGlyphRange(NSMakeRange(99u, 1u), container)
                    .useContents { origin.x + size.width } + view.textContainerOrigin.useContents { x }
                view.visibleRect.useContents {
                    assertTrue(origin.x > 0.0 && caret in origin.x..(origin.x + size.width + 1),
                        "caret at $caret outside viewport ${origin.x} + ${size.width}")
                }
            }
            host.owner.focus(title)
            val editor = assertNotNull(host.editor)
            editor.type("a".repeat(100))
            assertEndVisible(editor)
            for (size in listOf(560.0, 138.0)) {
                width = size
                host.drawFields()
                assertEquals(editor, host.editor)
                assertEndVisible(editor)
            }
            host.owner.finishText()
            host.owner.focus(title)
            assertEndVisible(assertNotNull(host.editor))
        }
    }

    @Test fun aSingleLineSitsInTheMiddleAndKeepsItsBaselineWithAFallbackFont() {
        val title = TextField("title", "Title")
        var height = 24.0
        withEditor({ win, scene ->
            win.field(scene, title, Rect(5.0, 5.0, 200.0, height))
        }) { host ->
            host.owner.focus(title)
            val view = assertNotNull(host.editor)
            fun baseline(): Double {
                val layout = assertNotNull(view.layoutManager)
                val text = assertNotNull(view.textContainer)
                layout.ensureLayoutForTextContainer(text)
                val top = view.textContainerOrigin.useContents { y }
                val used = layout.usedRectForTextContainer(text).useContents { size.height }
                assertEquals(height / 2, top + used / 2, 1.0, view.string)
                return top + layout.locationForGlyphAtIndex(0u).useContents { y }
            }
            view.type("Title")
            val latin = baseline()
            view.selectAll(null)
            view.type("潮线以北")
            assertEquals(latin, baseline(), 1.0)
            height = 40.0
            host.drawFields()
            baseline()
        }
    }

    @Test fun insertingAndPastingLineBreaksKeepsTheWholeTitleEditable() {
        val title = TextField("title", "Title")
        withEditor({ win, scene ->
            win.field(scene, title, Rect(5.0, 5.0, 250.0, 30.0))
        }) { host ->
            host.owner.focus(title)
            val view = assertNotNull(host.editor)
            view.type("A\nB")
            view.type("Z")
            assertEquals("A BZ", view.string)
            assertEquals(view.string, title.text)
            view.setSelectedRange(NSMakeRange(2u, 1u))
            val pasteboard = NSPasteboard.pasteboardWithUniqueName()
            try {
                assertTrue(pasteboard.setString("甲\r\n乙\n丙", NSPasteboardTypeString))
                view.readSelectionFromPasteboard(pasteboard)
            } finally { pasteboard.releaseGlobally() }
            assertEquals("A 甲 乙 丙Z", view.string)
            assertEquals(view.string, title.text)
            assertEquals(7uL, view.selectedRange.useContents { location })
            view.type("!")
            assertEquals("A 甲 乙 丙!Z", title.text)
        }
    }

    @Test fun textAreaUsesWrappingAppKitEditorAndSubmitsOnlyWithCommand() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        var submitted = 0
        val field = TextField("message", "Message", "first\n\tsecond",
            multiline = true, onSubmit = { submitted++ })
        val design = DesignSystem { Theme(false) }
        val host = MacWindow(design.options("test.area", "Area", 250, 160)) { window ->
            design.content(window) { textArea(field, rows = 6) }
        }
        val native = host.native
        fun enter(flags: NSEventModifierFlags) {
            val key = assertNotNull(NSEvent.keyEventWithType(NSEventTypeKeyDown, NSMakePoint(0.0, 0.0),
                flags, NSProcessInfo.processInfo.systemUptime, native.windowNumber, null, "\r", "\r", false, 36u))
            if (flags == 0uL) native.sendEvent(key) else assertTrue(host.surface.performKeyEquivalent(key))
        }
        try {
            native.alphaValue = 0.0
            native.ignoresMouseEvents = true
            native.animationBehavior = NSWindowAnimationBehaviorNone
            native.orderFront(null)
            host.drawFields()
            host.owner.focus(field)
            val editor = assertNotNull(host.editor)
            assertTrue(assertNotNull(editor.textContainer).widthTracksTextView)
            assertFalse(editor.horizontallyResizable)
            enter(0uL)
            assertTrue(field.text.endsWith("\n"))
            assertEquals(0, submitted)
            host.drawFields()
            enter(NSEventModifierFlagCommand)
            assertEquals(1, submitted)
            assertNull(host.editor)
        } finally { native.close() }
    }

    @Test fun switchingFieldsEndsThePreviousUndoHistory() {
        val title = TextField("title", "Title", "A")
        val body = TextField("body", "Body", multiline = true)
        withEditor({ win, scene ->
            win.field(scene, title, Rect(5.0, 5.0, 240.0, 30.0))
            win.field(scene, body, Rect(5.0, 45.0, 240.0, 80.0))
        }) { host ->
            host.owner.focus(title)
            val old = assertNotNull(host.editor)
            old.type("ZZZ")
            old.breakUndoCoalescing()
            val previous = assertNotNull(old.undoManager())
            assertTrue(previous.canUndo)
            assertTrue(host.owner.surface.key(Key("tab", false, false, false, false), false))
            val editor = assertNotNull(host.editor)
            val active = assertNotNull(editor.undoManager())
            assertFalse(active.canUndo, "the new editor inherited changes from the old one")
            assertFalse(previous.canUndo)
            editor.type("中文")
            editor.breakUndoCoalescing()
            assertTrue(active.canUndo)
            assertTrue(editor.tryToPerform(NSSelectorFromString("undo:"), null))
            assertEquals("", editor.string)
            assertEquals("", body.text)
            assertTrue(editor.tryToPerform(NSSelectorFromString("redo:"), null))
            assertEquals("中文", body.text)
            assertEquals("AZZZ", title.text)
            assertEquals(title.text, old.string)
        }
    }

    private fun closeEditor(): Triple<WeakReference<MacWindow>, WeakReference<WindowContent>, NSAccessibilityElement> {
        val field = TextField("name", "Name")
        lateinit var view: WindowContent
        val host = MacWindow(options) { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    win.field(scene, field, Rect(5.0, 5.0, 140.0, 30.0))
                    scene.item("finish", Rect(160.0, 5.0, 60.0, 30.0), "Finish", role = Role.BUTTON) { win.finishText() }
                }
            }.also { view = it }
        }
        host.native.alphaValue = 0.0
        host.native.ignoresMouseEvents = true
        host.native.animationBehavior = NSWindowAnimationBehaviorNone
        host.native.orderFront(null)
        host.surface.accessibilityChildren()
        host.owner.paint(TestCanvas(), Rect(0.0, 0.0, 500.0, 300.0), 1.0, false)
        val button = host.surface.accessibilityChildren().last() as NSAccessibilityElement
        host.owner.focus(field)
        assertNotNull(host.editor)
        host.owner.surface.after(60_000) { host.owner.invalidate() }
        host.native.close()
        assertNull(host.editor)
        return Triple(WeakReference(host), WeakReference(view), button)
    }

    @Test fun closingWithAnActiveEditorReleasesTheHostAndContent() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val windows = List(3) { autoreleasepool { closeEditor() } }
        windows.forEach { assertFalse(it.third.accessibilityPerformPress()) }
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
                    scene.fill(bounds, scene.colors.surface)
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
            host.owner.surface.press(box.center)
            host.owner.surface.release(box.center)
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
