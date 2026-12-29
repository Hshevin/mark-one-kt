package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

/** Observe the design stroke separately from the ordinary Controls ring, which uses accent. */
class FocusIdentityTest {
    private val focusColor = Rgba(233, 21, 122)
    private val design = DesignSystem { Theme(false, palette = Scheme.light.copy(focus = focusColor)) }
    private var focusFills = 0
    private var declarations = 0
    private var scope: String? = null
    private var nested: String? = null
    private var content: Ui.() -> Unit = {}
    private val pixels = object : Canvas by MeasuredCanvas() {
        override fun fill(box: Rect, color: Rgba) {
            if (color == focusColor) focusFills++
        }
    }
    private val peer = object : WindowPeer {
        override val layoutCanvas = MeasuredCanvas()
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? = null
        override fun redraw() {}
        override fun copy(text: String) = false
        override fun paste(): String? = null
        override fun chooseFile(title: String): String? = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() {}
    }
    private val window = Window(design.options("focus.identity", "Focus"), peer) { host ->
        val page = design.content(host) {
            declarations++
            content()
        }
        object : WindowContent by page {
            override fun paint(scene: Scene, bounds: Rect) {
                fun draw() = page.paint(scene, bounds)
                fun inner() = nested?.let { scene.scope(it, ::draw) } ?: draw()
                scope?.let { scene.scope(it, ::inner) } ?: inner()
            }
        }
    }
    private val surface get() = window.surface
    private fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }

    @AfterTest fun close() = window.closed()

    private fun paint(focused: String?) {
        val before = declarations
        focusFills = 0
        window.paint(pixels, Rect(0.0, 0.0, 420.0, 320.0), 1.0, false)
        assertEquals(before + 1, declarations, "The visual frame must declare its UI exactly once")
        val tree = surface.semantics
        assertEquals(focused, tree.nodes.singleOrNull { it.serial == tree.focus }?.info?.id)
        assertEquals(if (focused == null) 0 else 2, focusFills, "Design ring and published focus disagree")
    }

    @Test fun f6NavigationHandsOffToTheFocusedCollectionAndNoOther() {
        val selected = mutableListOf<String>()
        content = {
            for (group in listOf("x", "y")) {
                list(group, "Items $group", 2, 0, Size(height = 96.0)) { i ->
                    ListRow("$group$i", "Item $i") { selected += "$group$i" }
                }
            }
        }
        surface.enableSemantics()
        paint(null)
        assertTrue(surface.key(Key("f6")))
        assertTrue(surface.key(Key("tab")))
        assertTrue(surface.key(Key("tab")))
        assertEquals("y0", surface.focusedControlId)
        assertTrue(surface.key(Key("down")))
        assertEquals(listOf("y1"), selected)
        assertTrue(surface.key(Key("home")))
        assertEquals(listOf("y1", "y0"), selected)
    }

    @Test fun wheelKeepsTheReaderCursorAndAnExplicitRefocusRetakesTheKeys() {
        val chosen = mutableListOf<String>()
        content = {
            for (group in listOf("x", "y")) {
                list(group, "Entries $group", 30, 0, Size(height = 116.0)) { i ->
                    ListRow("$group$i", "Item $i") { chosen += "$group$i" }
                }
            }
        }
        val serial = focus("x0")
        surface.wheel(node("y0").info.at.center, 0.0, 61.5)
        paint("x0")
        assertTrue(surface.key(Key("down")))
        assertEquals(listOf("y1"), chosen)
        assertTrue(surface.perform(serial, Act.FOCUS))
        assertTrue(surface.key(Key("down")))
        assertEquals(listOf("y1", "x1"), chosen)
    }

    @Test fun anUnrelatedReaderFocusCannotRunTheOnlyListAction() {
        var pressed = false
        content = {
            list("results", "Results", 1, 0, Size(height = 48.0)) {
                ListRow("first", "First") { pressed = true }
            }
            button("more", "More") {}
        }
        focus("more")
        assertFalse(surface.key(Key("enter")))
        assertFalse(pressed)
    }

    private fun focus(id: String): Long {
        surface.enableSemantics()
        paint(null)
        val old = node(id).serial
        assertTrue(surface.perform(old, Act.FOCUS))
        paint(id)
        return old
    }

    private fun replaced(id: String, old: Long) {
        window.invalidate()
        paint(null)
        assertNotEquals(old, node(id).serial)
        assertFalse(surface.perform(old, Act.PRESS))
    }

    @Test fun aReusedButtonNeverPaintsThePreviousSubjectsRing() {
        var target = "before"
        content = { button("edit", "Edit", subject = target) { fail() } }
        val old = focus("edit")
        target = "after"
        replaced("edit", old)
    }

    @Test fun switchAndIconRequireBothRoleAndSubject() {
        var target: String? = null
        content = { switch("action", "Sync", false, subject = target) { fail() } }
        val toggle = focus("action")
        target = "first"
        replaced("action", toggle)
        val first = focus("action")
        content = { iconButton("action", Icon.ADD, "Add", subject = target) { fail() } }
        replaced("action", first)
        val icon = focus("action")
        target = null
        replaced("action", icon)
    }

    @Test fun keyboardFocusIsImmediateInsideNestedScopesAndRetiresOnScopeChange() {
        scope = "a"
        nested = "bc"
        var title = "Save"
        content = {
            button("save", title, subject = "file") { fail() }
            switch("sync", "Sync", false) { fail() }
        }
        paint(null)
        assertSame(Semantics.EMPTY, surface.semantics)
        assertTrue(surface.key(Key("f6")))
        paint("save")
        val serial = node("save").serial
        title = "Save as"
        window.invalidate()
        paint("save")
        assertEquals(serial, node("save").serial)
        assertTrue(surface.key(Key("tab")))
        paint("sync")
        val old = node("sync").serial
        scope = "ab"
        nested = "c"
        replaced("sync", old)
    }

    @Test fun rowFocusFollowsStableIdentityAcrossMovesButNotReplacement() {
        var parent = "inbox"
        var target = "before"
        var index = 0
        content = {
            list(parent, "Messages", 2) { i ->
                if (i == index) ListRow("row", "Message", subject = target) { fail() }
                else ListRow("spare", "Other") { fail() }
            }
        }
        val old = focus("row")
        index = 1
        window.invalidate()
        paint("row")
        assertEquals(old, node("row").serial)
        target = "after"
        replaced("row", old)
        val next = focus("row")
        parent = "sent"
        replaced("row", next)
    }

    @Test fun listParentScopeMattersEvenWhenTheRowsEffectiveSubjectIsUnchanged() {
        scope = "3:boxfile"
        var target: String? = null
        content = { list("list", "Files", 1) { ListRow("row", "File", subject = target) { fail() } } }
        val old = focus("row")
        val subject = node("row").info.subject
        val parent = node("list").serial
        scope = "box"
        target = "file"
        replaced("row", old)
        assertEquals(subject, node("row").info.subject)
        assertNotEquals(parent, node("list").serial)
    }
}
