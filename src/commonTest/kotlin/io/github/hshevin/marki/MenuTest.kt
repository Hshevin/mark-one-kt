package io.github.hshevin.marki

import kotlin.test.*

class MenuTest {
    private val controls = Controls {}
    private val bounds = Rect(10.0, 20.0, 400.0, 420.0)
    private val anchor = Rect(334.0, 354.0, 60.0, 30.0)
    private val actions = mutableListOf<String>()
    private var invalidations = 0
    private val dismiss: () -> Unit = { actions += "dismiss" }
    private val invalidate: () -> Unit = { invalidations++ }

    private fun menu() = MenuSession(listOf(
        MenuEntry("locked", "锁定", checked = true, enabled = false, detail = "只读") { fail() },
        MenuEntry("light", "浅色", checked = true) { actions += "light" },
        MenuEntry("dark", "深色") { actions += "dark" },
        MenuEntry("remove", "移除", danger = true) { actions += "remove" },
        MenuEntry("hidden", "隐藏", enabled = false) { fail() },
    ))

    private fun frame(
        state: MenuSession, area: Rect = bounds, at: Rect = anchor,
        canvas: Canvas = TestCanvas(), colors: SceneStyle = palette,
    ): List<SemanticNode> {
        controls.enableSemantics()
        val scene = controls.scene(canvas, colors, 1.5)
        controls.describe(scene, area) {
            scene.item("lower", area, "底层", role = Role.BUTTON) { fail("menu let a click through") }
            state.paint(scene, "menu", "外观", at, area, dismiss, invalidate)
        }
        return controls.semantics.nodes
    }

    private fun node(id: String) = controls.semantics.nodes.single { it.info.id == id }
    private fun click(point: Pt) {
        assertTrue(controls.press(point))
        controls.release(point)
    }

    @Test fun narrowDockCommandsKeepTheTargetVisibleAndTheFullAccessibleName() {
        val previous = MarkILocale.tag
        val canvas = io.github.hshevin.marki.design.MeasuredCanvas()
        val targets = listOf("Calques", "Historique")
        val state = MenuSession(targets.map { title ->
            MenuEntry(title, DockStrings.increaseHeight(title)) {}
                .withLabel { DockStrings.increaseHeight(title) }
                .withNarrowLabel { DockStrings.raisePane.text to title }
        })
        try {
            MarkILocale.use("fr")
            val narrow = bounds.copy(w = 176.0)
            frame(state, area = narrow, canvas = canvas)
            for (title in targets) {
                assertEquals("Augmenter la hauteur du volet $title", node(title).info.name)
                assertTrue(title in canvas.recording.labels)
                assertTrue(canvas.labelWidth(title, 12.0, true) < node(title).info.at.w - 34)
            }
            assertEquals(2, canvas.recording.labels.count { it == "Hauteur +" })
            canvas.recording.labels.clear()
            MarkILocale.use("zh-Hans")
            frame(state, canvas = canvas)
            assertTrue(DockStrings.increaseHeight("Calques") in canvas.recording.labels)
        } finally {
            MarkILocale.use(previous)
        }
    }

    @Test fun measuringThePopupMatchesTheShieldAndMenuWithoutChangingScrollOrFocus() {
        val state = MenuSession(List(30) { i -> MenuEntry("row-$i", "Row $i") { actions += "$i" } })
        val compact = Rect(22.5, 48.0, 188.0, 171.0)
        val below = Rect(30.0, 54.0, 12.0, 20.0)
        val empty = Rect(22.5, 48.0, 0.0, 0.0)
        assertEquals(empty, state.frame(anchor, compact.copy(w = 0.0)))
        assertEquals(empty, state.frame(anchor, compact.copy(h = -1.0)))
        assertEquals(Rect(30.5, 64.0, 172.0, 147.0), state.frame(below, compact))
        assertFalse(state.scroll(1.0))
        for (room in listOf(bounds, compact, compact.copy(w = 18.0, h = 29.0))) {
            for (at in listOf(anchor, below, below.translate(-300.0, 180.0))) {
                val box = state.frame(at, room)
                frame(state, room, at)
                assertEquals(box, node("menu").info.at)
                assertEquals(box, controls.hits.single { it.id == "menu-box" }.at)
                assertEquals(box, state.frame(at, room))
            }
        }
        frame(state, compact)
        assertTrue(state.key(Key("end"), dismiss, invalidate))
        frame(state, compact)
        val last = node("row-29")
        assertTrue(last.info.focused)
        val before = invalidations
        repeat(3) { state.frame(below, bounds.copy(h = 1800.0)) }
        assertEquals(before, invalidations)
        assertFalse(state.scroll(1.0))
        assertTrue(state.key(Key("enter"), dismiss, invalidate))
        assertEquals(listOf("dismiss", "29"), actions)
        assertEquals(empty, state.frame(below, compact))
    }

