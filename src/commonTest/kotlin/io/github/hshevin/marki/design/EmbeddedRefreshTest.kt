package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class EmbeddedRefreshTest {
    private class Host(val retained: Boolean) : AutoCloseable {
        var editToken = -1
        val view = Surface(object : SurfacePeer {
            override fun redraw() {}
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
                editToken = token
                return true
            }
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
            override fun copy(text: String) = false
        })
        val ui = UiState(view, animate = false)
        val theme = Theme(false)
        val area = Rect(0.0, 0.0, 420.0, 300.0)
        val canvas = MeasuredCanvas()
        init { view.attach(ui) }

        fun draw(body: Ui.() -> Unit) = scene {
            ui.paint(this, area, theme, body = body)
        }

        fun scene(body: Scene.() -> Unit) {
            val render = { hits: MutableList<Hit>, hover: String?, pressed: String? ->
                val scene = Scene(canvas, theme.palette.colors(), 1.0, hits, hover, pressed)
                view.describe(scene, area) { scene.body() }
            }
            if (retained) view.frameRetained(1.0, null, render) else view.frame(1.0, render)
        }

        override fun close() {
            ui.clear()
            view.close()
        }
    }

    private fun both(run: Host.() -> Unit) {
        for (retained in listOf(false, true)) Host(retained).use { it.run() }
    }

    @Test fun aNewMenuAcceptsNavigationBeforeItsFirstPaintButCannotActivateAfterRemoval() = both {
        val visible = stateOf(true)
        var actions = 0
        val body: Ui.() -> Unit = {
            if (visible.value) menuButton("open", "Open") {
                listOf(MenuEntry("pin", "Pin") { actions++ })
            }
        }
        view.enableSemantics()
        fun openMenu() {
            draw(body)
            val serial = view.semantics.nodes.single { it.info.id == "open" }.serial
            assertTrue(view.perform(serial, Act.PRESS))
            assertTrue(view.key(Key("down")))
        }
        openMenu()
        draw(body)
        assertTrue(view.semantics.nodes.single { it.info.id == "pin" }.info.focused)
        assertTrue(view.key(Key("enter")))
        assertEquals(1, actions)
        openMenu()
        visible.value = false
        assertTrue(view.key(Key("enter")))
        assertEquals(1, actions)
        assertTrue(view.key(Key("escape")))
        assertNull(ui.popup)
        draw(body)
        assertTrue(view.targets.isEmpty())
    }

    @Test fun consecutiveMenuKeysDoNotWaitForAnExtraFrame() = both {
        var pressed = 0
        val body: Ui.() -> Unit = {
            menuButton("menu", "Choose") { listOf(MenuEntry("a", "Alpha") { pressed++ }) }
        }
        draw(body)
        val at = view.targets.single { it.id == "menu" }.at.center
        view.press(at)
        view.release(at)
        draw(body)
        assertTrue(view.key(Key("down")))
        assertTrue(view.key(Key("enter")))
        assertEquals(1, pressed)
        assertNull(ui.popup)
    }

    @Test fun nativeEditFeedbackStillAllowsEnterInTheCurrentField() = both {
        val seen = mutableListOf<String>()
        val plain = TextField("plain", "Plain", onSubmit = { seen += "plain" })
        val inside = TextField("name", "Name")
        val body: Ui.() -> Unit = {
            textField(plain)
            form("save", "Save", onSubmit = { seen += "form" }) { field(inside) }
        }
        for (field in listOf(plain, inside)) {
            draw(body)
            view.focus(field)
            draw(body)
            view.changed(editToken, "edited")
            assertEquals("edited", field.text)
            assertTrue(view.key(Key("enter")))
        }
        assertEquals(listOf("plain", "form"), seen)
    }

    @Test fun aReplacedPlainFieldCannotSubmitBeforeTheHostRedraws() = both {
        val seen = mutableListOf<String>()
        val first = TextField("input", "Name", onSubmit = { seen += "old" })
        val second = TextField("input", "Name", onSubmit = { seen += "new" })
        val target = stateOf(first)
        val body: Ui.() -> Unit = { textField(target.value) }
        draw(body)
        view.focus(first)
        draw(body)
        target.value = second
        assertTrue(view.key(Key("enter")))
        draw(body)
        assertNull(view.editing)
        assertTrue(seen.isEmpty())
        view.focus(second)
        draw(body)
        assertTrue(view.key(Key("enter")))
        assertEquals(listOf("new"), seen)
    }

    @Test fun splitPreviewMayInvalidateDirectlyOrThroughStateBeforeRelease() = both {
        for (observed in listOf(false, true)) {
            val width = stateOf(100.0)
            var plain = 100.0
            val changes = mutableListOf<Double>()
            val body: Ui.() -> Unit = {
                val current = if (observed) width.value else plain
                custom("split", Size(height = 200.0)) { box ->
                    SplitPane(box, Axis.HORIZONTAL, current).handle(this, "grip", "Resize") {
                        if (observed) width.value = it else {
                            plain = it
                            view.invalidate()
                        }
                        changes += it
                    }
                }
            }
            draw(body)
            view.press(Pt(100.0, 45.0))
            view.move(Pt(132.0, 45.0))
            view.release(Pt(132.0, 45.0))
            assertEquals(listOf(132.0), changes)
            draw(body)
            view.press(Pt(132.0, 45.0))
            view.move(Pt(140.0, 45.0))
            view.invalidate()
            view.move(Pt(156.0, 45.0))
            view.release(Pt(156.0, 45.0))
            assertEquals(listOf(132.0, 140.0, 132.0), changes)
        }
    }

    @Test fun staleListAndFormCommandsCannotUseEarlierTargets() = both {
        val target = stateOf("A")
        val chosen = mutableListOf<String>()
        val editor = TextField("name", "Name", "Ada")
        val listPage: Ui.() -> Unit = {
            val id = target.value
            list("projects", "Projects", 1, 0) { ListRow(id, id, subject = id) { chosen += id } }
        }
        draw(listPage)
        target.value = "B"
        assertTrue(view.key(Key("space")))
        assertFalse(view.key(Key("s", command = true)))
        assertTrue(chosen.isEmpty())
        draw(listPage)
        assertTrue(view.key(Key("space")))
        assertEquals(listOf("B"), chosen)

        val formPage: Ui.() -> Unit = {
            val id = target.value
            if (id.isNotEmpty()) form("edit", "Profile", subject = id, onSubmit = { chosen += id }) {
                field(editor)
            }
        }
        draw(formPage)
        view.focus(editor)
        draw(formPage)
        assertSame(editor, view.editing)
        target.value = "C"
        assertTrue(view.key(Key("enter")))
        assertSame(editor, view.editing)
        assertEquals(listOf("B"), chosen)
        draw(formPage)
        assertTrue(view.key(Key("enter")))
        assertEquals(listOf("B", "C"), chosen)
        draw(formPage)
        view.focus(editor)
        draw(formPage)
        target.value = ""
        assertTrue(view.key(Key("enter")))
        draw(formPage)
        assertNull(view.editing)
        assertEquals(listOf("B", "C"), chosen)
    }

    @Test fun aTrackPageClickSurvivesItsOwnPreviewButNotAnotherModelChange() = both {
        val height = stateOf(900.0)
        val page: Ui.() -> Unit = { custom("tall", Size(height = height.value)) {} }
        val point = Pt(415.0, 250.0)
        draw(page)
        assertEquals(600.0, ui.scroll.maximum)
        view.press(point)
        assertEquals(300.0, ui.scroll.offset)
        view.release(point)
        assertEquals(300.0, ui.scroll.offset)
        ui.scroll.scrollTo(0.0)
        draw(page)
        view.press(point)
        assertEquals(300.0, ui.scroll.offset)
        height.value = 1200.0
        view.release(point)
        assertEquals(0.0, ui.scroll.offset)
        draw(page)
        view.press(point)
        draw(page)
        view.release(point)
        assertEquals(300.0, ui.scroll.offset)
    }

    @Test fun clearingDuringPaintWithdrawsOnlyThisPagesHitsFieldsAndSemantics() = both {
        val prior = TextField("editor", "Earlier")
        val withdrawn = TextField("editor2", "Withdrawn")
        val enabled = stateOf(true)
        var clear = false
        var modal = false
        var before = 0
        var after = 0
        val owner = ui
        view.enableSemantics()
        fun render() = scene {
            item("first", Rect(0.0, 0.0, 52.0, 20.0), "First", role = Role.BUTTON) { before++ }
            view.field(this, prior, Rect(0.0, 24.0, 160.0, 32.0), FieldStyle(false, palette.paper, palette.text))
            owner.paint(this, Rect(0.0, 60.0, 420.0, 200.0), theme) {
                region("box", Unit) {
                    button("gone", "Gone", enabled = enabled.value) { fail("revoked action") }
                    textField(withdrawn)
                    custom("end", Size(height = 24.0)) { box ->
                        if (modal) {
                            modal()
                            button("overlay", "Overlay", box) { fail("revoked modal") }
                        }
                        if (clear) owner.clear()
                    }
                }
            }
            item("last", Rect(0.0, 260.0, 52.0, 20.0), "Last", role = Role.BUTTON) { after++ }
        }
        for (withModal in listOf(false, true)) {
            clear = false
            modal = false
            render()
            val serial = view.semantics.nodes.single { it.info.id == "box/gone" }.serial
            assertEquals(1, enabled.observerCount)
            clear = true
            modal = withModal
            render()
            assertTrue(view.declares(prior))
            assertFalse(view.declares(withdrawn))
            assertFalse(view.contextBlocked)
            assertFalse(view.perform(serial, Act.PRESS))
            assertEquals(0, enabled.observerCount)
            assertEquals(listOf("first", "editor", "last"), view.semantics.nodes.map { it.info.id })
            assertTrue(view.targets.none { it.id == "overlay" || it.id.startsWith("box/") })
            view.targets.single { it.id == "first" }.run()
            view.targets.single { it.id == "last" }.run()
        }
        assertEquals(2, before)
        assertEquals(2, after)
    }
}
