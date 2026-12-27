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
            window.workspace("test") {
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
}