    @Test fun swatchesLeaveRoomForTheCheckAndDetailWithoutAddingHitsOrReaderNodes() {
        val swatch = Rgba(40, 115, 215, 135)
        val base = TestCanvas()
        val dots = mutableListOf<Rect>()
        val text = mutableMapOf<String, Rect>()
        val canvas = object : Canvas by base {
            override fun circle(center: Pt, radius: Double, color: Rgba) {
                if (color == swatch) {
                    val point = base.origin + center
                    dots += Rect(point.x - radius, point.y - radius, radius * 2, radius * 2)
                }
            }
            override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {
                text[words] = box.translate(base.origin.x, base.origin.y)
            }
        }
        val choose: () -> Unit = { actions += "legacy" }
        val old = MenuEntry("old", "Old", false, true, "Ctrl+1", false, choose)
        val trailing = MenuEntry("tail", "Tail", false, false, "", false) { fail() }
        assertNull(old.swatch)
        assertSame(choose, old.choose)
        assertNull(trailing.swatch)
        val state = MenuSession(listOf(
            MenuEntry("blue", "Blue", checked = true, detail = "Ctrl+2", swatch = swatch) { actions += "blue" },
            old, trailing,
        ))
        val nodes = frame(state, canvas = canvas)
        val row = node("blue").info
        assertEquals(listOf("blue", "old", "tail"), nodes.filter { it.info.role == Role.MENU_ITEM }.map { it.info.id })
        assertTrue(row.selected)
        assertEquals("Blue", row.name)
        assertEquals("Ctrl+2", row.hint)
        val dot = dots.single()
        assertTrue(row.at.contains(dot.center))
        assertTrue(text.getValue("✓").right < dot.left)
        assertTrue(dot.right < text.getValue("Blue").left)
        assertTrue(text.getValue("Blue").right < text.getValue("Ctrl+2").left)
        assertEquals(text.getValue("Old").left, text.getValue("Tail").left)
        assertEquals(1, controls.hits.count { it.id == "blue" })
        click(dot.center)
        assertEquals(listOf("dismiss", "blue"), actions)
    }

    @Test fun longShortcutsWidenOneAlignedColumnWithoutTakingOverTheLabels() {
        val base = TestCanvas()
        val text = mutableMapOf<String, Rect>()
        val canvas = object : Canvas by base {
            override fun labelWidth(words: String, size: Double, strong: Boolean) = words.length * 6.0
            override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {
                text[words] = box.translate(base.origin.x, base.origin.y)
            }
        }
        fun show(vararg details: String, area: Rect = bounds) {
            text.clear()
            frame(MenuSession(details.map { MenuEntry(it, "Open $it", detail = it) {} }), area, canvas = canvas)
        }
        show("Ctrl+O", "Ctrl+Shift+O")
        val short = text.getValue("Ctrl+O")
        val long = text.getValue("Ctrl+Shift+O")
        assertTrue(long.w > 12 * 6.0)
        assertEquals(short.left, long.left)
        assertTrue(text.getValue("Open Ctrl+Shift+O").right < long.left)
        show("Ctrl+O")
        assertEquals(58.0, text.getValue("Ctrl+O").w)
        show("Ctrl+Alt+Shift+Page Down", area = bounds.copy(w = 200.0))
        assertEquals(node("Ctrl+Alt+Shift+Page Down").info.at.w * .4, text.getValue("Ctrl+Alt+Shift+Page Down").w, 1e-6)
    }

    @Test fun theOptionalDotYieldsToTextInAVeryNarrowMenu() {
        val swatch = Rgba(72, 91, 252)
        val base = TestCanvas()
        val canvas = object : Canvas by base {
            override fun circle(center: Pt, radius: Double, color: Rgba) { assertNotEquals(swatch, color) }
        }
        val state = MenuSession(listOf(MenuEntry("blue", "Blue", swatch = swatch) {}))
        frame(state, bounds.copy(w = 88.0), canvas = canvas)
        assertTrue("Blue" in base.labels)
        assertFalse(node("blue").info.selected)
    }

