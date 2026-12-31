package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class FixedHeaderTest {
    @Test fun onlyTheBodyScrollsForBothKindsOfDialog() {
        for (anchored in listOf(false, true)) ReaderHost().use { h ->
            h.body = {
                val body: Ui.() -> Unit = { text("words", "Long note ".repeat(250)) }
                if (anchored) anchoredPopup("sheet", true, "Note", Rect(0.0, 0.0, 0.0, 0.0),
                    onDismiss = {}, content = body)
                else dialog("sheet", true, "Note", onDismiss = {}, content = body)
            }
            h.paint()
            val title = h.node("sheet/title").info.at
            val close = h.node("sheet/dismiss").info.at
            val track = h.node("sheet.scroll").info.at
            assertTrue(track.top > close.bottom, "Scroll track must start below the header")
            fun verify() {
                h.paint()
                assertEquals(title, h.node("sheet/title").info.at)
                assertEquals(close, h.node("sheet/dismiss").info.at)
                assertEquals(track, h.node("sheet.scroll").info.at)
                assertTrue(h.node("sheet/body/words").info.at.top >= track.top)
            }
            fun value() = h.node("sheet.scroll").info.range!!.current
            h.surface.wheel(close.center, 0.0, 32.0)
            verify()
            assertTrue(value() > 0)
            assertTrue(h.key("home"))
            verify()
            assertEquals(0.0, value())
            assertTrue(h.key("pageDown"))
            verify()
            assertTrue(value() > 0)
            assertTrue(h.key("pageUp"))
            verify()
            assertEquals(0.0, value())
            assertTrue(h.key("end"))
            verify()
            assertEquals(h.node("sheet.scroll").info.range!!.maximum, value())
        }
    }

    @Test fun actionsStayBeforeDismissAndOffscreenButtonsInTabOrder() = ReaderHost().use { h ->
        h.area = h.area.copy(w = 224.0)
        var copied = 0
        val title = "Very long title ".repeat(10)
        h.body = {
            anchoredPopup("sheet", true, title, Rect(0.0, 0.0, 0.0, 0.0), maxHeight = 24.0,
                actions = { button("copy", "Copy", ButtonStyle.QUIET) { copied++ } }, onDismiss = {}) {
                repeat(9) { button("b$it", "B$it") {} }
            }
        }
        h.paint()
        val action = h.node("sheet/actions/copy").info
        val close = h.node("sheet/dismiss").info
        assertEquals("Copy", action.name)
        assertEquals(title, h.node("sheet").info.name)
        assertTrue(action.at.right <= close.at.left && action.at.center.y == close.at.center.y)
        assertTrue(h.node("sheet.scroll").info.at.h >= Theme(false).sizes.control)
        assertTrue(h.key("f6"))
        val order = listOf(action.id, close.id) + List(9) { "sheet/body/b$it" }
        for (id in order) {
            h.paint()
            assertEquals(h.node(id).serial, h.surface.semantics.focus, id)
            assertEquals(action.at, h.node(action.id).info.at)
            assertEquals(close.at, h.node(close.id).info.at)
            assertTrue(h.key("tab"))
        }
        h.paint()
        assertEquals(h.node(action.id).serial, h.surface.semantics.focus)
        assertTrue(h.node("sheet.scroll").info.range!!.current > 0.0)
        assertTrue(h.key("space"))
        assertEquals(1, copied)
    }

    @Test fun changingTheDocumentRevokesTheOldHeaderActionAndResetsTheBody() = ReaderHost().use { h ->
        var current = "first"
        val copies = mutableListOf<String>()
        h.body = {
            val document = current
            dialog("sheet", true, "Note", subject = document,
                actions = { button("copy", "Copy") { copies += document } }, onDismiss = {}) {
                text("words", "$document ".repeat(300))
            }
        }
        h.paint()
        val old = h.node("sheet/actions/copy").serial
        assertTrue(h.key("end"))
        h.paint()
        assertTrue(h.node("sheet.scroll").info.range!!.current > 0.0)
        current = "second"
        h.paint()
        assertFalse(h.surface.perform(old, Act.PRESS))
        assertEquals(0.0, h.node("sheet.scroll").info.range!!.current)
        assertTrue(h.surface.perform(h.node("sheet/actions/copy").serial, Act.PRESS))
        assertEquals(listOf("second"), copies)
    }

    @Test fun originalPositionalCallsStillPlaceShortContentWithoutATrack() {
        for (anchored in listOf(false, true)) ReaderHost().use { h ->
            val dismiss: () -> Unit = {}
            val body: Ui.() -> Unit = { text("words", "Short") }
            h.body = {
                if (anchored) anchoredPopup("sheet", true, "Note", Rect(0.0, 0.0, 0.0, 0.0),
                    240.0, 164.0, null, null, null, dismiss, body)
                else dialog("sheet", true, "Note", 240.0, null, null, null, false,
                    fadeIn(0), fadeOut(0), dismiss, body)
            }
            h.paint()
            assertTrue(h.surface.semantics.nodes.none { it.info.id == "sheet.scroll" })
            val header = h.node("sheet/dismiss").info.at
            val words = h.node("sheet/body/words").info.at
            assertEquals(header.bottom + Theme(false).space.md, words.top)
        }
    }
}
