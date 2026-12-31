package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class TabRevealTest {
    private class Page(standalone: Boolean = false) : WindowPeer, AutoCloseable {
        val area = Rect(0.0, 0.0, 320.0, 120.0)
        val theme = Theme(false)
        var body: Ui.() -> Unit = {}
        var selected = false
        lateinit var ui: UiState
        override val layoutCanvas: Canvas = object : Canvas by MeasuredCanvas(), TextMeasurementCanvas {
            override val textMeasurementKey = Any()
        }
        val window = if (!standalone) null else Window(DesignSystem().options("tabs", "Tabs"), this) {
            ui = UiState(it, animate = false)
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) = ui.paint(scene, bounds, theme, body = body)
            }
        }
        val surface = window?.surface ?: Surface(this, object : SurfaceContent {})
        init {
            if (window == null) {
                ui = UiState(surface, animate = false)
                surface.refreshForInput = ::paint
            }
        }
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            selected = style.selectAll
            return true
        }
        override fun place(box: Rect, style: FieldStyle) {}
        override fun copy(text: String) = false
        override fun paste(): String? = null
        override fun chooseFile(title: String): String? = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() {}
        override fun endEdit(): String? = null
        override fun close() { window?.closed() ?: surface.close() }
        fun paint() {
            if (window != null) window.paint(layoutCanvas, area, 1.0, false)
            else surface.frame(1.0) { hits, over, pressed ->
                val scene = Scene(layoutCanvas, theme.palette.colors(), 1.0, hits, over, pressed)
                surface.describe(scene, area) { ui.paint(scene, area, theme, body = body) }
            }
        }
        fun key(name: String, shift: Boolean = false) = assertTrue(surface.key(Key(name, shift = shift)), name)
        fun focus() = surface.semantics.run { nodes.singleOrNull { it.serial == focus }?.info }
    }

    private val size = Size(height = 40.0)
    private fun Ui.buttons() = column("items", gap = Space.NONE) {
        repeat(9) { button("b$it", "B$it", enabled = it != 4, size = size) {} }
    }

    private fun walk(dialog: Boolean = false, content: Ui.() -> Unit) = Page().use { p ->
        p.surface.keyboardNavigation = true
        p.body = content
        p.paint()
        assertFalse(p.surface.key(Key("f6"), composing = true))
        p.key("f6")
        p.paint()
        val order = listOfNotNull(if (dialog) assertNotNull(p.focus()).name else null) +
            (0..8).filter { it != 4 }.map { "B$it" }
        for (reverse in listOf(false, true)) for (step in 1..order.size) {
            p.key("tab", reverse)
            p.paint()
            val expected = order[(if (reverse) -step else step).mod(order.size)]
            val current = assertNotNull(p.focus(), expected)
            assertEquals(expected, current.name)
            if (expected.startsWith("B")) assertEquals(40.0, current.at.h, expected)
        }
    }

    @Test fun page() = walk { buttons() }
    @Test fun area() = walk { scrollArea("s", "Items", scroll) { buttons() } }
    private val scroll = ScrollState()
    private val inner = ScrollState()
    @Test fun nested() = walk {
        scrollArea("s", "Items", scroll) {
            text("lead", "Start", size = Size(height = 180.0))
            scrollArea("inner", "More", inner, Size(height = 94.0)) { buttons() }
        }
    }
    @Test fun dialog() = walk(true) {
        button("behind", "Behind") {}
        dialog("d", true, "Dialog", onDismiss = {}) { buttons() }
    }

    @Test fun cachedRegion() {
        var declarations = 0
        walk { region("cached", Unit) { declarations++; buttons() } }
        assertEquals(1, declarations)
    }

    private val fields = List(6) { TextField("f$it", "F$it") }
    private fun fields(standalone: Boolean) = Page(standalone).use { p ->
        p.body = {
            column("items", gap = Space.NONE) {
                for (f in fields) {
                    textField(f, size)
                    button("b${f.id}", "B${f.id}", size = size) {}
                }
            }
        }
        p.paint()
        if (!standalone) {
            assertFalse(p.surface.key(Key("tab")))
            p.surface.keyboardNavigation = true
            p.key("tab")
        } else {
            p.surface.keyboardNavigation = false
            p.surface.focus(fields.first())
        }
        p.paint()
        for (reverse in listOf(false, true)) for (step in 1..fields.size) {
            assertFalse(p.surface.key(Key("tab"), composing = true))
            p.key("tab", reverse)
            p.paint()
            assertSame(fields[(if (reverse) -step else step).mod(fields.size)], p.surface.editing)
        }
        p.surface.keyboardNavigation = true
        p.key("f6")
        p.paint()
        repeat(fields.size) {
            assertEquals("bf$it", p.focus()?.id)
            p.key("tab")
            p.paint()
        }
    }
    @Test fun standaloneFields() = fields(true)
    @Test fun embeddedFields() = fields(false)

    @Test fun explicitFocus() = Page(true).use { p ->
        p.body = { for (field in fields) textField(field, size) }
        p.paint()
        p.surface.focus(fields.last(), selectAll = true)
        p.paint()
        assertSame(fields.last(), p.surface.editing)
        assertTrue(p.selected)
        assertTrue(p.ui.scroll.offset > 0)
        p.surface.focus(TextField("f5", "Other"))
        assertSame(fields.last(), p.surface.focused)
    }

    @Test fun invalidForm() = Page(true).use { p ->
        p.body = {
            form("form", "Edit", onSubmit = { fail() }) {
                fields.forEachIndexed { i, f -> field(f) { if (i >= 4) "Missing" else null } }
            }
        }
        p.paint()
        p.surface.focus(fields.first())
        p.paint()
        assertSame(fields.first(), p.surface.editing)
        p.key("enter")
        p.paint()
        assertSame(fields[4], p.surface.editing)
        assertTrue(p.selected)
    }

    @Test fun consecutiveKeys() {
        for (sync in listOf(true, false)) for (key in listOf("enter", "space")) Page().use { p ->
            val actions = mutableListOf<Int>()
            p.surface.keyboardNavigation = true
            p.body = { column("items", gap = Space.NONE) {
                repeat(8) { i -> button("b$i", "B$i", size = size) { actions += i } }
            } }
            p.paint()
            assertEquals(listOf("b0", "b1", "b2"), p.surface.semantics.nodes.filter { it.info.role == Role.BUTTON }.map { it.info.id })
            assertFalse(p.surface.targets.any { it.id == "b3" })
            p.key("f6")
            p.paint()
            if (!sync) p.surface.refreshForInput = null
            repeat(5) { p.key("tab") }
            p.key(key)
            p.paint()
            if (sync) assertEquals(listOf(5), actions) else {
                assertTrue(actions.isEmpty())
                assertEquals("b5", p.focus()?.id)
            }
        }
    }

    @Test fun cancelPending() {
        for (change in listOf("remove", "disable", "replace", "dialog", "blur", "close")) Page().use { p ->
            var changed = false
            p.surface.keyboardNavigation = true
            p.body = {
                column("items", gap = Space.NONE) {
                    repeat(4) { i ->
                        val target = changed && i == 3
                        if (!target || change != "remove") button("b$i", "B$i", size = size,
                            enabled = !target || change != "disable",
                            subject = if (target && change == "replace") "new" else "old") { fail("pressed $i") }
                    }
                }
                dialog("d", changed && change == "dialog", "Dialog", onDismiss = {}) {}
            }
            p.paint()
            p.key("f6")
            p.paint()
            p.surface.refreshForInput = null
            p.key("tab", true)
            assertTrue(p.ui.scroll.offset > 0)
            p.key("enter")
            changed = true
            if (change == "blur") p.surface.blur()
            if (change == "close") p.surface.close() else p.paint()
            assertFalse(p.surface.keyboardNavigationActive, change)
            assertNull(p.surface.access.move)
        }
    }

    @Test fun delayedFieldsUseOnlyTheLastConfirmedPlacement() {
        for (change in listOf("keep", "remove", "blur", "subject", "dialog")) Page().use { p ->
            p.surface.keyboardNavigation = true
            var changed = false
            p.body = {
                form("f", "Form", subject = if (changed && change == "subject") "new" else "old", onSubmit = { fail() }) {
                    fields.forEachIndexed { i, f -> if (!changed || change != "remove" || i != 4) field(f) }
                }
                dialog("d", changed && change == "dialog", "Other", onDismiss = {}) {}
            }
            p.paint()
            p.surface.focus(fields.first())
            p.paint()
            p.surface.refreshForInput = null
            repeat(4) { p.key("tab") }
            p.key("enter")
            changed = true
            if (change == "blur") p.surface.blur()
            p.paint()
            assertSame(if (change == "keep") fields[4] else null, p.surface.editing, change)
        }
    }

    @Test fun idleFramesKeepCachedMeasurementAndPaintOnlyTheViewport() = Page().use { p ->
        var measured = 0
        var draws = 0
        p.surface.keyboardNavigation = true
        p.body = {
            region("cached", Unit) {
                repeat(1024) { i ->
                    control("c$i", "Item $i", size = size, measure = {
                        measured++
                        ControlSize(60.0, 40.0)
                    }, onPress = {}) { draws++ }
                }
            }
        }
        p.paint()
        val work = measured
        val tree = p.surface.semantics
        assertEquals(3, draws)
        repeat(3) {
            draws = 0
            p.paint()
            assertEquals(3, draws)
            assertEquals(work, measured)
            assertEquals(tree, p.surface.semantics)
        }
        p.key("f6")
        p.key("tab", true)
        p.paint()
        assertEquals("cached/c1023", p.focus()?.id)
    }

    @Test fun virtualListUsesOnlyPublishedRows() = Page().use { p ->
        var reads = 0
        p.surface.keyboardNavigation = true
        p.body = {
            list("rows", "Rows", 1_000_000, size = Size(height = 120.0)) { i ->
                reads++
                ListRow("r$i", "Row $i") {}
            }
        }
        p.paint()
        val ids = p.surface.semantics.nodes.filter { Act.FOCUS in it.info.acts && !it.info.offscreen }.map { it.info.id }
        assertTrue(ids.size in 2..6)
        p.key("f6")
        for (id in ids + ids.first()) {
            p.paint()
            assertEquals(id, p.focus()?.id)
            p.key("tab")
        }
        assertTrue(reads < 100)
    }
}