    @Test fun menuReplacesTheUnderlyingTreeAndDismissesOnlyOnAnOutsideClick() {
        val state = menu()
        val nodes = frame(state)
        val popup = node("menu")
        assertEquals(Rect(150.0, 137.0, 252.0, 213.0), popup.info.at)
        assertEquals(Role.MENU, popup.info.role)
        assertEquals(5, popup.info.count)
        assertEquals("关闭菜单", node("menu-close").info.name)
        assertEquals(7, nodes.size)
        assertTrue(nodes.drop(1).all { it.parent == popup.serial })
        assertTrue(nodes.none { it.info.id in setOf("menu-shade", "menu-box", "lower") })
        assertTrue(controls.hits.none { it.id == "lower" })
        val disabled = node("locked")
        assertFalse(disabled.info.enabled)
        assertTrue(disabled.info.selected)
        assertEquals("只读", disabled.info.hint)
        assertFalse(controls.perform(disabled.serial, Act.PRESS))
        click(disabled.info.at.center)
        assertTrue(actions.isEmpty())
        val outside = Pt(16.0, 28.0)
        controls.press(outside)
        controls.release(node("light").info.at.center)
        controls.press(node("remove").info.at.center)
        controls.release(outside)
        assertTrue(actions.isEmpty())
        click(outside)
        assertEquals(listOf("dismiss"), actions)
        assertFalse(state.key(Key("enter"), dismiss, invalidate))
    }

    @Test fun reopeningWithIdenticalIdsRetiresBothPointerAndAccessibleActions() {
        val old = menu()
        frame(old)
        val first = node("light")
        assertTrue(controls.press(first.info.at.center))
        val replacement = menu()
        frame(replacement)
        val next = node("light")
        assertNotEquals(first.serial, next.serial)
        assertNotEquals(first.info.subject, next.info.subject)
        controls.release(first.info.at.center)
        assertFalse(controls.perform(first.serial, Act.PRESS))
        assertTrue(actions.isEmpty())
        assertTrue(controls.perform(next.serial, Act.PRESS))
        assertEquals(listOf("dismiss", "light"), actions)
    }

    @Test fun tabAndArrowsWrapSkipDisabledRowsAndDismissBeforeTheCommand() {
        val state = menu()
        fun focus(name: String, expected: String, shift: Boolean = false) {
            assertTrue(state.key(Key(name, shift = shift), dismiss, invalidate))
            frame(state)
            assertEquals(node(expected).serial, controls.semantics.focus)
            assertTrue(node(expected).info.focused)
            assertTrue(node("light").info.selected)
            assertFalse(node("dark").info.selected)
        }
        frame(state)
        assertFalse(state.key(Key("n", command = true), dismiss, invalidate))
        assertTrue(state.key(Key("enter"), dismiss, invalidate))
        assertTrue(actions.isEmpty())
        focus("down", "light")
        focus("tab", "remove", shift = true)
        focus("tab", "light")
        focus("up", "remove")
        focus("home", "light")
        focus("end", "remove")
        focus("up", "dark")
        assertTrue(state.key(Key("enter"), dismiss, invalidate))
        assertEquals(listOf("dismiss", "dark"), actions)
        assertFalse(state.key(Key("escape"), dismiss, invalidate))
        assertEquals(2, actions.size)
    }

    @Test fun escapeCloseButtonAndDismissActionNeverRunACommand() {
        assertTrue(menu().key(Key("escape"), dismiss, invalidate))
        frame(menu())
        click(node("menu-close").info.at.center)
        frame(menu())
        val serial = node("menu").serial
        assertTrue(controls.perform(serial, Act.DISMISS))
        assertFalse(controls.perform(serial, Act.DISMISS))
        assertEquals(List(3) { "dismiss" }, actions)
    }

    @Test fun focusingCloseThenPressingEnterDoesNotRunThePreviouslyHighlightedItem() {
        val state = menu()
        frame(state)
        state.key(Key("end"), dismiss, invalidate)
        frame(state)
        assertTrue(node("remove").info.focused)
        val button = node("menu-close")
        assertTrue(controls.perform(button.serial, Act.FOCUS))
        frame(state)
        assertEquals(button.serial, controls.semantics.focus)
        assertTrue(state.key(Key("enter"), dismiss, invalidate))
        assertEquals(listOf("dismiss"), actions)
    }

