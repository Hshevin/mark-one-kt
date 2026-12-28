package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class EmbeddedRefreshTest {
    private class Host(val retained: Boolean) : AutoCloseable {
        val view = Surface(object : SurfacePeer {
            override fun redraw() {}
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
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
}
