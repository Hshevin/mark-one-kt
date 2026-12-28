package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class CompositionTest {
    private class Person(val id: String, label: String) {
        val field = TextField("name", "Display name", label)
    }
    private val people = mutableListOf(Person("a", "Ada"), Person("b", "Bea"))
    private val key = StableKey<Person>("person") { it.id }
    private val theme = Theme(false)
    private val bounds = Rect(0.0, 0.0, 720.0, 610.0)
    private var token = 0
    private var manual = false
    private var time = 0L
    private var composing = false
    private val peer = object : SurfacePeer {
        override val composing get() = this@CompositionTest.composing
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            this@CompositionTest.token = token
            return true
        }
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? = null
        override fun copy(text: String) = false
    }
    private val host = Surface(peer)
    private var ui = UiState(host, animate = false)
    private var page: Ui.() -> Unit = {}
    private val nodes get() = host.semantics.nodes
    private fun node(id: String) = nodes.single { it.info.id == id }
    private fun last(part: String) = nodes.single { it.info.id.endsWith(part) }
    private fun act(id: String, act: Act) = assertTrue(host.perform(node(id).serial, act), "$id $act")

    init {
        host.attach(object : SurfaceContent {
            override fun key(event: Key) = ui.key(event)
            override fun fieldKey(field: TextField, event: Key) = ui.fieldKey(field, event)
        })
        host.enableSemantics()
        host.relayout = {
            host.layout { targets, hover, down -> render(MeasuredCanvas(), targets, hover, down, true) }
        }
    }

    private fun render(canvas: Canvas, hits: MutableList<Hit>, hover: String?, down: String?, layout: Boolean) {
        val scene = Scene(canvas, theme.palette.colors(), 1.0, hits, hover, down)
        scene.layoutOnly = layout
        host.describe(scene, bounds) { ui.paint(scene, bounds, theme, body = page) }
    }
    private fun frame() = host.frame(1.0) { hits, hover, down ->
        if (manual) offscreen(720, 610) { render(it, hits, hover, down, false) }.close()
        else render(MeasuredCanvas(), hits, hover, down, false)
    }

    @AfterTest fun close() {
        ui.clear()
        host.close()
    }

    @Test fun duplicateLocalFieldNamesFollowStablePeopleAndRevalidateBeforeSubmitting() {
        val commits = mutableListOf<String>()
        page = {
            for (person in people) keyed(key, person) { item ->
                form("edit", "Contact", subject = item.id, onSubmit = { commits += item.id + item.field.text }) {
                    field(item.field) { if (it.isBlank()) "Missing name" else null }
                    content { text("hint", "Public profile") }
                }
            }
        }
        frame()
        val b = people.last()
        val text = nodes.single { it.info.role == Role.FIELD && it.info.value == "Bea" }
        val submit = node("person[b]/edit/submit")
        act(text.info.id, Act.FOCUS)
        people.reverse()
        frame()
        assertSame(b.field, host.editing)
        assertEquals(text.serial, node(text.info.id).serial)
        host.changed(token, "")
        frame()
        assertEquals("Missing name", last("/error").info.name)
        assertFalse(node(submit.info.id).info.enabled)
        assertFalse(host.perform(submit.serial, Act.PRESS))
        assertTrue(host.key(Key("enter")))
        assertSame(b.field, host.editing)
        assertTrue(commits.isEmpty())
        host.changed(token, "Ben")
        composing = true
        assertFalse(host.key(Key("enter")))
        assertTrue(commits.isEmpty())
        composing = false
        assertTrue(host.key(Key("enter")))
        assertNull(host.editing)
        assertEquals(listOf("bBen"), commits)
        people.remove(b)
        frame()
        assertFalse(host.perform(submit.serial, Act.PRESS))
        act("person[a]/edit/submit", Act.PRESS)
        assertEquals(listOf("bBen", "aAda"), commits)
    }

    @Test fun aSynchronousReplacementOnEndCannotSubmitEitherObject() {
        var person = "old"
        val old = TextField("title", "Title", "One", onEnd = { person = "new" })
        val replacement = TextField("title", "Title", "Two")
        var submissions = 0
        page = {
            form("entry", "Rename", subject = person, onSubmit = { submissions++ }) {
                field(if (person == "old") old else replacement)
            }
        }
        frame()
        val serial = node("entry/submit").serial
        act(nodes.single { it.info.role == Role.FIELD }.info.id, Act.FOCUS)
        assertTrue(host.key(Key("enter")))
        assertEquals("new", person)
        frame()
        assertNotEquals(serial, node("entry/submit").serial)
        assertFalse(host.perform(serial, Act.PRESS))
        assertEquals(0, submissions)
    }

    @Test fun dialogIsolatesPointerFieldsKeyboardAndReaderUntilExitCompletes() {
        manual = true
        ui = UiState(MotionClock { time }, host)
        val query = TextField("query", "Search")
        val first = TextField("name", "Item name")
        val second = TextField("code", "Code")
        var show by stateOf(false)
        var behind = 0
        var inside = 0
        page = {
            button("danger", "Delete") { behind++ }
            textField(query)
            dialog("edit", show, "Rename", enter = fadeIn(100), exit = fadeOut(120), onDismiss = { show = false }) {
                form("details", "Item", onSubmit = { inside++ }) {
                    field(first)
                    field(second)
                }
            }
            button("after", "Below") { behind++ }
        }
        frame()
        val old = node("danger")
        val at = old.info.at.center
        host.press(at)
        show = true
        frame()
        host.release(at)
        assertEquals(0, behind)
        assertFalse(host.perform(old.serial, Act.PRESS))
        assertTrue(nodes.none { it.info.id in listOf("danger", "after", "query") })
        assertTrue(host.key(Key("escape")))
        frame()
        assertFalse(show)
        show = true
        frame()
        time = 110
        frame()
        assertEquals(Role.GROUP, node("edit").info.role)
        assertEquals(setOf(Act.DISMISS), node("edit").info.acts)
        assertTrue(host.key(Key("tab")))
        assertSame(first, host.editing)
        assertTrue(host.key(Key("tab")))
        assertSame(second, host.editing)
        assertTrue(host.key(Key("tab", shift = true)))
        assertSame(first, host.editing)
        assertTrue(host.key(Key("enter")))
        assertEquals(1, inside)
        frame()
        assertTrue(host.key(Key("f6")))
        frame()
        assertEquals("edit/dismiss", host.focusedControlId)
        assertTrue(host.key(Key("tab")))
        frame()
        assertEquals("edit/body/details/submit", host.focusedControlId)
        assertTrue(host.key(Key("space")))
        assertEquals(2, inside)
        frame()
        val stale = node("edit/body/details/submit").serial
        assertTrue(host.perform(node("edit").serial, Act.DISMISS))
        frame()
        assertTrue(nodes.isEmpty())
        assertFalse(host.perform(stale, Act.PRESS))
        host.press(at)
        host.release(at)
        assertEquals(0, behind)
        assertTrue(host.key(Key("escape")))
        time += 120
        frame()
        assertNotEquals(old.serial, node("danger").serial)
        assertTrue(nodes.none { it.info.id.startsWith("edit/") })
        act("danger", Act.PRESS)
        assertEquals(1, behind)
    }

    @Test fun navigationReordersByKeyAndRejectsDuplicateKeysBeforePainting() {
        var chosen = people[0]
        page = {
            navigation("directory", "People", people, key, chosen, label = { it.field.text }, onSelect = { chosen = it }) {
                textField(it.field)
            }
        }
        frame()
        assertTrue(host.key(Key("down")))
        frame()
        assertSame(people[1], chosen)
        val editor = nodes.single { it.info.role == Role.FIELD }
        assertEquals("Bea", editor.info.value)
        people.reverse()
        frame()
        assertEquals(editor.serial, nodes.single { it.info.role == Role.FIELD }.serial)
        assertEquals("Bea", nodes.single { it.info.role == Role.ITEM && it.info.selected }.info.name)
        people.remove(chosen)
        frame()
        assertTrue(nodes.none { it.info.role == Role.FIELD })
        assertFalse(host.perform(editor.serial, Act.FOCUS))
        people += Person(people.first().id, "Another")
        val error = assertFailsWith<IllegalArgumentException> { frame() }
        assertContains(error.message.orEmpty(), "directory")
        assertContains(error.message.orEmpty(), "0 and 1")
    }

    @Test fun outsideDismissRechecksIdentityAndClosingOneDialogDoesNotActivateTheNext() {
        var subject = "A"
        var open = true
        val closed = mutableListOf<String>()
        page = {
            dialog("sheet", open, "Details", subject = subject, dismissOnOutside = true,
                onDismiss = { closed += subject; open = false }) {
                text("current", subject)
            }
        }
        frame()
        val previous = node("sheet").serial
        val point = Pt(10.0, 20.0)
        host.press(point)
        subject = "B"
        frame()
        host.release(point)
        assertTrue(closed.isEmpty())
        assertFalse(host.perform(previous, Act.DISMISS))
        host.press(point)
        host.release(point)
        assertEquals(listOf("B"), closed)
        frame()
        assertTrue(nodes.isEmpty())
    }

    @Test fun firstEscapeBelongsToTheNewDialogEvenBeforeItsFirstDisplayFrame() {
        val previous = TextField("search", "Search")
        var show by stateOf(false)
        var dismissed = 0
        page = {
            textField(previous)
            dialog("confirm", show, "Confirm", onDismiss = { dismissed++; show = false }) {
                text("message", "Discard unsaved edits?")
            }
        }
        frame()
        host.focus(previous)
        assertTrue(host.editing === previous)
        show = true
        assertTrue(host.key(Key("escape")))
        assertEquals(1, dismissed)
        assertFalse(show)
        frame()
        assertTrue(nodes.none { it.info.id == "confirm" })
    }

    @Test fun menuInsideADialogHasItsOwnEscapeAndTheBackgroundListStaysStill() {
        var show by stateOf(true)
        var chosen = 0
        page = {
            list("base", "Page", 4) { index -> ListRow("row$index", "Line $index") { chosen++ } }
            dialog("options", show, "Options", onDismiss = { show = false }) {
                menuButton("menu", "Format") { listOf(MenuEntry("pdf", "PDF") { chosen++ }) }
            }
        }
        frame()
        assertTrue(host.key(Key("down")))
        assertEquals(0, chosen)
        act("options/body/menu", Act.PRESS)
        frame()
        assertTrue(nodes.any { it.info.role == Role.MENU })
        assertTrue(host.key(Key("escape")))
        frame()
        assertTrue(show)
        assertTrue(nodes.none { it.info.role == Role.MENU })
        assertTrue(host.key(Key("escape")))
        assertFalse(show)
        frame()
        assertEquals(0, chosen)
        assertTrue(nodes.any { it.info.id == "base" })
    }
}
