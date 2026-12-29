package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class OverlayTest {
    private class Toolbar(val density: Double = 1.25) : SurfaceContent, AutoCloseable {
        val outer = Rect(13.5, 11.25, 496.0, 380.0)
        val anchor = Rect(300.25, 327.0, 130.0, 28.0)
        val popup = Rect(16.0, 12.0, 436.0, 352.0)
        val background = Rgba(22, 118, 46)
        val host = Surface(object : SurfacePeer {
            override fun redraw() {}
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
            override fun copy(text: String) = false
        }, this)
        val ui = UiState(host, "actions", animate = false)
        var subject = "a"
        var long = false
        var document = 0
        var visible = true
        val clicks = mutableListOf<String>()
        val theme = Theme(false)
        val menu get() = host.semantics.nodes.single { it.info.role == Role.MENU }
        init {
            host.refreshForInput = ::draw
            host.enableSemantics()
        }

        override fun key(event: Key) = ui.key(event)
        override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = ui.wheel(at, dx, dy, zoom)
        override fun blur() = ui.blur()

        private fun render(canvas: Canvas) = host.frame(density) { hits, hover, pressed ->
            val scene = Scene(canvas, theme.palette.colors(), density, hits, hover, pressed)
            host.describe(scene, outer) {
                scene.fill(outer, background)
                scene.inside(outer) {
                    scene.item("under", popup, "Document") { document++ }
                    val obj = subject
                    scene.scope(obj) {
                        ui.paintOverlay(scene, anchor, popup, theme) {
                            if (visible) menuButton("spacing", "Spacing", size = Size(width = 92.0, height = anchor.h)) {
                                List(if (long) 54 else 4) { i ->
                                    MenuEntry("choice$i", "Option $i", enabled = i != 0, checked = i == 2) {
                                        clicks += "$obj.$i"
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        fun draw() = render(MeasuredCanvas())
        fun pixels() = offscreen((530 * density).toInt(), (410 * density).toInt(), density, ::render)
        fun click(point: Pt) { host.press(point); host.release(point) }
        fun open() {
            draw()
            assertFalse(ui.menuOpen)
            click(host.targets.single { it.id == "spacing" }.at.center)
            assertTrue(ui.menuOpen)
            draw()
            assertTrue(ui.menuOpen)
        }
        override fun close() { ui.clear(); host.close() }
    }

    @Test fun noBackgroundAndPopupEscapesTheControlBoundsButNotTheParentClip() {
        for (scale in listOf(1.0, 1.25, 2.0)) Toolbar(scale).use { t ->
            val untouched = t.outer.topLeft + Pt(t.anchor.right - 6.0, t.anchor.centerY)
            t.pixels().use {
                assertEquals(t.background, it.pixel((untouched.x * scale).toInt(), (untouched.y * scale).toInt()))
            }
            val button = t.host.targets.single { it.id == "spacing" }.at
            assertEquals(t.outer.x + t.anchor.x, button.x)
            assertEquals(28.0, button.h)
            t.click(button.center)
            t.pixels().close()
            val frame = t.menu.info.at
            assertTrue(frame.bottom < button.top)
            assertTrue(frame.h > 5 * button.h)
            assertEquals(frame, t.popup.translate(t.outer.x, t.outer.y).intersection(frame))
            val nodes = t.host.semantics.nodes.map { it.info }
            assertTrue(nodes.none { it.id == "under" || it.id == "spacing" })
            assertTrue(nodes.single { it.id == "choice2" }.selected)
            assertTrue(nodes.single { it.id == "choice0" }.acts.isEmpty())
            t.click(nodes.single { it.id == "choice0" }.at.center)
            assertTrue(t.ui.menuOpen)
            t.click(nodes.single { it.id == "choice2" }.at.center)
            assertFalse(t.ui.menuOpen)
            assertEquals(listOf("a.2"), t.clicks)
            assertEquals(0, t.document)
        }
    }

    @Test fun escapeOutsideClickDismissBlurAndShortcutDoNotActivateTheBackground() = Toolbar().use { t ->
        t.open()
        val stale = t.menu.serial
        assertTrue(t.host.key(Key("escape")))
        assertFalse(t.ui.menuOpen)
        t.open()
        assertFalse(t.host.perform(stale, Act.DISMISS))
        assertTrue(t.host.perform(t.menu.serial, Act.DISMISS))
        assertFalse(t.ui.menuOpen)
        t.open()
        t.click(t.outer.topLeft + t.popup.topLeft + Pt(6.0, 14.0))
        assertFalse(t.ui.menuOpen)
        t.open()
        t.host.blur()
        assertFalse(t.ui.menuOpen)
        t.open()
        assertFalse(t.host.key(Key("s", command = true)))
        assertFalse(t.ui.menuOpen)
        assertEquals(0, t.document)
        assertTrue(t.clicks.isEmpty())
    }

    @Test fun keyboardAndWheelAreRoutedEvenAboveTheToolbarAndAChangedSubjectClosesIt() = Toolbar().use { t ->
        t.long = true
        t.open()
        val large = t.menu.info.at
        assertTrue(large.center.y < t.anchor.top)
        t.host.wheel(large.center, 0.0, 164.5)
        t.draw()
        val scroll = t.host.semantics.nodes.single { it.info.role == Role.SCROLL_BAR }
        assertEquals(164.5, scroll.info.range!!.current)
        assertTrue(t.host.key(Key("home")))
        assertTrue(t.host.key(Key("enter")))
        assertEquals(listOf("a.1"), t.clicks)
        t.open()
        val row = t.host.semantics.nodes.single { it.info.id == "choice1" }
        t.subject = "b"
        t.host.invalidate()
        assertFalse(t.host.perform(row.serial, Act.PRESS))
        assertFalse(t.ui.menuOpen)
        assertEquals(listOf("a.1"), t.clicks)
        t.open()
        t.visible = false
        t.host.invalidate()
        assertTrue(t.host.key(Key("enter")))
        assertFalse(t.ui.menuOpen)
        assertEquals(listOf("a.1"), t.clicks)
    }
}
