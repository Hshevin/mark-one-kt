package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class AnchoredPopupTest {
    @Test fun pointAndRectFlipAboveAndClampAtEdges() {
        val area = Rect(0.0, 0.0, 400.0, 300.0)
        fun positioned(anchor: Rect) = PopupPlacement(anchor, 150.0).place(area, 10.0, 4.0, 200.0, 120.0)
        assertEquals(Rect(10.0, 14.0, 200.0, 120.0), positioned(Rect(0.0, 10.0, 0.0, 0.0)))
        assertEquals(Rect(190.0, 126.0, 200.0, 120.0), positioned(Rect(325.0, 250.0, 22.0, 28.0)))
    }

    @Test fun longTextScrollsIndependentlyAndOutsideClickDoesNotReachBackground() = ReaderHost().use { host ->
        var visible = true
        var clicks = 0
        host.body = {
            button("open", "Show") { clicks++ }
            anchoredPopup("note", visible, "Note", Rect(280.0, 195.0, 0.0, 0.0), width = 210.0,
                maxHeight = 132.0, onDismiss = { visible = false }) {
                text("content", "Long note ".repeat(100))
            }
        }
        host.paint()
        val box = host.node("note").info.at
        assertEquals(132.0, box.h)
        assertTrue(box.right <= host.area.right && box.bottom <= host.area.y + 195.0)
        assertTrue(host.surface.semantics.nodes.none { it.info.id == "open" })
        val start = host.node("note.scroll").info.range!!.current
        host.surface.wheel(box.center, 0.0, 40.0)
        host.paint()
        val scrolled = host.node("note.scroll").info.range!!.current
        assertTrue(scrolled > start)
        assertTrue(host.key("end"))
        host.paint()
        assertTrue(host.node("note.scroll").info.range!!.current > scrolled)
        assertEquals(0.0, host.ui.scroll.offset)
        val point = host.area.topLeft + Pt(8.0, 12.0)
        host.surface.press(point)
        host.surface.release(point)
        assertFalse(visible)
        assertEquals(0, clicks)
        host.paint()
        host.surface.press(point)
        host.surface.release(point)
        assertEquals(1, clicks)
    }

    internal fun escapeRestoresFocusAndStaleDismissCannotCloseAnotherDocument(flush: () -> Unit) = ReaderHost().use { host ->
        var subject: String? = null
        val field = TextField("noteText", "Annotation")
        host.body = {
            button("open", "Show") { subject = "first" }
            anchoredPopup("note", subject != null, "Note", Rect(0.0, 0.0, 0.0, 0.0), subject = subject,
                initialFocus = field, onDismiss = { subject = null }) { textField(field) }
        }
        host.paint()
        assertTrue(host.key("f6"))
        host.paint()
        assertTrue(host.key("space"))
        host.paint()
        flush()
        assertSame(field, host.surface.focused)
        val old = host.node("note").serial
        subject = "next"
        host.paint()
        assertFalse(host.surface.perform(old, Act.DISMISS))
        assertTrue(host.key("escape"))
        host.paint()
        flush()
        assertNull(subject)
        host.paint()
        assertEquals(host.node("open").serial, host.surface.semantics.focus)
    }
}
