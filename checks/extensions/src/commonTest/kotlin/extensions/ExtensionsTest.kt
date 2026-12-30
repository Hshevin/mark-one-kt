package extensions

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlin.test.*

/** Independent Gradle consumer. No source inclusion or friend paths to the library. */
class ExtensionsTest {
    private class Screen(val scale: Double = 1.0) : SurfacePeer, AutoCloseable {
        var width = 494.0
        var height = 344.0
        var body: Ui.() -> Unit = {}
        var dark = false
        var editing = 0
        var shortcuts = 0
        var fieldCommand: (TextField, Key) -> Boolean = { _, _ -> false }
        override var composing = false
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean { editing = token; return true }
        override fun endEdit(): String? = null
        override fun place(box: Rect, style: FieldStyle) {}
        override fun copy(text: String) = false
        val surface = Surface(this, object : SurfaceContent {
            override fun fieldKey(field: TextField, event: Key) = fieldCommand(field, event)
            override fun key(event: Key): Boolean {
                if (event.command && event.name == "s") { shortcuts++; return true }
                return false
            }
        })
        val ui = UiState(surface, animate = false)
        init {
            surface.keyboardNavigation = true
            surface.refreshForInput = ::draw
        }

        fun pixels(): ByteArray {
            val theme = Theme(dark)
            val bounds = Rect(8.25, 6.5, width, height)
            return offscreen(((width + 20) * scale).toInt(), ((height + 20) * scale).toInt(), scale) { canvas ->
                surface.frame(scale) { hits, hover, pressed ->
                    val scene = Scene(canvas, theme.palette.colors(), scale, hits, hover, pressed)
                    surface.describe(scene, bounds) { ui.paint(scene, bounds, theme, body = body) }
                }
            }.use { it.copyRgba() }
        }

