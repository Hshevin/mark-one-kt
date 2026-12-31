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
                val scene = Scene(canvas, theme.palette, 1.0, hits, hover, pressed)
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
                val room = area.w - 6.0
                splitView("split", "Resize", current / room, size = Size(height = 200.0), onPreview = {
                    val next = it * room
                    if (observed) width.value = next else {
                        plain = next
                        view.invalidate()
                    }
                    changes += next
                }, onCommit = {}, first = {}, second = {})
            }
            draw(body)
            view.press(Pt(100.0, 45.0))
            view.move(Pt(132.0, 45.0))
            view.release(Pt(132.0, 45.0))
            assertEquals(132.0, changes.single(), 1e-8)
            draw(body)
            view.press(Pt(132.0, 45.0))
            view.move(Pt(140.0, 45.0))
            view.invalidate()
            view.move(Pt(156.0, 45.0))
            view.release(Pt(156.0, 45.0))
            assertEquals(3, changes.size)
            listOf(132.0, 140.0, 132.0).forEachIndexed { i, expected -> assertEquals(expected, changes[i], 1e-8) }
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

    @Test fun clearingBetweenFramesRetiresOnlyThisOwnerEvenWhenItsIdsAreReused() = both {
        val sibling = UiState(view, "right", animate = false)
        val model = stateOf("Report")
        val editor = TextField("name", "Name")
        var actions = 0
        var other = 0
        view.enableSemantics()
        fun frame() = scene {
            ui.paint(this, Rect(0.0, 0.0, 200.0, 300.0), theme) {
                region("left", Unit) {
                    button("save", model.value) { actions++ }
                    textField(editor)
                }
            }
            sibling.paint(this, Rect(220.0, 0.0, 200.0, 300.0), theme) {
                button("keep", "Keep") { other++ }
            }
        }
        fun node(id: String) = view.semantics.nodes.single { it.info.id == id }
        frame()
        val old = node("left/save")
        val field = node("left/name")
        val keep = node("keep")
        assertEquals(1, model.observerCount)
        ui.clear()
        ui.clear()
        assertEquals(0, model.observerCount)
        assertFalse(view.declares(editor))
        assertEquals(listOf("keep"), view.targets.map { it.id })
        assertEquals(listOf(keep), view.semantics.nodes)
        assertFalse(view.perform(old.serial, Act.PRESS))
        assertFalse(view.perform(field.serial, Act.SET_TEXT, "late"))
        view.press(old.info.at.center)
        view.release(old.info.at.center)
        assertEquals(0, actions)
        assertEquals("", editor.text)
        assertTrue(view.perform(keep.serial, Act.PRESS))
        assertEquals(1, other)
        frame()
        assertEquals(keep.serial, node("keep").serial)
        assertNotEquals(old.serial, node("left/save").serial)
        assertNotEquals(field.serial, node("left/name").serial)
        assertFalse(view.perform(old.serial, Act.PRESS))
        assertTrue(view.perform(node("left/save").serial, Act.PRESS))
        assertEquals(1, actions)
        sibling.clear()
    }

    @Test fun clearingAnEditorAndCapturedButtonDropsLateInputBeforeTheNextFrame() = both {
        var ends = 0
        val editor = TextField("name", "Name", onEnd = { ends++ })
        val page: Ui.() -> Unit = {
            textField(editor)
            button("gone", "Gone") { fail("released a retired button") }
        }
        draw(page)
        view.focus(editor)
        draw(page)
        val point = view.targets.single { it.id == "gone" }.at.center
        view.press(point)
        assertTrue(view.pressed)
        assertSame(editor, view.editing)
        val token = editToken
        ui.clear()
        assertFalse(view.pressed)
        assertNull(view.focused)
        assertEquals(1, ends)
        draw(page)
        view.changed(token, "stale")
        view.release(point)
        assertEquals("", editor.text)
        assertEquals(1, ends)
    }

    @Test fun anEditorEndCallbackCanWithdrawThePendingClickOrSubmit() = both {
        for (command in listOf("click", "enter", "reader")) {
            val editor = TextField("name", "Name", onEnd = ui::clear, onSubmit = { fail("stale submit") })
            val page: Ui.() -> Unit = {
                textField(editor)
                button("save", "Save") { fail("stale click") }
            }
            view.enableSemantics()
            draw(page)
            view.focus(editor)
            draw(page)
            val save = view.semantics.nodes.single { it.info.id == "save" }
            when (command) {
                "click" -> {
                    view.press(save.info.at.center)
                    view.release(save.info.at.center)
                }
                "enter" -> assertTrue(view.key(Key("enter")))
                else -> view.perform(save.serial, Act.PRESS)
            }
            assertNull(view.focused)
            assertTrue(view.semantics.nodes.isEmpty())
        }
    }

    @Test fun tabAndReaderFocusMustRecheckTheTargetAfterEndingThePreviousEdit() = both {
        val other = UiState(view, "other", animate = false)
        view.enableSemantics()
        for (reader in listOf(false, true)) for (clearTarget in listOf(false, true)) {
            var submits = 0
            val first = TextField("first", "First", onEnd = {
                if (clearTarget) other.clear() else ui.clear()
            })
            val second = TextField("second", "Second", onSubmit = { submits++ })
            fun frame() = scene {
                ui.paint(this, area.copy(w = 200.0), theme) { textField(first) }
                other.paint(this, area.copy(x = 210.0, w = 200.0), theme) { textField(second) }
            }
            frame()
            view.focus(first)
            frame()
            if (reader) {
                val id = view.semantics.nodes.single { it.info.id == "second" }.serial
                assertEquals(!clearTarget, view.perform(id, Act.FOCUS))
            } else assertTrue(view.key(Key("tab")))
            assertEquals(!clearTarget, view.focused === second)
            view.key(Key("enter"))
            assertEquals(if (clearTarget) 0 else 1, submits)
            other.clear()
            ui.clear()
        }
    }

    @Test fun explicitPlacementAndRemountingTheSameObjectCannotReviveAnEditToken() = both {
        val field = TextField("name", "Name")
        val page: Ui.() -> Unit = { textField(field) }
        for (remount in listOf(false, true)) {
            draw(page)
            if (remount) view.focus(field)
            else view.focus(field, area, FieldStyle(false, palette.surface, palette.text))
            assertSame(field, view.editing)
            val old = editToken
            if (remount) scene {
                ui.clear()
                ui.paint(this, area, theme, body = page)
            } else ui.clear()
            assertNull(view.focused)
            assertEquals(remount, view.declares(field))
            view.changed(old, "late")
            assertEquals("", field.text)
            if (remount) {
                view.focus(field)
                assertNotEquals(old, editToken)
                view.changed(old, "late again")
                assertEquals("", field.text)
                view.changed(editToken, "new")
                assertEquals("new", field.text)
            }
        }
    }

    @Test fun clearingDuringTheLastDragUpdateCannotCommitTheRetiredPreview() = both {
        var moves = 0
        var cancels = 0
        draw {
            custom("preview", Size(height = 60.0)) { box ->
                drag("handle", box, cancel = { cancels++ }, finish = { fail("stale finish") }) {
                    if (++moves == 2) ui.clear()
                }
            }
        }
        val point = view.targets.single { it.id == "handle" }.at.center
        view.press(point)
        view.release(point)
        assertEquals(2, moves)
        assertEquals(1, cancels)
        assertFalse(view.pressed)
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
            view.field(this, prior, Rect(0.0, 24.0, 160.0, 32.0), FieldStyle(false, palette.surface, palette.text))
            owner.paint(this, Rect(0.0, 60.0, 420.0, 200.0), theme) {
                region("box", Unit) {
                    button("gone", "Gone", enabled = enabled.value) { fail("revoked action") }
                    textField(withdrawn)
                    custom("end", Size(height = 24.0)) { box ->
                        if (modal) {
                            modal()
                            item("overlay", box, "Overlay", role = Role.BUTTON) { fail("revoked modal") }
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
