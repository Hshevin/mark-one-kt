@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import kotlin.test.*

class MacWorkspaceTest {
    private val app = NSApplication.sharedApplication
    private val field = TextField("value", "Label", "A long title")
    private lateinit var workspace: Workspace

    private fun host(check: (MacWindow) -> Unit) {
        app.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val main = MacWindow(options) { window ->
            window.workspace("test", docking = DockOptions()) {
                center { _, _ -> }
                panel("tools", "Tools", Dock.left(210.0)) { scene, _ ->
                    this.window!!.field(scene, field, Rect(10.0, 30.0, 170.0, 32.0))
                }
                panel("layers", "Layers", Dock.right()) { _, _ -> }
                panel("props", "Properties", Dock.Tab("layers")) { _, _ -> }
            }.also { workspace = it }
        }
        main.native.alphaValue = 0.0
        main.native.ignoresMouseEvents = true
        main.native.animationBehavior = NSWindowAnimationBehaviorNone
        try {
            main.native.orderFront(null)
            if (!main.native.keyWindow) main.native.becomeKeyWindow()
            main.draw()
            check(main)
        } finally { main.native.close() }
    }

    private fun MacWindow.draw() {
        val rep = assertNotNull(surface.bitmapImageRepForCachingDisplayInRect(surface.bounds))
        surface.cacheDisplayInRect(surface.bounds, rep)
    }

    private fun MacWindow.send(type: NSEventType, at: Pt) {
        val point = surface.convertPoint(NSMakePoint(at.x, at.y), toView = null)
        native.sendEvent(assertNotNull(NSEvent.mouseEventWithType(type, point, 0u,
            NSProcessInfo.processInfo.systemUptime, native.windowNumber, null, 0, 1, 1f)))
    }

    private fun MacWindow.handle(id: String) = owner.surface.targets.single { it.id == "test/dock/drag/$id" }.at.center

    @Test fun realMouseCapturePreviewEscapeBlurAndCommitKeepTheFieldAndItsSelection() = host { host ->
        host.owner.focus(field)
        val editor = assertNotNull(host.editor)
        editor.setSelectedRange(NSMakeRange(2u, 3u))
        val initial = workspace.save()
        val from = host.handle("tools")
        val to = Pt(410.0, 180.0)
        fun preview() {
            host.send(NSEventTypeLeftMouseDown, from)
            host.send(NSEventTypeLeftMouseDragged, to)
            host.draw()
            assertEquals(initial, workspace.save())
            assertTrue(workspace.dragging)
        }
        preview()
        assertTrue(host.owner.surface.key(Key("escape")))
        host.send(NSEventTypeLeftMouseUp, to)
        host.draw()
        assertEquals(initial, workspace.save())
        preview()
        host.native.resignKeyWindow()
        host.send(NSEventTypeLeftMouseUp, to)
        host.draw()
        assertEquals(initial, workspace.save())
        if (!host.native.keyWindow) host.native.becomeKeyWindow()
        preview()
        host.send(NSEventTypeLeftMouseUp, to)
        host.draw()
        assertTrue(workspace.isFloating("tools"))
        assertSame(field, host.owner.surface.editing)
        assertEquals(editor, host.editor)
        assertEquals(2uL to 3uL, editor.selectedRange.useContents { location to length })
    }

    @Test fun temporaryOverlapHidesAndReshowsTheAppKitEditorAndRetiresTheFieldAction() = host { host ->
        val surface = host.owner.surface
        surface.enableSemantics()
        host.owner.focus(field)
        host.draw()
        val editor = assertNotNull(host.editor)
        editor.setSelectedRange(NSMakeRange(1u, 2u))
        val before = surface.semantics.nodes.single { it.info.id == "value" }
        assertTrue(workspace.dock("layers", Dock.Floating(Rect(10.0, 20.0, 250.0, 160.0))))
        host.draw()
        assertTrue(editor.isHiddenOrHasHiddenAncestor())
        assertFalse(surface.perform(before.serial, Act.FOCUS))
        assertEquals(host.surface, host.native.firstResponder)
        assertTrue(workspace.close("layers"))
        host.draw()
        assertFalse(editor.isHiddenOrHasHiddenAncestor())
        assertEquals(editor, host.native.firstResponder)
        assertEquals(1uL to 2uL, editor.selectedRange.useContents { location to length })
        assertTrue(workspace.close("tools"))
        host.draw()
        assertNull(host.editor)
    }

