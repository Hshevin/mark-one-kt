package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

/** One Surface, unrelated content owners. All events enter through the public host API. */
class SurfaceRegionsTest {
    private class Host(val forward: Boolean = false) : SurfaceContent, AutoCloseable {
        val theme = Theme(false)
        val area = Rect(0.0, 0.0, 504.0, 388.0)
        var keys = 0
        var wheels = 0
        var gestures = 0
        var shortcuts = 0
        var editor = 0
        val surface = Surface(object : SurfacePeer {
            override fun redraw() {}
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean { editor = token; return true }
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
            override fun copy(text: String) = false
        }, this)
        val left = UiState(surface, "left", animate = false)
        val right = UiState(surface, "right", animate = false)
        var frame: Scene.() -> Unit = {}
        init {
            surface.keyboardNavigation = true
            surface.refreshForInput = ::draw
        }
        override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) { gestures++ }
        override fun key(event: Key): Boolean {
            if (event.command && event.name == "s") { shortcuts++; return true }
            keys++
            return forward && (left.key(event) || right.key(event))
        }
        override fun fieldKey(field: TextField, event: Key): Boolean =
            forward && (left.fieldKey(field, event) || right.fieldKey(field, event))
        override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {
            wheels++
            if (forward) {
                left.wheel(at, dx, dy, zoom)
                right.wheel(at, dx, dy, zoom)
            }
        }
        private fun render(canvas: Canvas, scale: Double) = surface.frame(scale) { hits, over, held ->
            val scene = Scene(canvas, theme.palette.colors(), scale, hits, over, held)
            surface.describe(scene, area) { scene.frame() }
        }
        fun draw() = render(MeasuredCanvas(), 1.25)
        fun pixels(scale: Double) = offscreen((area.w * scale).toInt(), (area.h * scale).toInt(), scale) {
            render(it, scale)
        }.use { it.copyRgba() }
        fun point(id: String) = surface.targets.single { it.id == id }.at.center
        fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }
        fun click(point: Pt) { surface.press(point); surface.release(point) }
        override fun close() { surface.close() }
    }

    @Test fun dialogExcludesSiblingControlsEditorsAndRawClicksInEitherOrder() {
        for (first in listOf(true, false)) Host().use { h ->
            val editor = TextField("under", "Under")
            var open by stateOf(false)
            var leaks = 0
            var chosen = 0
            fun Scene.body() = h.right.paint(this, h.area, h.theme) {
                repeat(6) { button("row$it", "Under $it", size = Size(height = 48.0)) { leaks++ } }
                textField(editor)
            }
            fun Scene.dialog() = h.left.paintOverlay(this, h.area, h.area, h.theme) {
                dialog("ask", open, "Apply?", onDismiss = { open = false }) {
                    button("yes", "Yes") { chosen++ }
                }
            }
            h.frame = { if (first) dialog(); body(); if (!first) dialog() }
            h.draw()
            val serial = h.node("row2").serial
            open = true
            h.draw()
            assertTrue(h.surface.targets.none { it.id.startsWith("row") }, "dialog first=$first")
            assertFalse(h.surface.declares(editor))
            assertTrue(h.surface.semantics.nodes.none { it.info.id.startsWith("row") })
            assertFalse(h.surface.perform(serial, Act.PRESS))
            h.click(Pt(7.0, 7.0))
            h.surface.press(Pt(7.0, 7.0), middle = true)
            h.surface.release(Pt(7.0, 7.0), middle = true)
            assertEquals(0, leaks)
            assertEquals(0, h.gestures)
            h.click(h.point("ask/body/yes"))
            assertEquals(1, chosen)
            assertTrue(h.surface.key(Key("escape")))
            assertFalse(open)
            h.draw()
            assertTrue(h.surface.declares(editor))
            h.click(h.point("row2"))
            assertEquals(1, leaks)
        }
    }

    @Test fun menuPaintOrderDoesNotChangeClicksReaderOrRenderedPixels() {
        for (scale in listOf(1.0, 1.25, 2.0)) Host().use { h ->
            var first = false
            var picked = 0
            var leaks = 0
            fun Scene.bar() = h.left.paintOverlay(this, h.area.copy(h = 40.0), h.area, h.theme) {
                menuButton("zoom", "Zoom") { listOf(MenuEntry("fit", "Fit") { picked++ }) }
            }
            fun Scene.body() = h.right.paint(this, Rect(0.0, 40.0, 504.0, 348.0), h.theme) {
                button("under", "Under", size = Size.Grow) { leaks++ }
            }
            h.frame = { if (first) bar(); body(); if (!first) bar() }
            h.draw()
            h.click(h.point("zoom"))
            val last = h.pixels(scale)
            first = true
            val early = h.pixels(scale)
            val point = h.point("fit")
            assertEquals("fit", h.surface.targets.hitAt(point)?.id)
            assertTrue(h.surface.semantics.nodes.none { it.info.id == "under" })
            assertTrue(last.contentEquals(early), "Scale $scale, differing bytes ${last.indices.count { last[it] != early[it] }}")
            h.click(point)
            assertEquals(1, picked)
            assertEquals(0, leaks)
            assertFalse(h.left.menuOpen)
        }
    }

    @Test fun clickAndReaderChooseOneRegionWithoutDependingOnForwardingOrder() {
        for (forward in listOf(true, false)) Host(forward).use { h ->
            var first = 0
            var second = 0
            var show = true
            h.frame = {
                h.left.paint(this, h.area.copy(w = 240.0), h.theme) {
                    list("first", "First", 9, first) { i -> ListRow("a$i", "First $i") { first = i } }
                }
                if (show) h.right.paint(this, h.area.copy(x = 252.0, w = 240.0), h.theme) {
                    list("second", "Second", 9, second) { i -> ListRow("b$i", "Second $i") { second = i } }
                }
            }
            h.draw()
            h.click(h.point("b1"))
            assertEquals(1, second)
            assertTrue(h.surface.key(Key("down")))
            assertEquals(0, first, "forward=$forward")
            assertEquals(2, second)
            assertTrue(h.surface.key(Key("down")))
            assertEquals(3, second)
            h.draw()
            assertTrue(h.surface.perform(h.node("a0").serial, Act.FOCUS))
            assertTrue(h.surface.key(Key("down")))
            assertEquals(1, first)
            assertEquals(3, second)
            assertTrue(h.surface.key(Key("s", command = true)))
            assertEquals(1, h.shortcuts)
            h.draw()
            h.click(h.point("b2"))
            show = false
            h.draw()
            h.right.key(Key("down"))
            assertEquals(2, second, "unmounted view received a key")
        }
    }

    @Test fun wheelUsesTheUpperVisibleReceiverOnceAndZoomStaysWithTheHost() {
        for (forward in listOf(false, true)) Host(forward).use { h ->
            h.frame = {
                h.left.paint(this, h.area, h.theme) { text("long", "Long", size = Size(height = 940.0)) }
                h.right.paint(this, h.area.copy(w = 240.0), h.theme) { text("more", "More", size = Size(height = 700.0)) }
            }
            h.draw()
            h.surface.wheel(Pt(52.0, 50.0), 0.0, 38.5)
            assertEquals(38.5, h.right.scroll.offset)
            assertEquals(0.0, h.left.scroll.offset)
            h.surface.wheel(Pt(300.0, 50.0), 0.0, 22.0)
            assertEquals(22.0, h.left.scroll.offset)
            val previous = h.wheels
            h.surface.wheel(Pt(52.0, 50.0), 0.0, 47.0, zoom = true)
            assertEquals(previous + 1, h.wheels)
            assertEquals(38.5, h.right.scroll.offset)
        }
    }

    @Test fun nativeEditorCommandsFollowTheMountedFieldAndCompositionWins() {
        for (forward in listOf(true, false)) Host(forward).use { h ->
            val name = TextField("name", "Name")
            val notes = TextField("notes", "Notes")
            val log = mutableListOf<String>()
            h.frame = {
                h.left.paint(this, h.area.copy(w = 240.0), h.theme) {
                    form("first", "Save name", onSubmit = { log += "name" }) { field(name) }
                }
                h.right.paint(this, h.area.copy(x = 252.0, w = 240.0), h.theme) {
                    form("second", "Save notes", onSubmit = { log += "notes" }) { field(notes) }
                }
            }
            h.draw()
            h.surface.focus(notes)
            assertFalse(h.surface.key(Key("enter"), composing = true))
            assertTrue(log.isEmpty())
            assertTrue(h.surface.key(Key("enter")))
            assertEquals(listOf("notes"), log)
            h.draw()
            h.surface.focus(name)
            assertTrue(h.surface.key(Key("enter")))
            assertEquals(listOf("notes", "name"), log)
        }
    }

    @Test fun changingTheRegionOwnerRetiresTheOldSerialEvenForEqualLocalNames() {
        Host().use { h ->
            var next = false
            var presses = 0
            h.frame = {
                val owner = if (next) h.right else h.left
                owner.paint(this, h.area, h.theme) { button("save", "Save") { presses++ } }
            }
            h.draw()
            val original = h.node("save")
            h.surface.press(original.info.at.center)
            next = true
            h.draw()
            h.surface.release(original.info.at.center)
            assertNotEquals(original.serial, h.node("save").serial)
            assertFalse(h.surface.perform(original.serial, Act.PRESS))
            assertEquals(0, presses)
        }
    }

    @Test fun aDialogAndItsPixelsCoverLaterSiblingsInsideAnOffsetClip() = Host().use { h ->
        var first = false
        var calls = 0
        val area = Rect(7.5, 6.25, 386.0, 282.0)
        fun Scene.top() = h.left.paintOverlay(this, area, area, h.theme) {
            dialog("ask", true, "Settings", onDismiss = {}) {
                custom("drawing", Size(height = 56.0)) { at ->
                    calls++
                    offscreen(30, 30) { canvas -> canvas.fill(Rect(0.0, 0.0, 30.0, 30.0), Rgba(223, 92, 40)) }
                        .use { image(it, at) }
                }
            }
        }
        h.frame = {
            inside(Rect(32.0, 46.0, 400.0, 288.0)) {
                if (first) top()
                h.right.paint(this, area, h.theme) { button("back", "Behind") { fail("background") } }
                if (!first) top()
            }
        }
        for (scale in listOf(1.0, 1.25, 2.0)) {
            first = false
            val expected = h.pixels(scale)
            first = true
            val actual = h.pixels(scale)
            assertTrue(expected.contentEquals(actual), "Dialog pixels at $scale")
        }
        assertEquals(6, calls)
        assertTrue(h.surface.targets.none { it.id == "back" })
    }

    @Test fun openingMenuBeforePaintingTakesPrecedenceAndBlurClearsTheRightOwner() {
        for (forward in listOf(true, false)) Host(forward).use { h ->
            var row = 0
            var selected = 0
            h.frame = {
                h.left.paint(this, h.area.copy(w = 240.0), h.theme) {
                    list("pages", "Pages", 11, row) { i -> ListRow("page$i", "Page $i") { row = i } }
                }
                h.right.paint(this, h.area.copy(x = 252.0, w = 240.0), h.theme) {
                    menuButton("colors", "Colors") { listOf(MenuEntry("ink", "Green") { selected++ }) }
                }
            }
            h.draw()
            h.click(h.point("page1"))
            h.draw()
            h.click(h.point("colors"))
            assertTrue(h.right.menuOpen)
            assertTrue(h.surface.key(Key("down")))
            assertTrue(h.surface.key(Key("enter")))
            assertEquals(1, row)
            assertEquals(1, selected)
            h.draw()
            h.click(h.point("colors"))
            h.surface.blur()
            assertFalse(h.right.menuOpen)
        }
    }
}
