package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class LiveDocumentTest {
    private val docs = List(3) { DocumentTab("$it", "File $it") }

    @Test fun moveUsesGrabPointAndKeepsCaptureAcrossReorder() = ReaderHost().use { h ->
        val list = docs.toMutableList()
        val moves = mutableListOf<Int>()
        var compact = false
        var drops = 0
        h.body = {
            documentTabs("row", "Documents", DocumentTabs(list, "0", forceCompact = compact),
                onSelect = {}, onClose = {}, onDrop = { drops++ }, onMove = { id, to ->
                    moves += to
                    list.add(to, list.removeAt(list.indexOfFirst { it.id == id }))
                })
        }
        h.paint()
        val start = h.area.topLeft + Pt(2.0, 16.0)
        fun move(dx: Double) { h.surface.move(start + Pt(dx, 0.0)); h.paint() }
        h.surface.press(start)
        move(50.0)
        assertTrue(moves.isEmpty())
        move(52.0)
        assertEquals("0", list[1].id)
        move(165.0)
        assertEquals("0", list[2].id)
        assertTrue(h.key("escape"))
        assertEquals(docs, list)
        assertEquals(listOf(1, 2, 0), moves)
        h.paint()
        h.surface.press(start)
        move(120.0)
        h.surface.cancelPointer()
        assertEquals(docs, list)
        assertEquals(0, drops)
        compact = true
        h.paint()
        h.surface.press(start)
        move(180.0)
        h.surface.release(start + Pt(180.0, 0.0))
        assertEquals(docs, list)
    }

    @Test fun closeVisibilityDoesNotWithdrawReaderAction() = ReaderHost().use { h ->
        val drawn = mutableMapOf<String, Rect?>()
        var closed = ""
        val tabs = DocumentTabs(docs, "0", DocumentTabStyle(closeVisibility = CloseVisibility.SELECTED_OR_HOVERED))
        h.body = {
            documentTabs("row", "Files", tabs, onSelect = {}, onClose = { closed = it },
                drawTab = { tab, close ->
                    assertEquals(98.0, bounds.w)
                    drawn[tab.id] = close?.bounds
                })
        }
        h.paint()
        assertNotNull(drawn["0"])
        assertNull(drawn["1"])
        h.surface.move(h.node("row/tab.1").info.at.center)
        h.paint()
        assertEquals(Rect(70.0, 0.0, 28.0, 36.0), drawn["1"])
        h.surface.move(h.node("row/close.1").info.at.center)
        h.paint()
        assertNotNull(drawn["1"])
        assertTrue(h.surface.perform(h.node("row/close.2").serial, Act.PRESS))
        assertEquals("2", closed)
    }
}
