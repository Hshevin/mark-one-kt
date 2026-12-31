package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class PopupChromeTest {
    @Test fun contentAndScrollTrackStayInsideTheFixedPanel() {
        for (anchored in listOf(true, false)) ReaderHost().use { h ->
            h.body = {
                val content: Ui.() -> Unit = { text("words", "Words ".repeat(500)) }
                if (anchored) anchoredPopup("note", true, "Note", Rect(0.0, 0.0, 0.0, 0.0),
                    onDismiss = {}, content = content)
                else dialog("note", true, "Note", onDismiss = {}, content = content)
            }
            h.paint()
            val box = h.node("note").info.at
            val track = h.node("note.scroll").info.at
            assertTrue(track.top > box.top && track.bottom < box.bottom && track.right < box.right)
            assertTrue(h.trace["note/body/words"].bottom < box.bottom)
            assertTrue(h.key("pageDown"))
            h.paint()
            assertTrue(h.node("note.scroll").info.range!!.current > 0)
            assertEquals(box, h.node("note").info.at)
            assertTrue(h.key("end"))
            h.paint()
            assertTrue(h.trace["note/body/words"].top > box.top)
            assertEquals(track, h.node("note.scroll").info.at)
        }
    }
}
