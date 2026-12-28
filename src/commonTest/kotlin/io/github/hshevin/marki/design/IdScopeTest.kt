package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class IdScopeTest {
    private class Account(val key: String, val name: String) {
        val field = TextField("name", "Account name", name)
    }
    private val key = StableKey<Account>("person") { it.key }
    private val box = Rect(0.0, 0.0, 460.0, 780.0)
    private val events = mutableListOf<String>()
    private val peer = object : SurfacePeer {
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            events += "open " + field.text
            return true
        }
        override fun place(box: Rect, style: FieldStyle) { events += "move" }
        override fun endEdit(): String? { events += "end"; return null }
        override fun copy(text: String) = false
    }
    private val host = Surface(peer, object : SurfaceContent {})
    private val state = UiState(host, animate = false)
    private val theme = Theme(false)
    private fun paint(body: Ui.() -> Unit) {
        host.enableSemantics()
        host.frame(1.25) { hits, over, down ->
            val scene = Scene(MeasuredCanvas(), theme.palette.colors(), 1.25, hits, over, down)
            host.describe(scene, box) { scene.scope("workspace") { state.paint(scene, box, theme, body = body) } }
        }
    }
    private fun node(id: String) = host.semantics.nodes.single { it.info.id == id }

    @Test fun stableRowsKeepFocusAndTheSameEditorAcrossInsertReorderAndRemoval() {
        val a = Account("42", "First")
        val b = Account("99", "Second")
        val prefix = UiIds.Root.scope("edit").keyed(key, b)
        fun draw(vararg accounts: Account) = paint {
            idScope("edit") {
                for (account in accounts) keyed(key, account) { person ->
                    panel("card") {
                        textField(person.field)
                        button("save", "Save", subject = person.key) { events += person.key }
                    }
                }
            }
        }
        draw(a, b)
        val original = node(prefix["name"])
        val save = node(prefix["save"])
        assertEquals("edit/person[99]/name", original.info.id)
        assertEquals("9:workspace99", save.info.subject)
        assertTrue(host.perform(original.serial, Act.FOCUS))
        draw(b, Account("7", "New"), a)
        assertSame(b.field, host.editing)
        assertEquals(prefix["name"], host.editingId)
        assertEquals(original.serial, host.semantics.focus)
        assertEquals(listOf("open Second", "move"), events)
        assertEquals(save.serial, node(prefix["save"]).serial)
        assertTrue(host.perform(save.serial, Act.PRESS))
        assertEquals("99", events.last())
        draw(a)
        draw(a, b)
        assertFalse(host.perform(save.serial, Act.PRESS))
        assertFalse(host.perform(original.serial, Act.SET_TEXT, "stale"))
        assertEquals("Second", b.field.text)
        state.clear()
        host.close()
    }

    @Test fun qualifiedRowsAndScopesEscapeDelimitersAndKeepUnscopedNames() {
        val strange = "a/[x]%"
        paint {
            button("outside/raw", "Original") {}
            for (section in listOf("local", "remote")) idScope(section) {
                themed(theme) {
                    button(strange, "Odd") {}
                    list("files", "Files", 3, size = Size(height = 128.0)) { i ->
                        ListRow("file/$i", "File $i") { events += "$section $i" }
                    }
                }
            }
        }
        assertEquals("outside/raw", node("outside/raw").info.id)
        assertEquals("workspace", node("local/a%2F%5Bx%5D%25").info.subject)
        val row = node("remote/files/file%2F1")
        assertEquals(node("remote/files").serial, row.parent)
        assertTrue(host.perform(row.serial, Act.PRESS))
        assertEquals(listOf("remote 1"), events)
        host.close()
    }

    @Test fun collisionsIdentifyBothDeclarationsAndRejectReusedEditors() {
        fun failure(body: Ui.() -> Unit) = assertFailsWith<IllegalArgumentException> { paint(body) }.message.orEmpty()
        val message = failure {
            idScope("billing") { column("contact") { text("title", "Name"); button("title", "Save") {} } }
        }
        for (word in listOf("billing/title", "billing/contact", "Text", "Button", "child 1", "child 2"))
            assertContains(message, word)
        val duplicate = failure {
            for (record in listOf(Account("a", "one"), Account("a", "two"))) keyed(key, record) { text("x", it.name) }
        }
        assertContains(duplicate, "person[a]/")
        val same = TextField("value", "Secret", "sensitive", password = true)
        val bad = failure { idScope("x") { textField(same) }; idScope("y") { textField(same) } }
        assertContains(bad, "x/value")
        assertContains(bad, "y/value")
        assertFalse("sensitive" in bad)
        assertContains(failure { idScope("home") { button(" ", "Invalid") {} } }, "home/")
        host.close()
    }
}