    @Test fun enterDoesNotExecuteACommandScrolledOutOfSight() {
        val state = MenuSession(List(30) { i -> MenuEntry("row-$i", "选项 $i") { actions += "$i" } })
        frame(state)
        state.key(Key("down"), dismiss, invalidate)
        assertTrue(state.scroll(300.0))
        frame(state)
        assertFalse(controls.hits.any { it.id == "row-0" })
        assertTrue(state.key(Key("enter"), dismiss, invalidate))
        assertTrue(actions.isEmpty())
        state.key(Key("home"), dismiss, invalidate)
        frame(state)
        assertTrue(node("row-0").info.focused)
        state.key(Key("enter"), dismiss, invalidate)
        assertEquals(listOf("dismiss", "0"), actions)
    }

    @Test fun tallMenusStayInsideTheirBoundsAndOnlyDescribeTheVisiblePageAndItsNeighbors() {
        val state = MenuSession(List(100) { i -> MenuEntry("row-$i", "选项 $i") { actions += "$i" } })
        val area = Rect(10.0, 20.0, 210.0, 171.0)
        val at = Rect(20.0, 24.0, 20.0, 10.0)
        fun draw() = frame(state, area, at).filter { it.info.role == Role.MENU_ITEM }
        assertEquals(listOf(0, 1, 2, 3), draw().map { it.info.index })
        assertEquals(Rect(18.0, 36.0, 194.0, 147.0), node("menu").info.at)
        assertEquals(node("menu").serial, node("menu-scroll").parent)
        assertFalse(state.scroll(-5.0))
        assertTrue(state.key(Key("pageDown"), dismiss, invalidate))
        assertEquals((2..6).toList(), draw().map { it.info.index })
        assertTrue(node("row-6").info.offscreen)
        assertTrue(controls.perform(node("row-6").serial, Act.REVEAL))
        draw()
        assertFalse(node("row-6").info.offscreen)
        assertTrue(controls.perform(node("row-6").serial, Act.FOCUS))
        draw()
        assertEquals(node("row-6").serial, controls.semantics.focus)
        assertTrue(state.key(Key("end"), dismiss, invalidate))
        assertEquals((96..99).toList(), draw().map { it.info.index })
        assertTrue(node("row-99").info.focused)
        assertFalse(state.scroll(1.0))
        assertTrue(state.key(Key("enter"), dismiss, invalidate))
        assertEquals(listOf("dismiss", "99"), actions)
    }

    @Test fun noEnabledEntryOrVerySmallWindowStillAllowsCancellation() {
        val state = MenuSession(listOf(MenuEntry("disabled", "等待", enabled = false) { fail() }))
        for (size in listOf(1.0, 15.0, 48.0, 74.0, 120.0)) {
            val room = Rect(20.0, 30.0, size, size)
            frame(state, room, anchor)
            assertTrue(controls.hits.all { it.at.intersection(room) == it.at })
            assertTrue(state.key(Key("up"), dismiss, invalidate))
            assertTrue(state.key(Key("enter"), dismiss, invalidate))
            assertTrue(actions.isEmpty())
        }
        assertTrue(state.key(Key("escape"), dismiss, invalidate))
        assertEquals(listOf("dismiss"), actions)
    }

    @Test fun entryTextUsesTheActiveThemeForDisabledAndDestructiveChoices() {
        val ink = mutableMapOf<String, Rgba>()
        val canvas = object : Canvas by TestCanvas() {
            override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {
                ink[words] = color
            }
        }
        val state = menu()
        for (tone in listOf(8, 245)) {
            val normal = Rgba(tone, tone, tone)
            val disabled = Rgba(128, 128, 128)
            val danger = Rgba(202, 44, 45)
            val colors = object : SceneStyle by SceneStyle(normal, normal, normal) {
                override val disabled = disabled
                override val danger = danger
            }
            frame(state, canvas = canvas, colors = colors)
            assertEquals(disabled, ink["锁定"])
            assertEquals(disabled, ink["只读"])
            assertEquals(normal, ink["浅色"])
            assertEquals(danger, ink["移除"])
        }
    }
}
