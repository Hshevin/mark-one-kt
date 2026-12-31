package io.github.hshevin.marki

import kotlin.test.*

class SurfaceEditingLifetimeTest {
    private class Peer : SurfacePeer {
        val tokens = mutableListOf<Int>()
        val messages = mutableListOf<String>()
        var finalText: () -> String? = { null }
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            tokens += token
            messages += "attached"
            return true
        }
        override fun place(box: Rect, style: FieldStyle) { messages += "move" }
        override fun showEditor(visible: Boolean) { messages += if (visible) "show" else "hide" }
        override fun endEdit(): String? { messages += "detached"; return finalText() }
        override fun detachSemantics() { messages += "reader" }
        override fun copy(text: String) = false
    }

    private val box = Rect(12.0, 20.0, 120.0, 32.0)
    private val style = FieldStyle(false, palette.surface, palette.text)

    @Test fun replacingTheSameObjectDuringNativeDetachIsAnIndependentEdit() {
        val peer = Peer()
        val field = TextField("query", "Query", onSubmit = { fail("old submit") })
        val s = Surface(peer, object : SurfaceContent {})
        s.focus(field, box, style)
        val old = peer.tokens.single()
        peer.finalText = {
            peer.finalText = { null }
            s.focus(field, box.translate(0.0, 50.0), style)
            s.changed(old, "late")
            null
        }
        assertTrue(s.key(Key("enter")))
        assertSame(field, s.editing)
        assertEquals(2, peer.tokens.size)
        assertNotEquals(old, peer.tokens.last())
        assertEquals("", field.text)
        s.changed(peer.tokens.last(), "current")
        assertEquals("current", field.text)
        s.blur()
        assertSame(field, s.focused)
        s.close()
        s.changed(peer.tokens.last(), "after close")
        s.close()
        assertEquals("current", field.text)
        assertNull(s.focused)
        assertEquals(listOf("attached", "detached", "attached", "detached", "reader"), peer.messages)
    }

    @Test fun failingCancellationDoesNotStrandTheEditorOrSkipOtherLifetimes() {
        val peer = Peer()
        val field = TextField("title", "Title", onEnd = { peer.messages += "end" })
        val s = Surface(peer, object : SurfaceContent {
            override fun cancel(): Unit = error("gesture")
        })
        s.press(Pt.ZERO)
        s.focus(field, box, style)
        s.whenClosed { peer.messages += "first"; error("release") }
        s.whenClosed { peer.messages += "second" }
        val failure = assertFailsWith<IllegalStateException> { s.close() }
        assertTrue(s.closed)
        assertNull(s.focused)
        assertNull(s.editing)
        assertEquals("gesture", failure.message)
        assertEquals("release", failure.suppressedExceptions.single().message)
        assertEquals(listOf("attached", "detached", "end", "first", "second", "reader"), peer.messages)
        s.close()
        assertEquals(6, peer.messages.size)
    }

    @Test fun hiddenEditorIsIsolatedFromFailureAndRecoveryInAnotherSurface() {
        val one = Peer()
        val two = Peer()
        val a = Surface(one, object : SurfaceContent {})
        val b = Surface(two, object : SurfaceContent {})
        val field = TextField("query", "Query")
        val second = TextField("query", "Query")
        a.focus(field, box, style)
        b.focus(second, box, style)
        b.cover(box)
        var attempts = 0
        a.frameRecovery.onFailure = { attempts++ }
        assertFalse(a.frameRecovery.guard {
            a.frame(1.0) { _, _, _ -> error("declaration") }
        })
        assertEquals(1, attempts)
        assertSame(field, a.editing)
        assertEquals(listOf("attached", "hide"), one.messages)
        assertTrue(a.frameRecovery.retry())
        a.frame(1.0) { hits, over, pressed ->
            a.field(Scene(TestCanvas(), palette, 1.0, hits, over, pressed), field, box, style)
        }
        assertEquals(listOf("attached", "hide", "show"), one.messages)
        assertEquals(listOf("attached", "hide"), two.messages)
        a.close()
        assertSame(second, b.focused)
        b.cover(null)
        b.changed(two.tokens.single(), "active")
        assertEquals("active", second.text)
        assertEquals("", field.text)
        b.close()
        assertEquals(listOf("attached", "hide", "show", "detached", "reader"), two.messages)
    }
}
