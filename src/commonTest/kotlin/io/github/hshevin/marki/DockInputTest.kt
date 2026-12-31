package io.github.hshevin.marki

import kotlin.test.*

class DockInputTest {
    private val bounds = Rect(0.0, 0.0, 1000.0, 700.0)
    private var origin = Pt(40.0, 60.0)
    private val calls = mutableListOf<Any>()
    private class Peer : SurfacePeer {
        override fun redraw() {}
        override fun copy(text: String) = false
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit() = null
    }

    private inner class Events(val id: String) : SurfaceContent {
        override fun context(at: Pt, hit: Hit?): Boolean {
            calls.add(listOf(id, at, hit?.id))
            return true
        }
        override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) {
            calls.add(listOf(id, at, clicks, shift, middle, hit))
        }
        override fun drag(at: Pt) { calls.add(at) }
        override fun release(at: Pt) { calls.add(listOf(id, at)) }
        override fun cancel() { calls += "cancel $id" }
        override fun blur() { calls += "blur $id" }
        override fun key(event: Key): Boolean { calls += "key $id ${event.name}"; return true }
        override fun keyUp(event: Key) { calls += "up $id ${event.name}" }
        override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {
            calls.add(listOf(id, at, dx, dy, zoom))
        }
        override fun activate(hit: Hit) { calls += "activate $id"; hit.run() }
    }

    private fun host(editable: Boolean): Pair<Workspace, Surface> {
        val workspace = Workspace("view", {}, docking = if (editable) DockOptions() else null) {
            center(input = Events("center")) { _, _ -> }
            panel("a", "A", Dock.left(200.0), input = Events("a")) { scene, _ ->
                scene.item("app", Rect(10.0, 10.0, 90.0, 35.0), "Action", role = Role.BUTTON) { calls += "action" }
            }
            panel("b", "B", Dock.Tab("a"), input = Events("b")) { _, _ -> }
            panel("float", "Float", Dock.Floating(Rect(320.0, 120.0, 180.0, 200.0)), input = Events("float")) { _, _ -> }
            panel("top", "Top", Dock.Floating(Rect(400.0, 168.0, 200.0, 220.0))) { _, _ -> }
        }
        val surface = Surface(Peer(), workspace)
        draw(workspace, surface)
        return workspace to surface
    }

    private fun draw(workspace: Workspace, surface: Surface) {
        surface.frame(1.5) { hits, hover, pressed ->
            val scene = Scene(TestCanvas(), palette, 1.5, hits, hover, pressed)
            surface.describe(scene, bounds) {
                scene.inside(Rect(20.0, 30.0, 930.0, 660.0)) {
                    workspace.paint(scene, Rect(origin.x - 20, origin.y - 30, 840.0, 590.0))
                }
            }
        }
    }

    @Test fun fixedPanelsKeepRawInputAcrossMotionAndZoomAndChildButtonsWin() {
        val (workspace, surface) = host(false)
        val start = origin
        val point = start + Pt(135.0, 90.0)
        surface.press(point, 2, shift = true)
        origin += Pt(34.0, 18.0)
        draw(workspace, surface)
        surface.move(start + Pt(460.0, 220.0))
        surface.release(start + Pt(470.0, 245.0))
        surface.wheel(origin + Pt(135.0, 90.0), -1.0, .5, zoom = true, steps = true)
        assertTrue(surface.key(Key("f2")))
        surface.keyUp(Key("f2"))
        val button = origin + Pt(34.0, 52.0)
        surface.press(button)
        surface.release(button)
        assertEquals(listOf<Any>(listOf("a", Pt(135.0, 58.0), 2, true, false, null),
            Pt(460.0, 188.0), listOf("a", Pt(470.0, 213.0)),
            listOf("a", Pt(135.0, 58.0), -36.0, 18.0, true),
            "key a f2", "up a f2", "activate a", "action"), calls)
        surface.close()
    }

    @Test fun contextUsesPanelCoordinatesAndNeverLeaksChromeOrPiercesAnUpperPanel() {
        for (editable in listOf(false, true)) {
            val (workspace, surface) = host(editable)
            calls.clear()
            assertTrue(surface.context(origin + Pt(34.0, 52.0)))
            assertTrue(surface.context(origin + Pt(365.0, 212.0)))
            assertFalse(surface.context(origin + Pt(450.0, 250.0)))
            assertFalse(surface.context(origin + Pt(360.0, 135.0)))
            if (editable) {
                workspace.showPanels()
                draw(workspace, surface)
                assertFalse(surface.context(origin + Pt(34.0, 52.0)))
            }
            assertEquals(listOf<Any>(listOf("a", Pt(34.0, 20.0), "app"),
                listOf("float", Pt(45.0, 60.0), null)), calls)
            surface.close()
        }
    }

    @Test fun middleAndWheelDoNotPierceAForegroundWithoutInputOrTheModalMenu() {
        val (workspace, surface) = host(true)
        val blocked = origin + Pt(450.0, 250.0)
        val exposed = origin + Pt(365.0, 212.0)
        fun input(at: Pt) {
            surface.wheel(at, 2.0, 3.0)
            surface.press(at, middle = true)
            surface.release(at, middle = true)
        }
        input(blocked)
        input(origin + Pt(360.0, 135.0))
        assertTrue(calls.isEmpty())
        input(exposed)
        assertEquals(listOf<Any>(listOf("float", Pt(45.0, 60.0), 2.0, 3.0, false),
            listOf("float", Pt(45.0, 60.0), 1, false, true, null),
            listOf("float", Pt(45.0, 60.0))), calls)
        calls.clear()
        workspace.showPanels()
        draw(workspace, surface)
        input(exposed)
        input(origin + Pt(270.0, 300.0))
        assertTrue(calls.isEmpty())
        surface.close()
    }

    @Test fun changingTabsCancelsTheOriginalReceiverAndClearsItsPressedKeys() {
        val (workspace, surface) = host(false)
        val point = origin + Pt(150.0, 180.0)
        surface.press(point)
        surface.key(Key("z"))
        workspace.show("b")
        surface.release(point)
        surface.keyUp(Key("z"))
        draw(workspace, surface)
        surface.key(Key("x"))
        assertEquals(listOf<Any>(listOf("a", Pt(150.0, 148.0), 1, false, false, null), "key a z",
            "cancel a", "blur a", "key b x"), calls)
        surface.close()
    }
}
