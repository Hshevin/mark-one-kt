package io.github.hshevin.marki

import kotlin.test.*

/** Input between host frames, with no input-only painter and no accessibility queries. */
class EmbeddedGestureTest {
    private class Document : SurfaceContent, AutoCloseable {
        var offset = 0.0
        var presses = 0
        var releases = 0
        var cancels = 0
        var frames = 0
        val tool = Rect(12.0, 8.0, 90.0, 30.0)
        val page = Pt(240.0, 130.0)
        private var anchor = 0.0
        private var start = 0.0
        val view = Surface(object : SurfacePeer {
            override fun redraw() {}
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
            override fun copy(text: String) = false
        }, this)

        fun paint(modal: Boolean = false, extra: Scene.() -> Unit = {}) {
            frames++
            view.frame(1.25) { hits, hover, down ->
                val scene = Scene(TestCanvas(), palette, 1.25, hits, hover, down)
                view.describe(scene, Rect(0.0, 0.0, 400.0, 320.0)) {
                    if (modal) scene.modal()
                    scene.item("tool", tool, "Tool", role = Role.BUTTON) { fail("stale tool") }
                    scene.extra()
                }
            }
        }

        override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = view.invalidate()
        override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) {
            assertNull(hit)
            presses++
            start = offset
            anchor = at.x
        }
        override fun drag(at: Pt) { offset = start + at.x - anchor; view.invalidate() }
        override fun release(at: Pt) { releases++ }
        override fun cancel() { offset = start; cancels++ }
        override fun close() = view.close()
        fun zoom() = view.wheel(page, 0.0, -1.0, zoom = true)
        fun gesture(at: Pt = page) {
            view.press(at)
            view.move(at + Pt(32.0, 11.0))
            view.release(at)
        }
    }

    @Test fun zoomThenDragInContentDoesNotWaitForHostPainting() = Document().use { doc ->
        doc.paint()
        doc.view.refreshForInput = { doc.paint() }
        doc.zoom()
        doc.view.press(doc.page)
        doc.view.move(doc.page + Pt(25.0, 5.0))
        assertEquals(25.0, doc.offset)
        doc.view.cancelPointer()
        assertEquals(0.0, doc.offset)
        assertEquals(1, doc.cancels)
        assertEquals(2, doc.frames)
        doc.paint()
        doc.zoom()
        doc.zoom()
        doc.gesture()
        assertEquals(32.0, doc.offset)
        assertEquals(1, doc.releases)
    }

    @Test fun staleControlNeverTurnsIntoADocumentPressOrAReplacementClick() = Document().use { doc ->
        doc.paint()
        doc.zoom()
        doc.view.press(doc.tool.center)
        doc.paint { item("new", doc.tool, "New", role = Role.BUTTON) { fail("replacement") } }
        doc.view.move(doc.page)
        doc.view.release(doc.tool.center)
        doc.zoom()
        doc.gesture(doc.tool.center)
        doc.paint()
        doc.zoom()
        doc.view.press(doc.tool.center, middle = true)
        doc.view.release(doc.tool.center, middle = true)
        assertEquals(0, doc.presses)
        assertEquals(0, doc.releases)
    }

    @Test fun interveningNavigationAndOverlaysStillBlockStaleContent() = Document().use { doc ->
        doc.paint()
        doc.view.invalidate()
        doc.zoom()
        doc.gesture()
        doc.paint()
        doc.zoom()
        doc.view.invalidate()
        doc.gesture()
        doc.paint()
        doc.zoom()
        doc.view.invalidateArea(doc.tool)
        doc.gesture()
        doc.paint(modal = true)
        doc.zoom()
        doc.gesture()
        doc.paint()
        doc.zoom()
        doc.view.overlay(Controls {})
        doc.gesture()
        doc.view.overlay(null)
        doc.paint()
        doc.view.wheel(doc.page, 0.0, 3.0)
        doc.gesture()
        assertEquals(0, doc.presses)
        assertEquals(0, doc.releases)
        assertEquals(0, doc.cancels)
    }

    @Test fun realFreshFramesAlsoHandleActionsAndSelectionsWithoutZoom() = Document().use { doc ->
        var clicks = 0
        val pick = Rect(115.0, 8.0, 50.0, 24.0)
        fun render() = doc.paint {
            item("pick", pick, "Pick", role = Role.BUTTON) { clicks++; doc.view.invalidate() }
        }
        render()
        doc.view.refreshForInput = ::render
        fun click() {
            doc.view.move(pick.center)
            doc.view.press(pick.center)
            doc.view.release(pick.center)
            doc.view.move(Pt(-1.0, -1.0))
        }
        click()
        doc.zoom()
        doc.gesture()
        repeat(3) { click() }
        doc.gesture()
        assertEquals(4, clicks)
        assertEquals(2, doc.presses)
        assertEquals(64.0, doc.offset)
        assertEquals(2, doc.releases)
        assertEquals(6, doc.frames)
    }

    @Test fun aFreshPaintCanWithdrawReplaceOrCoverTheTarget() = Document().use { doc ->
        for (change in 0..3) {
            val at = doc.page
            val box = Rect(at.x - 10, at.y - 10, 20.0, 20.0)
            doc.paint {
                if (change < 2) item("same", box, "Old", role = Role.BUTTON, subject = "old") { fail("old action") }
            }
            doc.view.refreshForInput = {
                doc.paint(modal = change == 3) {
                    if (change == 1 || change == 2)
                        item("same", box, "New", role = Role.BUTTON, subject = "new") { fail("new action") }
                }
            }
            doc.zoom()
            doc.gesture()
        }
        assertEquals(0, doc.presses)
        assertEquals(0, doc.releases)
    }

    @Test fun aMissingOrReentrantPainterNeverConfersPermission() = Document().use { doc ->
        doc.paint()
        doc.zoom()
        doc.gesture()
        var requests = 0
        doc.view.refreshForInput = {
            requests++
            doc.view.press(doc.page)
            doc.view.release(doc.page)
        }
        doc.gesture()
        assertEquals(1, requests)
        assertEquals(0, doc.presses)
        doc.view.refreshForInput = { doc.paint(); doc.view.invalidate() }
        doc.gesture()
        assertEquals(0, doc.presses)
        doc.view.refreshForInput = { doc.view.close() }
        doc.gesture()
        assertFalse(doc.view.pressed)
        assertEquals(0, doc.releases)
        assertNull(doc.view.refreshForInput)
    }
}