        fun draw() { pixels() }
        fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }
        fun hit(id: String) = surface.targets.single { it.id == id }
        fun click(id: String) {
            val p = hit(id).at.center
            surface.press(p)
            surface.release(p)
        }
        fun press(name: String) = assertTrue(surface.key(Key(name)), name)
        override fun close() = surface.close()
    }

    @Test fun gridRemeasuresAcrossBreakpointsAndUsesTheSamePublicSemantics() {
        for (density in listOf(1.0, 1.25, 2.0)) Screen(density).use { screen ->
            val grid: Ui.() -> Unit = {
                region("cards", Unit) {
                    layout("grid", Grid(148.0, 6.5)) {
                        repeat(8) { index ->
                            if (index == 4) text("item4", "A line that wraps differently at different widths. ".repeat(2))
                            else button("item$index", "Item $index") {}
                        }
                    }
                }
            }
            screen.body = grid
            for (w in listOf(170.0, 312.5, 540.0, 301.0, 536.0, 239.25)) {
                screen.width = w
                screen.height = 270.0
                val image = screen.pixels()
                val cells = screen.surface.targets.filter { it.id.startsWith("cards/item") }
                val top = cells.filter { it.at.y == 6.5 }
                val expected = when {
                    w < 300 -> 1
                    w >= 500 -> 3
                    else -> if (w - (if (screen.ui.scroll.maximum > 0) 10.0 else 0.0) >= 302.5) 2 else 1
                }
                assertEquals(expected, top.size, "grid at $w")
                assertEquals(8.25, cells.first().at.x)
                for (cell in cells) assertEquals(cell.at, screen.node(cell.id).info.at)
                Screen(density).use { fresh ->
                    fresh.width = w
                    fresh.height = screen.height
                    fresh.body = grid
                    assertTrue(image.contentEquals(fresh.pixels()), "pixels at $density / $w")
                    assertEquals(fresh.surface.semantics.nodes.map { it.info }, screen.surface.semantics.nodes.map { it.info })
                    assertEquals(fresh.surface.targets.map { it.at }, screen.surface.targets.map { it.at })
                }
            }
        }
    }

    @Test fun aKeyboardMoveChangesPixelsReaderAndActivationInOneScrollArea() {
        for (density in listOf(1.0, 1.25, 2.0)) Screen(density).use { screen ->
            val files = ScrollState()
            val folders = ScrollState()
            val actions = mutableListOf<Int>()
            var reads = 0
            screen.height = 200.0
            screen.body = {
                row("panes", gap = Space.NONE, align = Align.STRETCH, wrap = false, size = Size.Grow) {
                    scrollArea("folders", "Folders", folders, Size(width = 124.0)) {
                        repeat(16) { text("folder-$it", "Folder $it", size = Size(height = 40.0)) }
                    }
                    scrollArea("files", "Files", files) { view ->
                        val rows = view.rows(100_000, 40.0, extra = 1)
                        val nav = CollectionNavigation(40.0, columns = 2) { CollectionTarget("item-$it") }
                        navigableCollection("library", "Library", 200_000, nav) {
                            layout("grid", LayoutPolicy { m ->
                                for (i in m.indices) m.measure(i, m.width / 2)
                                LayoutResult(4_000_000.0) {
                                    for (i in indices) place(i, i % 2 * width / 2, (rows.first + i / 2) * 40.0)
                                }
                            }) {
                                for (r in rows) for (i in 2 * r..2 * r + 1) {
                                    reads++
                                    collectionItem("item-$i", "File $i", i,
                                        measure = { ControlSize(80.0, 40.0) }, onPress = { actions += i }) {
                                        fill(bounds, if (state.focused) Rgba(243, 22, 23) else Rgba(72, 47, 42))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            screen.draw()
            screen.press("f6")
            repeat(3) { screen.press("right") }
            screen.press("enter")
            assertEquals(listOf(3), actions)
            repeat(2) { screen.press("pageDown") }
            screen.press("space")
            assertEquals(listOf(3, 23), actions)
            reads = 0
            val image = screen.pixels()
            assertTrue(reads in 10..14)
            assertEquals(0.0, folders.offset)
            assertEquals(280.0, files.offset)
            assertEquals(0.0, screen.ui.scroll.offset)
            val item = screen.node("item-23")
            assertEquals(item.serial, screen.surface.semantics.focus)
            assertTrue(item.info.focused)
            assertEquals(200_000, item.info.count)
            val center = screen.hit(item.info.id).at.center
            val stride = ((screen.width + 20) * density).toInt()
            val offset = ((center.y * density).toInt() * stride + (center.x * density).toInt()) * 4
            assertEquals(243, image[offset].toInt() and 255)
            assertTrue(screen.ui.focusItem("library", 190001))
            screen.press("enter")
            assertEquals(listOf(3, 23, 190001), actions)
        }
    }

    @Test fun aReadOnlyScrollAreaCanPageAndRevealWithoutAnyFakeButtons() {
        val guide = ScrollState()
        Screen().use { s ->
            s.body = {
                scrollArea("sheet", "Help", guide, Size(height = 90.0)) { view ->
                    val rows = view.rows(1000, 30.0, extra = 1)
                    collection("shortcuts", "Shortcuts", 1000) {
                        layout("rows", LayoutPolicy { m ->
                            for (i in m.indices) m.measure(i, m.width)
                            LayoutResult(30_000.0) { for (i in indices) place(i, 0.0, (rows.first + i) * 30.0) }
                        }) {
                            for (index in rows)
                                collectionText("key-$index", "Command $index, F$index", index, size = Size(height = 30.0))
                        }
                    }
                }
            }
            s.draw()
            val item = s.node("key-0")
            assertEquals(Role.TEXT, item.info.role)
            assertTrue(item.info.acts.isEmpty())
            assertEquals("Command 0, F0", item.info.name)
            assertTrue(s.surface.targets.none { it.id.startsWith("key-") })
            val next = s.node("key-3")
            assertEquals(setOf(Act.REVEAL), next.info.acts)
            assertTrue(s.surface.perform(next.serial, Act.REVEAL))
            s.draw()
            assertFalse(s.node("key-3").info.offscreen)
            s.press("end")
            s.draw()
            assertEquals(999, s.node("key-999").info.index)
            assertEquals(1000, s.node("key-999").info.count)
            assertNull(s.surface.semantics.focus)
        }
    }

    @Test fun changingLanguagePreservesCollectionFocusAndDistinguishesTheTwoMenuAnchors() {
        val previous = MarkILocale.tag
        try {
            MarkILocale.use("ja")
            Screen(1.25).use { s ->
                s.height = 180.0
                var focused = -1
                var chosen = 0
                val entry = MenuEntry("choice", "Save") { chosen++ }.withLabel { MarkIStrings.save.text }
                s.body = {
                    collection("actions", "Actions", 8) {
                        repeat(8) { i ->
                            val label = MarkIStrings.save.text
                            val style = theme.type.label.copy(italic = true)
                            collectionItem("tool-$i", label, i,
                                measure = { ControlSize(textWidth(label, style) + 20.0, 40.0) },
                                onPress = { openMenu(listOf(entry)) }) {
                                if (state.focused) focused = i
                                text(label, style = style, center = true)
                            }
                        }
                    }
                }
                s.draw()
                val id = "tool-5"
                val serial = s.node(id).serial
                assertTrue(s.surface.perform(serial, Act.REVEAL))
                s.draw()
                assertTrue(s.surface.perform(serial, Act.FOCUS))
                s.draw()
                assertEquals(5, focused)
                focused = -1
                MarkILocale.use("de")
                s.draw()
                assertEquals(60.0, s.ui.scroll.offset)
                assertEquals(5, focused)
                assertEquals(serial, s.node(id).serial)
                assertEquals("Speichern", s.node(id).info.name)
                assertTrue(s.surface.perform(serial, Act.PRESS))
                s.draw()
                assertEquals("Speichern", s.node("$id.menu").info.name)
                MarkILocale.use("ja")
                s.draw()
                assertEquals("保存", s.node("$id.menu").info.name)
                assertEquals("保存", s.node("choice").info.name)
                s.press("escape")
                s.draw()
                // Deliberately reuse the trigger ID. A surface-anchored menu owns its
                // title and position, even if a control with the same ID is remeasured.
                val anchor = Rect(92.25, 40.5, 0.0, 0.0)
                assertTrue(s.ui.showMenu(id, "Context", anchor, listOf(entry)))
                s.draw()
                val box = s.node("$id.menu").info.at
                MarkILocale.use("de")
                s.draw()
                assertEquals("Context", s.node("$id.menu").info.name)
                assertEquals(box, s.node("$id.menu").info.at)
                assertEquals(anchor.x, box.x)
                assertEquals("Speichern", s.node("choice").info.name)
                assertTrue(s.surface.perform(s.node("choice").serial, Act.PRESS))
                assertEquals(1, chosen)
                assertFalse(s.ui.menuOpen)
            }
        } finally { MarkILocale.use(previous) }
    }

    @Test fun gridReportsGlobalPositionsAndRevealsWithoutActivatingOrDrawingItsNeighbors() {
        for (scale in listOf(1.0, 1.25, 2.0)) Screen(scale).use { s ->
            s.height = 80.0
            s.width = 310.0
            val painted = mutableListOf<Int>()
            var chosen = -1
            s.body = {
                collection("records", "Documents", count = 12) {
                    layout("grid", Grid(140.0, 0.0, 2)) {
                        repeat(12) { i ->
                            collectionItem("doc-$i", "Document $i", i, selected = i == 2, subject = "record$i",
                                measure = { ControlSize(140.0, 40.0) }, onPress = { chosen = i }) {
                                painted += i
                                text("Document $i")
                            }
                        }
                    }
                }
            }
            s.draw()
            assertEquals(listOf(0, 1, 2, 3), painted)
            val next = s.node("doc-5")
            assertEquals(s.node("records").serial, next.parent)
            assertEquals(12, next.info.count)
            assertEquals(5, next.info.index)
            assertEquals(setOf(Act.REVEAL), next.info.acts)
            assertFalse(s.surface.targets.any { it.id == "doc-5" })
            assertTrue(s.surface.perform(next.serial, Act.REVEAL))
            painted.clear()
            s.draw()
            assertEquals(listOf(2, 3, 4, 5), painted)
            assertEquals(-1, chosen)
            assertEquals(40.0, s.ui.scroll.offset)
            assertTrue(s.surface.perform(next.serial, Act.PRESS))
            assertEquals(5, chosen)
            assertTrue(s.ui.showMenu("document", "Actions", s.node("doc-5").info.at,
                listOf(MenuEntry("open", "Open") {})))
            s.draw()
            assertFalse(s.surface.perform(next.serial, Act.PRESS))
            s.press("escape")
            assertFalse(s.ui.menuOpen)
        }
    }

    @Test fun programmaticMenuDoesNotNeedAnInvisibleButtonOrAnotherInputOwner() {
        for (scale in listOf(1.0, 1.25, 2.0)) Screen(scale).use { screen ->
            val log = mutableListOf<String>()
            screen.body = { button("below", "Background") { fail("underlying action") } }
            screen.draw()
            val anchor = Rect(60.5, 40.25, 0.0, 0.0)
            val entries = listOf(MenuEntry("one", "One") { log.add("one") })
            assertTrue(screen.ui.showMenu("popup", "Actions", anchor, entries))
            screen.draw()
            val popup = screen.node("popup.menu")
            assertEquals(60.5, popup.info.at.x)
            assertEquals(44.25, popup.info.at.y)
            assertEquals(popup.serial, screen.node("one").parent)
            assertTrue(screen.surface.perform(screen.node("one").serial, Act.PRESS))
            assertEquals(listOf("one"), log)
            assertFalse(screen.ui.menuOpen)
            screen.draw()
            assertTrue(screen.ui.showMenu("popup", "Actions", anchor, entries))
            screen.ui.blur()
            screen.draw()
            assertFalse(screen.ui.menuOpen)
            assertFalse(screen.surface.perform(popup.serial, Act.DISMISS))
        }
    }

    @Test fun responsiveDropDownIsItsOwnMeasuredAndFocusableControl() = Screen().use { screen ->
        val selected = stateOf("pdf")
        var presses = 0
        screen.body = {
            dropDown("format", "Export format", formats, selected.value, "record") { selected.value = it }
            dropDown("archive", "Archive", formats, "pdf", "copy", enabled = false) { fail("disabled") }
            button("save", "Save") { presses++ }
        }
        screen.draw()
        val wide = screen.hit("format").at
        val trigger = screen.node("format")
        assertEquals("Export format · PDF", trigger.info.name)
        assertTrue(screen.node("archive").info.acts.isEmpty())
        assertFalse(screen.surface.perform(screen.node("archive").serial, Act.PRESS))
        screen.width = 155.0
        screen.dark = true
        screen.draw()
        assertTrue(screen.hit("format").at.h > wide.h)
        assertEquals(trigger.serial, screen.node("format").serial)
        screen.press("f6")
        screen.draw()
        assertTrue(screen.node("format").info.focused)
        screen.press("tab")
        screen.draw()
        assertTrue(screen.node("save").info.focused)
        screen.press("space")
        assertEquals(1, presses)
        screen.draw()
        assertTrue(screen.surface.perform(trigger.serial, Act.FOCUS))
        screen.press("down")
        assertTrue(screen.ui.menuOpen)
        screen.press("home")
        screen.press("down")
        screen.press("enter")
        assertEquals("png", selected.value)
        assertFalse(screen.ui.menuOpen)
        screen.draw()
        assertEquals("Export format · PNG 图片", screen.node("format").info.name)
    }

    @Test fun menuHandlesEscapeOutsideReaderDismissalAndHostCommandsWithoutAForwarder() = Screen().use { s ->
        val choices = mutableListOf<String>()
        s.body = { dropDown("export", "Format", formats, "pdf", "file") { choices += it } }
        s.draw()
        s.click("export")
        assertTrue(s.ui.menuOpen)
        s.press("escape")
        assertFalse(s.ui.menuOpen)
        s.draw()
        s.click("export")
        s.draw()
        val menu = s.node("export.menu")
        assertEquals(Role.MENU, menu.info.role)
        assertTrue(s.node("export/pdf").info.selected)
        assertFalse(s.node("export/paper").info.enabled)
        assertFalse(s.surface.perform(s.node("export/paper").serial, Act.PRESS))
        assertTrue(s.surface.perform(menu.serial, Act.DISMISS))
        assertFalse(s.ui.menuOpen)
        s.draw()
        s.click("export")
        s.draw()
        val outside = Pt(495.0, 340.0)
        s.surface.press(outside)
        s.surface.release(outside)
        assertFalse(s.ui.menuOpen)
        s.draw()
        s.click("export")
        assertTrue(s.surface.key(Key("s", command = true)))
        assertEquals(1, s.shortcuts)
        assertFalse(s.ui.menuOpen)
        assertTrue(choices.isEmpty())
        s.draw()
        s.click("export")
        s.draw()
        val choice = s.node("export/png")
        assertTrue(s.surface.perform(choice.serial, Act.PRESS))
        assertEquals(listOf("png"), choices)
        s.draw()
        assertFalse(s.surface.perform(choice.serial, Act.PRESS))
    }

    @Test fun aSmallToolbarReplacesItsOverflowMenuWithoutAnExtraHostFrame() = Screen().use { s ->
        s.width = 285.0
        s.height = 590.0
        val anchor = Rect(250.0, 40.0, 0.0, 0.0)
        var applied = 0
        val entries = listOf(MenuEntry("next", "Position") {
            assertTrue(s.ui.showMenu("position", "Position", anchor,
                listOf(MenuEntry("center", "Center") { applied++ })))
        })
        s.body = { button("more", "More") { assertTrue(s.ui.showMenu("tools", "Tools", anchor, entries)) } }
        s.draw()
        s.click("more")
        s.draw()
        val old = s.node("next").serial
        s.click("next")
        assertTrue(s.ui.menuOpen)
        s.draw()
        assertFalse(s.surface.perform(old, Act.PRESS))
        assertEquals(listOf("position.menu"), s.surface.semantics.nodes.filter { it.info.role == Role.MENU }.map { it.info.id })
        s.press("home")
        s.press("enter")
        assertEquals(1, applied)
        assertFalse(s.ui.menuOpen)
        s.draw()
        s.click("more")
        s.draw()
        s.click("next")
        s.press("escape")
        assertFalse(s.ui.menuOpen)
        assertEquals(1, applied)
    }

    @Test fun exitRoutesTheNextArrowBackToTheDocumentBeforeAnotherPaint() {
        for (exit in listOf("escape", "f6")) Screen().use { s ->
            val surface = s.surface
            surface.refreshForInput = null
            var pages = 0
            var toolbarKeys = 0
            s.body = {
                control("tool", "Tool", measure = { ControlSize(80.0, 32.0) }, onPress = {},
                    onKey = { toolbarKeys++; true }) { text("Tool") }
            }
            fun dispatch(key: String) {
                if ((key == "f6" || surface.keyboardNavigationActive) && surface.key(Key(key))) return
                if (key == "right") pages++
            }
            s.draw()
            assertFalse(surface.keyboardNavigationActive)
            dispatch("f6")
            assertTrue(surface.keyboardNavigationActive)
            s.draw()
            val snapshot = surface.semantics
            assertEquals(s.node("tool").serial, snapshot.focus)
            dispatch(exit)
            assertFalse(surface.keyboardNavigationActive)
            assertSame(snapshot, surface.semantics)
            dispatch("right")
            assertEquals(1, pages, exit)
            assertEquals(0, toolbarKeys)
        }
    }

    @Test fun onlyAnExplicitNonModalNavigationExitNotifiesTheHost() {
        for (key in listOf("escape", "f6")) Screen().use { s ->
            var exits = 0
            var subject = "A"
            var dialog = false
            s.surface.onKeyboardNavigationExit = {
                assertFalse(s.surface.keyboardNavigationActive)
                exits++
            }
            s.body = {
                button("action", "Move", subject = subject) {}
                dialog("sheet", dialog, "Sheet", onDismiss = { dialog = false }) {
                    button("ok", "OK") {}
                }
            }
            s.draw()
            s.press("f6")
            s.press(key)
            assertEquals(1, exits)
            s.draw()
            assertTrue(s.surface.perform(s.node("action").serial, Act.FOCUS))
            assertFalse(s.surface.keyboardNavigationActive)
            s.surface.key(Key("escape"))
            s.press("f6")
            s.surface.blur()
            assertFalse(s.surface.keyboardNavigationActive)
            s.surface.key(Key("escape"))
            s.press("f6")
            s.surface.keyboardNavigation = false
            assertFalse(s.surface.keyboardNavigationActive)
            s.surface.keyboardNavigation = true
            assertEquals(1, exits)
            s.press("f6")
            subject = "B"
            s.surface.invalidate()
            s.draw()
            assertFalse(s.surface.keyboardNavigationActive)
            s.surface.key(Key(key))
            assertEquals(1, exits)
            s.surface.blur()
            s.draw()
            s.press("f6")
            assertTrue(s.ui.showMenu("more", "More", Rect(30.0, 30.0, 0.0, 0.0),
                listOf(MenuEntry("choice", "Choice") {})))
            s.press("escape")
            assertFalse(s.ui.menuOpen)
            s.surface.blur()
            dialog = true
            s.draw()
            s.press("f6")
            s.press(key)
            assertEquals(1, exits)
            dialog = false
            s.draw()
            s.press("f6")
            s.composing = true
            assertFalse(s.surface.key(Key(key)))
            s.composing = false
            s.surface.close()
            assertFalse(s.surface.keyboardNavigationActive)
            assertEquals(1, exits)
            assertNull(s.surface.onKeyboardNavigationExit)
        }
    }

    @Test fun replacingTheSubjectWithdrawsPointerAndMenuActions() = Screen().use { s ->
        val subject = stateOf("first")
        s.body = {
            val record = subject.value
            dropDown("size", "Size", formats, "pdf", record) { fail("action for $record") }
        }
        s.draw()
        val at = s.hit("size").at.center
        val serial = s.node("size").serial
        s.surface.press(at)
        subject.value = "second"
        s.surface.release(at)
        assertFalse(s.ui.menuOpen)
        s.draw()
        assertFalse(s.surface.perform(serial, Act.PRESS))
        s.click("size")
        s.draw()
        val choice = s.node("size/pdf")
        subject.value = "third"
        assertFalse(s.surface.perform(choice.serial, Act.PRESS))
        assertFalse(s.ui.menuOpen)
    }

    @Test fun nestedHandlersFollowFocusAndHitThenBubbleUnlessTheOwnerWasCleared() = Screen().use { s ->
        val calls = mutableListOf<String>()
        var clear = false
        s.body = {
            inputGroup("outer", onKey = { calls += "outer-${it.name}"; true },
                onWheel = { _, _ -> calls += "outer-wheel"; true }) {
                control("inner", "Row", measure = { ControlSize(80.0, 42.0) }, onPress = {},
                    onKey = { calls += "inner-${it.name}"; if (clear) s.ui.clear(); false },
                    onWheel = { _, dy -> calls += "inner-wheel"; dy < 0.0 }) { text("Row") }
                button("plain", "Action") {}
            }
        }
        s.draw()
        assertTrue(s.surface.perform(s.node("plain").serial, Act.FOCUS))
        s.press("right")
        s.draw()
        assertTrue(s.surface.perform(s.node("inner").serial, Act.FOCUS))
        s.press("left")
        val p = s.hit("inner").at.center
        s.surface.wheel(p, 0.0, 16.0)
        s.surface.wheel(p, 0.0, -16.0)
        assertEquals(listOf("outer-right", "inner-left", "outer-left", "inner-wheel", "outer-wheel", "inner-wheel"), calls)
        calls.clear()
        clear = true
        s.press("right")
        assertEquals(listOf("inner-right"), calls)
        assertTrue(s.surface.targets.isEmpty())
    }

    @Test fun aReopenedFieldDoesNotReceiveThePreviousEditorsCommand() {
        for (replaceInHost in listOf(false, true)) Screen().use { s ->
            val calls = mutableListOf<String>()
            val field = TextField("query", "Query", onSubmit = { fail("new session submitted") })
            fun replace() {
                s.surface.finishText()
                s.surface.focus(field)
                s.draw()
            }
            s.fieldCommand = { _, _ ->
                calls += "host"
                if (replaceInHost) replace()
                false
            }
            s.body = {
                inputGroup("outer", onFieldKey = { _, _ -> calls += "outer"; true }) {
                    inputGroup("inner", onFieldKey = { _, _ ->
                        calls += "inner"
                        if (!replaceInHost) replace()
                        false
                    }) { searchField(field) }
                }
            }
            s.draw()
            s.surface.focus(field)
            s.draw()
            val token = s.editing
            s.press("enter")
            assertNotEquals(token, s.editing)
            assertSame(field, s.surface.editing)
            assertEquals(if (replaceInHost) listOf("host") else listOf("host", "inner"), calls)
        }
    }

    @Test fun keyedEditorKeepsItsNativeSessionAcrossReorderAndEndsBeforeDisposal() = Screen().use { s ->
        val ids = StableKey<String>("doc") { it }
        val events = mutableListOf<String>()
        val query = LocalKey<TextField>("query") {
            assertNotSame(it, s.surface.editing, "release an editor after native detachment")
            events += "release-${it.label}"
        }
        val docs = stateOf(listOf("Report", "Invoice"))
        val fields = mutableMapOf<String, TextField>()
        s.body = {
            for (name in docs.value) keyed(ids, name) {
                val field = remember(query) {
                    TextField("input", name, onEnd = { events += "end-$name" })
                }
                fields[name] = field
                searchField(field)
            }
        }
        s.draw()
        val report = fields.getValue("Report")
        s.surface.focus(report)
        val token = s.editing
        s.surface.changed(token, "week")
        docs.value = listOf("Invoice", "Report")
        s.draw()
        assertSame(report, fields["Report"])
        assertSame(report, s.surface.editing)
        assertEquals("week", report.text)
        assertEquals(token, s.editing)
        assertTrue(events.isEmpty())
        docs.value = listOf("Invoice")
        s.draw()
        assertEquals(listOf("end-Report", "release-Report"), events)
        assertNull(s.surface.editing)
        docs.value = listOf("Report", "Invoice")
        s.draw()
        assertNotSame(report, fields["Report"])
        assertEquals("", fields.getValue("Report").text)
        s.close()
        assertEquals(2, events.count { it == "release-Report" })
        assertEquals(1, events.count { it == "release-Invoice" })
    }

    @Test fun sliderHasOneGestureOneCommitAndNoStaleTarget() {
        for (density in listOf(1.0, 1.25, 2.0)) Screen(density).use { s ->
            val model = stateOf(35.0)
            val subject = stateOf("A")
            val commits = mutableListOf<Double>()
            val updates = mutableListOf<Double>()
            s.body = {
                val current = subject.value
                quality("track", model.value, current, change = {
                    if (subject.value == current) {
                        updates += it
                        model.value = it
                    }
                }, commit = commits::add)
                quality("disabled", 20.0, "B", enabled = false, change = { fail("disabled") })
            }
            s.draw()
            val track = s.node("track")
            val bounds = s.hit("track").at
            val low = Pt(bounds.left - 80.0, bounds.centerY)
            val high = Pt(bounds.right + 80.0, bounds.centerY)
            assertEquals("导出质量", track.info.name)
            assertEquals(ControlRange(0.0, 100.0, 35.0, 5.0, Axis.HORIZONTAL), track.info.range)
            assertTrue(s.node("disabled").info.acts.isEmpty())
            assertFalse(s.surface.perform(s.node("disabled").serial, Act.INCREMENT))
            s.surface.press(bounds.center)
            assertEquals(50.0, model.value)
            s.draw()
            s.surface.move(high)
            assertEquals(100.0, model.value)
            s.press("escape")
            assertEquals(35.0, model.value)
            assertTrue(commits.isEmpty())
            s.surface.release(low)
            s.draw()
            s.surface.press(bounds.center)
            s.surface.move(high)
            s.surface.release(low)
            assertEquals(0.0, model.value)
            assertEquals(listOf(0.0), commits)
            s.draw()
            assertTrue(s.surface.perform(track.serial, Act.FOCUS))
            s.draw()
            assertTrue(s.node("track").info.focused)
            s.press("right")
            s.press("up")
            assertEquals(10.0, model.value)
            s.press("end")
            s.press("left")
            assertEquals(95.0, model.value)
            s.press("home")
            s.draw()
            assertEquals(0.0, model.value)
            assertTrue(s.surface.perform(track.serial, Act.INCREMENT))
            assertTrue(s.surface.perform(track.serial, Act.SET_VALUE, "70"))
            assertTrue(s.surface.perform(track.serial, Act.DECREMENT))
            assertEquals(65.0, model.value)
            assertFalse(s.surface.perform(track.serial, Act.SET_VALUE, "101"))
            assertFalse(s.surface.perform(track.serial, Act.SET_VALUE, "NaN"))
            assertEquals(listOf(0.0, 5.0, 10.0, 100.0, 95.0, 0.0, 5.0, 70.0, 65.0), commits)
            s.draw()
            s.surface.press(bounds.center)
            val count = updates.size
            subject.value = "B"
            s.draw()
            s.surface.move(low)
            s.surface.release(low)
            assertEquals(count, updates.size)
            assertEquals(65.0, commits.last())
            assertFalse(s.surface.perform(track.serial, Act.INCREMENT))
        }
    }

    @Test fun nativeFieldCommandsRunInsideOutAndNeverInterruptComposition() = Screen().use { s ->
        val events = mutableListOf<String>()
        val field = TextField("query", "Query", onSubmit = { fail("unexpected submit") })
        s.body = {
            inputGroup("outer", onFieldKey = { _, key -> events += "outer-${key.name}"; true }) {
                inputGroup("inner", onFieldKey = { f, key ->
                    assertSame(field, f)
                    events += "inner-${key.name}"
                    key.name == "enter"
                }) { searchField(field) }
            }
        }
        s.draw()
        s.surface.focus(field)
        s.draw()
        s.composing = true
        assertFalse(s.surface.key(Key("escape")))
        assertTrue(events.isEmpty())
        s.composing = false
        s.press("enter")
        s.press("escape")
        assertSame(field, s.surface.editing)
        assertEquals(listOf("inner-enter", "inner-escape", "outer-escape"), events)
    }
}
