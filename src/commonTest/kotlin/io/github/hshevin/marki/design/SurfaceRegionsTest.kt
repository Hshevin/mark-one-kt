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
        var pageKeys = false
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
            if (pageKeys && event.name == "down") return true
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
        fun render(canvas: Canvas, scale: Double) = surface.frame(scale) { hits, over, held ->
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

    @Test fun dialogNavigationBelongsToOneMountAndScopeEvenForIdenticalNames() {
        for (changeOwner in listOf(false, true)) Host().use { h ->
            var owner = h.left
            var scope = "A"
            val actions = mutableListOf<String>()
            fun Ui.rows() {
                navigableCollection("rows", "Rows", 2, CollectionNavigation(32.0) { CollectionTarget("r$it") }) {
                    repeat(2) { index ->
                        collectionItem("r$index", "Row $index", index, measure = { ControlSize(100.0, 32.0) },
                            onPress = { actions += "r$index" }) { text("Row $index") }
                    }
                }
            }
            h.frame = {
                for (region in listOf(h.left, h.right)) scope(scope) {
                    region.paint(this, h.area, h.theme) {
                        rows()
                        dialog("picker", owner === region, "Choose", onDismiss = {}) { rows() }
                    }
                }
            }
            h.draw()
            assertFalse(h.right.focusItem("rows", 0))
            assertFalse(h.left.focusItem("rows", 0))
            assertTrue(h.left.focusItem("picker/body/rows", 0))
            h.draw()
            assertTrue(h.node("picker/body/r0").info.focused)
            val old = h.node("picker/body/r0").serial
            assertTrue(h.surface.key(Key("down")))
            if (changeOwner) owner = h.right else scope = "B"
            h.surface.invalidate()
            h.surface.key(Key("enter"))
            h.draw()
            assertNull(h.surface.semantics.focus)
            assertFalse(h.surface.perform(old, Act.PRESS))
            assertTrue(actions.isEmpty())
            assertTrue(owner.focusItem("picker/body/rows", 1))
            assertTrue(h.surface.key(Key("enter")))
            assertEquals(listOf("r1"), actions)
        }
    }

    @Test fun pressingWithThePointerNeverMakesReturnOrSpaceRepeatAnActionWithoutFocus() {
        for (forward in listOf(true, false)) Host(forward).use { h ->
            var actions = 0
            h.frame = {
                h.left.paint(this, h.area, h.theme) {
                    control("delete", "Delete", measure = { ControlSize(110.0, 42.0) },
                        onPress = { actions++ }) { text("Delete") }
                    button("ordinary", "Ordinary") { actions++ }
                    switch("option", "Option", false) { actions++ }
                }
            }
            for (id in listOf("delete", "ordinary", "option")) {
                h.draw()
                assertTrue(h.surface.perform(h.node(id).serial, Act.FOCUS))
                h.draw()
                assertTrue(h.node(id).info.focused)
                h.click(h.point(id))
                h.draw()
                assertFalse(h.node(id).info.focused)
                h.surface.key(Key("enter"))
                h.surface.key(Key("space"))
                assertEquals(1, actions, id)
                actions = 0
            }
        }
    }

    @Test fun explicitNavigationStaysWithTheActiveListWhileShortcutsStayWithTheHost() {
        for (forward in listOf(true, false)) Host(forward).use { h ->
            h.pageKeys = true
            var index = 0
            h.frame = {
                h.left.paint(this, h.area, h.theme) {
                    list("items", "Items", 20, index) { i -> ListRow("row$i", "Row $i") { index = i } }
                }
            }
            h.draw()
            assertTrue(h.surface.key(Key("down")))
            assertEquals(1, h.keys, "No list has been selected yet")
            h.click(h.point("row1"))
            assertEquals(1, index)
            assertTrue(h.surface.key(Key("down")))
            assertEquals(2, index)
            assertEquals(1, h.keys)
            assertTrue(h.surface.key(Key("s", command = true)))
            assertEquals(1, h.shortcuts)
            h.draw()
            assertTrue(h.surface.perform(h.node("row2").serial, Act.FOCUS))
            assertTrue(h.surface.key(Key("down")))
            assertEquals(3, index)
            assertTrue(h.surface.key(Key("down", alt = true)))
            assertEquals(2, h.keys)
            assertEquals(3, index)
        }
    }

    @Test fun nestedRegionReceivesTheWheelBeforeItsScrollableParentAndBubblesAtTheEdge() {
        for (forward in listOf(true, false)) Host(forward).use { h ->
            h.frame = {
                h.left.paint(this, h.area, h.theme) {
                    text("title", "Title", size = Size(height = 34.0))
                    custom("nested", Size(height = 122.0)) { box ->
                        h.right.paint(this, box, h.theme) {
                            list("items", "Items", 40, 0, Size(height = 115.0)) { i -> ListRow("row$i", "$i") {} }
                        }
                    }
                    text("long", "Outside", size = Size(height = 780.0))
                }
            }
            h.draw()
            val p = h.point("row0")
            h.surface.wheel(p, 0.0, 61.5)
            h.draw()
            assertEquals(0.0, h.left.scroll.offset)
            assertEquals(61.5, h.node("items-scroll").info.range!!.current)
            h.surface.wheel(p, 0.0, 9000.0)
            h.draw()
            val end = h.node("items-scroll").info.range!!
            assertEquals(end.maximum, end.current)
            h.surface.wheel(p, 0.0, 8.5)
            assertEquals(8.5, h.left.scroll.offset)
            assertEquals(0, h.wheels)
            h.draw()
            h.surface.wheel(Pt(p.x, 214.0), 0.0, 11.0)
            assertEquals(19.5, h.left.scroll.offset)
        }
    }

    @Test fun laterHitInOuterContentCoversAnEarlierNestedRegion() = Host().use { h ->
        h.frame = {
            h.left.paint(this, h.area, h.theme) {
                custom("nested", Size(height = 132.0)) { box ->
                    h.right.paint(this, box, h.theme) {
                        text("child", "Inner", size = Size(height = 800.0))
                    }
                    item("over", Rect(6.5, 8.5, 150.0, 42.0), "Above", role = Role.BUTTON) {}
                }
                text("long", "Outer", size = Size(height = 720.0))
            }
        }
        h.draw()
        h.surface.wheel(h.point("over"), 0.0, 12.5)
        assertEquals(0.0, h.right.scroll.offset)
        assertEquals(12.5, h.left.scroll.offset)
    }

    @Test fun deferredDialogUsesTheOriginalTextMeasurementEnvironment() = Host().use { h ->
        val meter = object : Canvas by TestCanvas(), TextMeasurementCanvas {
            var calls = 0
            override var textMeasurementKey: Any? = "one"
            override fun labelWidth(words: String, size: Double, strong: Boolean): Double {
                calls++
                return words.length * size * .6
            }
        }
        val rows = List(20) { "Line $it" }
        h.frame = {
            h.left.paint(this, h.area, h.theme) {
                dialog("dialog", true, "Details", onDismiss = {}) {
                    for ((i, words) in rows.withIndex()) text("t$i", words)
                }
            }
        }
        h.render(meter, 1.25)
        assertTrue(meter.calls >= 20)
        meter.calls = 0
        h.render(meter, 1.25)
        assertEquals(0, meter.calls, "warm dialog")
        meter.textMeasurementKey = "two"
        h.render(meter, 1.25)
        assertTrue(meter.calls >= 20)
        meter.textMeasurementKey = null
        repeat(2) {
            meter.calls = 0
            h.render(meter, 1.25)
            assertTrue(meter.calls >= 20)
        }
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

    @Test fun nativeHostPainterFollowsTheDialogBackgroundInEitherDeclarationOrder() {
        for (scale in listOf(1.0, 1.25, 2.0)) Host().use { h ->
            val marker = Rgba(23, 37, 81)
            var seen = 0
            fun paint(first: Boolean): ByteArray = offscreen((h.area.w * scale).toInt(), (h.area.h * scale).toInt(), scale) { raw ->
                h.frame = {
                    fun Scene.ask() = h.left.paintOverlay(this, h.area, h.area, h.theme) {
                        dialog("ask", true, "Example", onDismiss = {}) {
                            custom("host", Size(height = 72.0)) { box ->
                                drawNative {
                                    seen++
                                    raw.fill(box, marker)
                                }
                            }
                        }
                    }
                    if (first) ask()
                    h.right.paint(this, h.area, h.theme) { text("title", "Body") }
                    if (!first) ask()
                }
                h.render(raw, scale)
            }.use { image ->
                val pixels = image.copyRgba()
                assertTrue(pixels.indices.step(4).count { i ->
                    pixels[i] == marker.r.toByte() && pixels[i + 1] == marker.g.toByte() &&
                        pixels[i + 2] == marker.b.toByte() && pixels[i + 3] == 255.toByte()
                } > 2000)
                pixels
            }
            val last = paint(false)
            assertTrue(last.contentEquals(paint(true)))
            assertEquals(2, seen)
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
