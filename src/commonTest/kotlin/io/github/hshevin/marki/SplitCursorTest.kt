package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import kotlin.test.*

/** Exercise the same design component from the native and the offscreen cursor tests.
 * Points in these tests denote the centre of an eight-unit grip. */
internal class CursorDivider(private val id: String, private val axis: Axis = Axis.HORIZONTAL) {
    private val ui = UiState(id + "-host", onRedraw = {})
    private val theme = Theme(false)

    fun draw(
        scene: Scene, box: Rect, center: Double, min: Double = 4.0, max: Double = Double.POSITIVE_INFINITY,
        update: (Double) -> Unit = {},
    ) {
        val layout = SplitLayout(axis, divider = 8.0, minFirst = min - 4, maxFirst = max - 4)
        val room = (axis.length(box) - layout.divider).coerceAtLeast(1.0)
        val ratio = ((center - 4) / room).coerceIn(0.0, 1.0)
        ui.paintOverlay(scene, box, box, theme) {
            splitView(id, id, ratio, layout, onPreview = { update(4 + it * room) },
                onCommit = { update(4 + it * room) }, first = {}, second = {})
        }
    }
}


class SplitCursorTest {
    private val box = Rect(0.0, 0.0, 320.0, 240.0)
    private val x = Pt(100.0, 25.0)
    private val y = Pt(250.0, 150.0)
    private val outside = Pt(410.0, 270.0)

    private class Panel {
        private val columns = CursorDivider("col")
        private val rows = CursorDivider("row", Axis.VERTICAL)
        var width = 100.0
        var locked = false
        var showRow = true
        val changes = mutableListOf<Axis?>()
        val surface = Surface(object : SurfacePeer {
            override fun redraw() {}
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
            override fun copy(text: String) = false
        }, object : SurfaceContent {}).apply { cursor.changed = { changes.add(it) } }

        fun draw(extra: Scene.() -> Unit = {}) {
            val bounds = Rect(0.0, 0.0, 320.0, 240.0)
            surface.frame(1.25) { hits, over, down ->
                val scene = Scene(TestCanvas(), palette, 1.25, hits, over, down)
                surface.describe(scene, bounds) {
                    columns.draw(scene, bounds, width, 50.0, if (locked) 50.0 else 200.0) { width = it }
                    if (showRow) rows.draw(scene, bounds, 150.0)
                    scene.extra()
                }
            }
        }
    }

    @Test fun cursorFollowsTheTopHitUntilCaptureThenRechecksTheReleaseLocation() {
        val panel = Panel()
        val host = panel.surface
        panel.draw()
        assertNull(host.resizeCursor(Pt.ZERO))
        assertEquals(Axis.VERTICAL, host.resizeCursor(Pt(x.x, y.y)))
        host.move(x)
        host.move(x.copy(x = 102.25))
        host.press(x)
        host.move(y)
        panel.draw()
        assertEquals(200.0, panel.width)
        assertEquals(Axis.HORIZONTAL, host.resizeCursor(y))
        host.move(outside)
        host.pointerExited()
        assertEquals(listOf<Axis?>(Axis.HORIZONTAL), panel.changes)
        host.release(y)
        assertEquals(Axis.VERTICAL, panel.changes.last())
        host.pointerExited()
        assertNull(panel.changes.last())
        host.move(y)
        host.press(y)
        host.move(outside)
        host.release(outside)
        assertEquals(listOf(Axis.HORIZONTAL, Axis.VERTICAL, null, Axis.VERTICAL, null), panel.changes)
        host.close()
    }

    @Test fun escapeRollsBackAndResolvesTheOtherGripWithoutReplayingAMotion() {
        val panel = Panel()
        val host = panel.surface
        panel.draw()
        host.press(x)
        host.move(y)
        assertEquals(200.0, panel.width)
        assertTrue(host.key(Key("escape")))
        assertEquals(100.0, panel.width)
        assertEquals(listOf<Axis?>(Axis.HORIZONTAL, Axis.VERTICAL), panel.changes)
        host.release(y)
        host.blur()
        panel.draw()
        assertNull(panel.changes.last())
        host.move(x)
        host.close()
        assertNull(panel.changes.last())
        assertNull(host.resizeCursor(x))
    }

    @Test fun exitDuringCaptureThenCancelDoesNotRestoreTheLastInsideHit() {
        val panel = Panel()
        val host = panel.surface
        panel.draw()
        host.press(x)
        host.pointerExited()
        panel.draw()
        assertEquals(listOf<Axis?>(Axis.HORIZONTAL), panel.changes)
        host.cancelPointer()
        assertEquals(100.0, panel.width)
        assertNull(panel.changes.last())
        host.close()
    }