    private fun pump(until: () -> Boolean) {
        val deadline = NSDate.dateWithTimeIntervalSinceNow(2.0)
        while (!until() && deadline.timeIntervalSinceNow > 0)
            NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01))
        assertTrue(until(), "Timed out waiting for the next native frame or close")
    }

    private fun paletteWindow() = app.windows.filterIsInstance<NSWindow>()
        .filter { it.title.startsWith("${options.title} · 面板") }
        .mapNotNull { it.delegate as? MacWindow }.single()

    @Test fun repeatedStartupRestoresRollBackTogetherAndDisposeCancelsPendingCreation() {
        DockWindowsTest().restoreDuringCreation(::pump)
    }

    @Test fun aPresetCanSwapTwoEditingPanelsBetweenExistingWindows() {
        DockWindowsTest().swapEditors(::pump)
    }

    @Test fun aPaletteOverTheCanvasReceivesADropEvenAfterTheOwnerBecomesKey() = host { main ->
        assertTrue(workspace.detach("props"))
        val child = paletteWindow()
        val owner = main.desktop.frame.bounds
        child.desktop.place(Rect(owner.x + 270, owner.y + 115, 250.0, 280.0))
        child.draw()
        assertTrue(child.native.level > main.native.level)
        assertTrue(child.native.hidesOnDeactivate)
        main.desktop.activate()
        if (!main.native.keyWindow) main.native.becomeKeyWindow()
        main.draw()
        val target = child.desktop.frame.bounds.center
        assertTrue(main.desktop.frame.contains(target))
        val at = main.desktop.frame.toLocal(target)
        main.send(NSEventTypeLeftMouseDown, main.handle("layers"))
        main.send(NSEventTypeLeftMouseDragged, at)
        assertEquals("合并标签", workspace.drag?.preview?.label,
            "Main ${main.desktop.frame}, palette ${child.desktop.frame}")
        main.send(NSEventTypeLeftMouseUp, at)
        assertTrue(workspace.isDetached("layers"))
        assertEquals(listOf("props", "layers"), workspace.layout.tabs("props")?.ids)
    }

    @Test fun tearOffCreatesARealWindowAndTheSameFieldFollowsTheTabBack() = host { main ->
        main.owner.focus(field)
        assertNotNull(main.editor)
        val start = main.handle("tools")
        val outside = Pt(940.0, 140.0)
        main.send(NSEventTypeLeftMouseDown, start)
        main.send(NSEventTypeLeftMouseDragged, outside)
        main.draw()
        assertFalse(workspace.isDetached("tools"))
        assertEquals("独立窗口", workspace.drag?.preview?.label)
        main.send(NSEventTypeLeftMouseUp, outside)
        assertTrue(workspace.isDetached("tools"))
        val child = paletteWindow()
        assertNotEquals(main.native.windowNumber, child.native.windowNumber)
        assertTrue(child.native.visible)
        child.draw()
        main.draw()
        pump { child.editor != null }
        assertNull(main.editor)
        assertSame(field, child.owner.surface.editing)

        val back = child.desktop.frame.toLocal(main.desktop.frame.toDesktop(Pt(4.0, 270.0)))
        val grip = child.handle("tools")
        // The transparent accessory test app does not activate the desktop on orderFront.
        if (!child.native.keyWindow) child.native.becomeKeyWindow()
        child.send(NSEventTypeLeftMouseDown, grip)
        assertTrue(child.owner.surface.pressed, "AppKit missed child press at $grip. Key window=${child.native.keyWindow}")
        assertNotNull(workspace.drag, "Wrong child hit ${child.owner.surface.pressedId}")
        child.send(NSEventTypeLeftMouseDragged, back)
        assertTrue(workspace.dragging, "No drag to $back")
        assertNotNull(workspace.drag?.preview, "No preview for $back, from ${child.desktop.frame} to ${main.desktop.frame}")
        main.draw()
        child.draw()
        assertEquals(0, workspace.drag?.preview?.window)
        assertEquals("停靠到左侧", workspace.drag?.preview?.label)
        child.send(NSEventTypeLeftMouseUp, back)
        main.draw()
        pump { child.owner.surface.closed && main.editor != null }
        assertFalse(workspace.isDetached("tools"))
        assertFalse(child.native.visible)
        assertSame(field, main.owner.surface.editing)
        assertEquals("A long title", field.text)
    }

    @Test fun windowCloseAndPresetRestoreRecreateOnlyTheHost() = host { main ->
        assertTrue(workspace.detach("layers"))
        val child = paletteWindow()
        child.draw()
        val frame = child.desktop.frame.bounds
        val moved = frame.translate(22.0, 12.0)
        child.desktop.place(moved)
        val expected = child.desktop.frame.bounds
        workspace.savePreset("editing")
        child.native.performClose(null)
        assertFalse(workspace.isOpen("layers"))
        assertTrue(workspace.isOpen("props"))
        assertTrue(workspace.restorePreset("editing"))
        val next = paletteWindow()
        next.draw()
        assertNotSame(next.owner, child.owner)
        assertEquals(expected, next.desktop.frame.bounds)
        assertTrue(workspace.isDetached("layers"))
        workspace.reset()
        pump { next.owner.surface.closed }
        main.draw()
        assertFalse(workspace.isDetached("layers"))
        assertTrue(workspace.isSelected("layers"))
    }
}