    @Test fun aStationaryPointerTracksLockingOcclusionAndRetirementEvenDuringADrag() {
        val panel = Panel()
        val host = panel.surface
        panel.draw()
        host.move(x)
        panel.locked = true
        panel.draw()
        assertNull(panel.changes.last())
        assertNull(host.resizeCursor(Pt(50.0, 15.0)))
        panel.locked = false
        panel.draw()
        assertEquals(Axis.HORIZONTAL, panel.changes.last())
        panel.draw { shield("popup", box) }
        assertNull(panel.changes.last())
        panel.draw()
        host.press(x)
        host.move(x.copy(x = 125.0))
        panel.locked = true
        panel.draw()
        assertNull(panel.changes.last())
        host.release(x)
        assertEquals(100.0, panel.width)
        host.move(y)
        host.overlay(Controls {})
        assertNull(panel.changes.last())
        host.overlay(null)
        assertEquals(Axis.VERTICAL, panel.changes.last())
        panel.showRow = false
        panel.draw()
        assertNull(panel.changes.last())
        host.close()
    }

    @Test fun clippingOffsetsAndNestedRotationUseTheActualHitInsteadOfTheBoundingBox() {
        val controls = Controls {}
        val scene = controls.scene(TestCanvas(), palette, 2.0)
        scene.inside(Rect(30.0, 20.0, 190.0, 80.0)) {
            CursorDivider("grip").draw(scene, box, 100.0)
        }
        assertEquals(Axis.HORIZONTAL, controls.resizeCursor(Pt(130.0, 40.0)))
        assertNull(controls.resizeCursor(Pt(130.0, 110.0)))
        scene.drag("plain", box, move = {})
        assertNull(controls.resizeCursor(Pt(130.0, 40.0)))
        val rotated = controls.scene(TestCanvas(), palette, 2.0)
        val turn = Affine.rotation(kotlin.math.PI / 6)
        rotated.groupLayer(box, turn, null) {
            rotated.groupLayer(box, turn, null) {
                CursorDivider("grip").draw(rotated, box, 100.0)
            }
        }
        val hit = controls.hits.single()
        assertEquals(Axis.VERTICAL, controls.resizeCursor((turn * turn).map(Pt(100.0, 10.0))))
        assertNull(controls.resizeCursor(hit.at.topLeft))
        controls.clear()
        assertNull(controls.resizeCursor(hit.at.center))
    }

    @Test fun standalonePagesWithoutGripsDoNotRecheckUnrelatedTargetsOnEveryFrame() {
        var checks = 0
        var split = false
        val peer = object : WindowPeer {
            override fun redraw() {}
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
            override fun copy(text: String) = false
            override fun paste(): String? = null
            override fun chooseFile(title: String): String? = null
            override fun confirm(message: String, accept: String, cancel: String) = false
            override fun requestClose() {}
        }
        val window = Window(options, peer) { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    scene.hit("ordinary", bounds) {}
                    win.surface.targets.last().precise = { checks++; true }
                    if (split) CursorDivider("col").draw(scene, bounds, 100.0)
                }
            }
        }
        val changes = mutableListOf<Axis?>()
        window.surface.cursor.changed = { changes.add(it) }
        fun paint() = window.paint(TestCanvas(), box, 1.0, false)
        paint()
        window.surface.move(x)
        assertEquals(1, checks)
        repeat(50) { paint(); assertNull(window.surface.resizeCursor(x)) }
        assertEquals(1, checks)
        split = true
        paint()
        assertEquals(Axis.HORIZONTAL, changes.last())
        split = false
        paint()
        assertNull(changes.last())
        assertEquals(1, checks)
        window.closed()
    }

    @Test fun aRawGestureOrReplacedGripNeverBorrowsAnUnrelatedCursor() {
        val panel = Panel()
        val host = panel.surface
        panel.draw()
        host.press(Pt.ZERO)
        host.move(x)
        assertNull(host.resizeCursor(x))
        host.release(x)
        assertEquals(Axis.HORIZONTAL, panel.changes.last())
        host.press(x)
        panel.draw { modal(); shield("col/divider", box) }
        assertNull(host.resizeCursor(x))
        assertNull(panel.changes.last())
        host.cancelPointer()
        host.close()
    }
}
