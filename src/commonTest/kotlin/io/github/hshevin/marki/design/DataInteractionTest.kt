package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class DataInteractionTest {
    private data class Record(val id: String, val name: String = id, val parent: String? = null)
    private val columns = listOf(
        DataColumn<Record>("name", "姓名", width = 150.0, comparator = compareBy { it.name },
            edit = { row, text -> if (text.isBlank()) null else row.copy(name = text) },
            editable = { it.id != "locked" }) { it.name },
        DataColumn<Record>("id", "编号", width = 130.0, comparator = compareBy { it.id }) { it.id },
        DataColumn<Record>("status", "状态", width = 120.0) { "Active" },
    )
    private val initial = listOf(Record("a", "Beta"), Record("off"), Record("b", "Alpha"), Record("locked")) +
        List(50) { Record("more$it") }
    private val edits = mutableListOf<Record>()
    private val opened = mutableListOf<String>()
    private fun records() = DataModel(initial, columns, Record::id, enabled = { it.id != "off" },
        onEdit = { edits += it })
    private var model = records()
    private val canvas = MeasuredCanvas()
    private var starts = 0
    private var token = 0
    private var style: FieldStyle? = null
    private var editBox: Rect? = null
    private var finalText: String? = null
    private val peer = object : WindowPeer {
        override val layoutCanvas = canvas
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            starts++
            this@DataInteractionTest.token = token
            place(box, style)
            return true
        }
        override fun place(box: Rect, style: FieldStyle) {
            editBox = box
            this@DataInteractionTest.style = style
        }
        override fun endEdit(): String? = finalText.also { finalText = null }
        override fun redraw() {}
        override fun copy(text: String) = false
        override fun paste(): String? = null
        override fun chooseFile(title: String): String? = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() {}
    }
    private var density = Density.COMFORTABLE
    private var subject = "library"
    private val design = DesignSystem { Theme(it).withDensity(density) }
    private val size = Size(height = 214.0)
    private var body: Ui.() -> Unit = { table("people", "联系人", model, size) { opened += it.id } }
    private val window = Window(design.options("test.data", "Data"), peer) { window ->
        val page = design.content(window) { body() }
        object : WindowContent by page {
            override fun paint(scene: Scene, bounds: Rect) {
                scene.scope(subject) { page.paint(scene, bounds) }
            }
        }
    }
    private val surface get() = window.surface
    private fun draw(width: Double = 540.0, dark: Boolean = false) {
        surface.enableSemantics()
        window.paint(canvas, Rect(0.0, 0.0, width, 480.0), if (dark) 2.0 else 1.0, dark)
        val nodes = surface.semantics.nodes
        assertEquals(nodes.size, nodes.distinctBy { it.info.id }.size)
        assertTrue(nodes.all { it.info.name.isNotBlank() })
    }
    private fun key(name: String, shift: Boolean = false) =
        assertTrue(surface.key(Key(name, shift = shift)), name)
    private fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }
    private fun click(id: String) {
        val point = surface.targets.single { it.id == id }.at.center
        assertEquals(id, surface.targets.hitAt(point)?.id)
        surface.press(point)
        surface.release(point)
    }
    private fun begin(id: String = "a") {
        click("people.row.$id.cell.name")
        draw()
        key("f2")
        draw()
        assertNotNull(surface.editing)
    }

    @AfterTest fun close() = window.closed()

    @Test fun pointerReaderAndKeyboardUseStableKeysAndRejectRetiredSubjects() {
        draw()
        val first = node("people.row.a")
        val second = node("people.row.b")
        assertEquals(Role.LIST, node("people").info.role)
        assertEquals(Role.ITEM, first.info.role)
        assertEquals(first.serial, node("people.row.a.cell.name").parent)
        val disabled = node("people.row.off")
        assertTrue(disabled.info.acts.isEmpty())
        assertFalse(surface.perform(disabled.serial, Act.PRESS))
        assertFalse(surface.targets.any { it.id.startsWith("people.row.off.") })
        val point = node("people.row.a.cell.name").info.at.center
        surface.press(point)
        model.replace(initial.reversed())
        window.invalidate()
        surface.release(point)
        assertNull(model.selectedKey)
        assertFalse(surface.perform(first.serial, Act.PRESS))
        assertFalse(surface.perform(second.serial, Act.PRESS))
        model.replace(initial)
        draw()
        val a = node("people.row.a")
        assertTrue(surface.perform(a.serial, Act.PRESS))
        assertEquals("a", model.selectedKey)
        draw()
        click("people.header.name")
        draw()
        assertEquals(DataSort("name"), model.sort)
        assertEquals(1, model.selectedIndex)
        assertEquals(a.serial, node("people.row.a").serial)
        assertTrue(node("people.row.a").info.selected)
        assertTrue(node("people.header.name").info.name.contains("已升序"))
        click("people.header.name")
        draw()
        assertEquals(DataSort("name", false), model.sort)
        assertEquals("a", model.selectedKey)
        assertTrue(node("people.row.a").info.selected)
        click("people.header.name")
        draw()
        assertNull(model.sort)
        val stable = node("people.row.a")
        surface.press(point)
        model = records()
        window.invalidate()
        surface.release(point)
        draw()
        assertNull(model.selectedKey)
        assertFalse(surface.perform(stable.serial, Act.PRESS))
        assertNotEquals(stable.serial, node("people.row.a").serial)
    }

    @Test fun arrowsPageAndColumnNavigationRevealBothAxesAndKeepFocusOnTheCurrentCell() {
        draw(235.0)
        key("home")
        assertEquals("a", model.selectedKey)
        key("down")
        assertEquals("b", model.selectedKey)
        key("right")
        key("right")
        draw(235.0)
        assertEquals("status", model.selectedColumn)
        val cell = node("people.row.b.cell.status")
        assertTrue(cell.info.focused)
        assertEquals(120.0, cell.info.at.w)
        assertTrue(node("people.horizontal").info.range!!.current > 0)
        key("pageDown")
        assertEquals(6, model.selectedIndex)
        key("end")
        draw(235.0)
        assertEquals("more49", model.selectedKey)
        assertTrue(node("people.row.more49.cell.status").info.focused)
        assertTrue(node("people.row.more49").info.selected)
        key("up")
        key("pageUp")
        assertEquals(model.count - 6, model.selectedIndex)
        key("home")
        key("left")
        key("left")
        draw(235.0)
        assertEquals("name", model.selectedColumn)
        assertEquals(0.0, node("people.horizontal").info.range!!.current)
        assertFalse(surface.key(Key("up", command = true)))
        assertFalse(surface.key(Key("down", shift = true)))
        key("space")
        assertNull(surface.editing)
        key("right")
        key("enter")
        assertEquals(listOf("a"), opened)
    }

    @Test fun nativeEditorIsOneDraftUntilEnterAndRemainsBoundAcrossLayoutAndTheme() {
        draw()
        begin()
        val original = assertNotNull(surface.editing)
        assertTrue(style!!.selectAll)
        assertEquals("Beta", original.text)
        assertEquals("people.row.a.cell.name.editor", original.id)
        assertTrue(node(original.id).info.nativeEditor)
        assertEquals("姓名，Beta", node(original.id).info.name)
        val initialBox = editBox
        surface.changed(token, "草稿")
        assertEquals("Beta", model.row("a")!!.name)
        assertFalse(surface.key(Key("enter"), composing = true))
        draw(440.0, dark = true)
        assertSame(original, surface.editing)
        assertTrue(style!!.dark)
        assertNotEquals(initialBox, editBox)
        assertEquals(1, starts)
        finalText = "姓名\r\n终稿"
        key("enter")
        assertNull(surface.editing)
        assertEquals("姓名 终稿", model.row("a")!!.name)
        assertEquals(listOf("姓名 终稿"), edits.map { it.name })
        surface.changed(token, "late")
        assertEquals(1, edits.size)
        draw()
        key("enter")
        surface.changed(token, "cancelled")
        key("escape")
        assertNull(surface.editing)
        assertEquals(1, edits.size)
        assertEquals("姓名 终稿", model.row("a")!!.name)
        draw()
        key("f2")
        surface.changed(token, "  ")
        key("enter")
        assertEquals(1, edits.size)
        draw()
        click("people.row.locked.cell.name")
        key("f2")
        assertNull(surface.editing)
    }

    @Test fun aDraftNeverOverwritesAnUpdateOrSurvivesRemovalFilteringOrScrollingAway() {
        draw()
        begin()
        surface.changed(token, "early")
        model.update(Record("a", "Concurrent"))
        window.invalidate()
        key("enter")
        assertTrue(edits.isEmpty())
        assertEquals("Concurrent", model.row("a")!!.name)
        draw()
        key("f2")
        surface.changed(token, "filtered")
        model.filter { it.id != "a" }
        draw()
        assertNull(surface.editing)
        assertEquals("a", model.selectedKey)
        assertEquals(-1, model.selectedIndex)
        model.filter(null)
        draw()
        key("f2")
        surface.changed(token, "off screen")
        surface.wheel(Pt(120.0, 100.0), 0.0, 420.0)
        draw()
        assertNull(surface.editing)
        assertTrue(edits.isEmpty())
        key("home")
        key("f2")
        surface.changed(token, "stale")
        model.replace(initial.drop(1))
        model.replace(initial)
        draw()
        assertNull(surface.editing)
        assertNull(model.selectedKey)
        assertEquals("Beta", model.row("a")!!.name)
        assertTrue(edits.isEmpty())
    }

    @Test fun f6TabAndModalActionsReachHeadersAndStartRealFieldFocusOnlyOnActivation() {
        body = {
            table("people", "联系人", model, size)
            menuButton("menu", "选项") { listOf(MenuEntry("go", "转到") {}) }
        }
        draw()
        key("f6")
        draw()
        assertTrue(node("people.header.name").info.focused)
        key("space")
        assertEquals(DataSort("name"), model.sort)
        key("tab")
        draw()
        assertTrue(node("people.header.id").info.focused)
        key("tab")
        draw()
        assertTrue(node("people.row.b").info.focused)
        assertNull(model.selectedKey)
        key("tab")
        key("space")
        draw()
        assertEquals("b", model.selectedKey)
        assertNull(surface.editing)
        key("enter")
        draw()
        assertNotNull(surface.editing)
        surface.changed(token, "pending")
        click("menu")
        draw()
        assertNull(surface.editing)
        assertTrue(edits.isEmpty())
        assertTrue(surface.semantics.nodes.none { it.info.id == "people" })
        key("down")
        assertEquals("b", model.selectedKey)
        key("escape")
        draw()
        assertTrue(node("people.row.b").info.selected)
    }

    @Test fun treeArrowDisclosureAndReaderActionsPublishExpandedStateAndDepth() {
        model = DataModel(listOf(Record("a", "First"), Record("b", "Second"),
            Record("child", parent = "a"), Record("deep", parent = "child")), columns, Record::id, Record::parent)
        body = { tree("people", "联系人", model, size) }
        draw()
        val toggle = node("people.row.a.toggle")
        assertEquals("展开 First", toggle.info.name)
        assertEquals(2, node("people").info.count)
        assertTrue(surface.perform(toggle.serial, Act.PRESS))
        draw()
        assertEquals("收起 First", node("people.row.a.toggle").info.name)
        assertEquals(3, node("people").info.count)
        assertEquals("child，第 2 级，已收起", node("people.row.child").info.name)
        click("people.row.a.cell.name")
        key("right")
        assertEquals("child", model.selectedKey)
        key("right")
        key("right")
        draw()
        assertEquals("deep", model.selectedKey)
        assertEquals("deep，第 3 级", node("people.row.deep").info.name)
        key("left")
        assertEquals("child", model.selectedKey)
        key("left")
        assertEquals(false, model.expanded("child"))
        key("space")
        assertEquals(true, model.expanded("child"))
        key("right", shift = true)
        assertEquals("id", model.selectedColumn)
        draw()
        click("people.row.a.toggle")
        draw()
        assertEquals("a", model.selectedKey)
        assertEquals(false, model.expanded("a"))
        assertTrue(surface.semantics.nodes.none { it.info.id == "people.row.child" })
    }

    @Test fun multipleCollectionsShareAWindowWithoutStealingKeysOrWheelEvents() {
        var chosen = 0
        val other = records()
        body = {
            list("list", "Simple", 2, chosen, Size(height = 84.0)) { i -> ListRow("simple$i", "Item $i") { chosen = i } }
            table("people", "联系人", model, Size(height = 170.0))
            tree("other", "其他", other, Size(height = 170.0))
        }
        draw()
        assertFalse(surface.key(Key("down")))
        click("simple0")
        key("down")
        assertEquals(1, chosen)
        click("people.row.a.cell.name")
        key("down")
        assertEquals("b", model.selectedKey)
        draw()
        val area = node("other").info.at
        surface.wheel(area.center, 0.0, 180.0)
        draw()
        assertEquals(0.0, node("people.vertical").info.range!!.current)
        assertEquals(180.0, node("other.vertical").info.range!!.current)
        key("end")
        assertEquals("more49", other.selectedKey)
        assertEquals("b", model.selectedKey)
    }

    @Test fun manualScrollSurvivesUnrelatedUpdatesAndResizingKeepsTheDraft() {
        model.select("a")
        draw()
        surface.wheel(Pt(45.0, 80.0), 0.0, 980.0)
        draw()
        assertEquals(980.0, node("people.vertical").info.range!!.current)
        model.update(Record("more0", "Updated"))
        draw()
        assertEquals(980.0, node("people.vertical").info.range!!.current)
        model.select("more24")
        draw()
        key("f2")
        draw()
        val field = assertNotNull(surface.editing)
        surface.changed(token, "Changed")
        density = Density.COMPACT
        draw(230.0, dark = true)
        assertSame(field, surface.editing)
        assertEquals(1, starts)
        assertEquals(1, surface.semantics.nodes.count { it.info.nativeEditor })
        assertEquals("Changed", field.text)
        key("enter")
        assertEquals("Changed", model.row("more24")!!.name)
    }

    @Test fun fieldAndItsReaderLabelFollowTheSameRecordAcrossAnExternalSort() {
        model = DataModel(initial, columns, Record::id, rowName = { "Contact ${it.name}" })
        draw()
        begin()
        val field = assertNotNull(surface.editing)
        val before = assertNotNull(editBox)
        surface.changed(token, "Sorted")
        model.sortBy(DataSort("name"))
        draw()
        assertSame(field, surface.editing)
        assertEquals("姓名，Contact Beta", node(field.id).info.name)
        assertEquals(before.y + design.theme(false).sizes.row, editBox!!.y)
        key("enter")
        assertEquals("Sorted", model.row("a")!!.name)
        assertEquals("Alpha", model.row("b")!!.name)
    }

    @Test fun aScrollbarPressTargetsThatControlEvenWhenAnotherGridWasActive() {
        val other = records()
        body = {
            table("people", "联系人", model, size)
            table("other", "其他", other, size)
        }
        draw()
        click("people.row.a.cell.name")
        draw()
        val at = node("other.vertical").info.at.center
        surface.press(at)
        surface.release(at)
        draw()
        assertTrue(node("other.vertical").info.range!!.current > 0)
        key("end")
        assertEquals("more49", other.selectedKey)
        assertEquals("a", model.selectedKey)
    }

    @Test fun readerFocusAndDraftCannotCrossScopeOrAChangedSelection() {
        draw()
        begin()
        surface.changed(token, "Cancelled by selection")
        model.select("b")
        window.invalidate()
        key("enter")
        assertNull(surface.editing)
        assertTrue(edits.isEmpty())
        draw()
        val before = node("people.row.b")
        key("f2")
        surface.changed(token, "Cancelled by scope")
        subject = "other"
        window.invalidate()
        draw()
        assertNull(surface.editing)
        assertFalse(surface.perform(before.serial, Act.PRESS))
        assertTrue(edits.isEmpty())
        key("f2")
        surface.changed(token, "Do not commit on close")
        surface.blur()
        assertTrue(edits.isEmpty())
        assertTrue(window.mayClose(CloseReason.WINDOW))
        assertNull(surface.editing)
        assertTrue(edits.isEmpty())
    }

    @Test fun callbackRemovingTheNewSelectionCannotOpenAnEditorOrActivateItsReplacement() {
        model = DataModel(initial, columns, Record::id, onSelect = { key ->
            if (key == "a") model.replace(initial.drop(1))
        })
        draw()
        val cell = node("people.row.a.cell.name")
        assertTrue(surface.perform(cell.serial, Act.FOCUS))
        key("enter")
        draw()
        assertNull(surface.editing)
        assertNull(model.selectedKey)
        assertTrue(opened.isEmpty())
        assertFalse(surface.perform(cell.serial, Act.PRESS))
    }

    @Test fun headerSortingDoesNotPullAnOffscreenSelectedColumnBackIntoView() {
        draw(200.0)
        key("home")
        surface.wheel(Pt(120.0, 65.0), 180.0, 0.0)
        draw(200.0)
        assertEquals(180.0, node("people.horizontal").info.range!!.current)
        click("people.header.id")
        draw(200.0)
        assertEquals(DataSort("id"), model.sort)
        assertEquals(180.0, node("people.horizontal").info.range!!.current)
    }

    @Test fun disabledChildrenAreSkippedWithoutCrossingIntoAnotherBranch() {
        model = DataModel(listOf(Record("p"), Record("off", parent = "p"),
            Record("child", parent = "off"), Record("q")), columns, Record::id, Record::parent,
            enabled = { it.id != "off" })
        model.setExpanded("p", true)
        model.select("p")
        body = { tree("people", "Contacts", model, size) }
        draw()
        key("right")
        assertEquals("p", model.selectedKey)
        model.setExpanded("off", true)
        draw()
        key("right")
        assertEquals("child", model.selectedKey)
        key("left")
        assertEquals("p", model.selectedKey)
        draw()
        assertTrue(node("people.row.off.toggle").info.acts.isEmpty())
    }

    @Test fun readerNameRemainsStableWhenScrollingHorizontallyAndForAdjacentRows() {
        model = DataModel(initial, columns, Record::id, rowName = { "Contact ${it.name}" })
        draw(200.0)
        val serial = node("people.row.a").serial
        val neighbor = surface.semantics.nodes.single { it.info.offscreen }
        assertEquals("Contact more0", neighbor.info.name)
        surface.wheel(Pt(60.0, 90.0), 175.0, 0.0)
        draw(200.0)
        assertEquals(serial, node("people.row.a").serial)
        assertEquals("Contact Beta", node("people.row.a").info.name)
        assertTrue(surface.semantics.nodes.none { it.info.id == "people.row.a.cell.name" })
        assertTrue(surface.perform(neighbor.serial, Act.REVEAL))
        draw(200.0)
        assertEquals("Contact more0", node("people.row.more0").info.name)
        assertFalse(node("people.row.more0").info.offscreen)
    }

    @Test fun separatorsInKeysAndColumnsCannotAliasOtherGeneratedIds() {
        val labels = listOf("x", "x.y", "x%2Ey", "x.row.y", "x.cell.id", "x.toggle")
        val fields = labels.map { name -> DataColumn<String>(name, name, width = 55.0) { it } }
        val rows = DataModel(labels, fields, { it })
        body = { table("test", "Test", rows, Size(height = 380.0)) }
        draw()
        val cells = surface.semantics.nodes.filter { it.info.role == Role.BUTTON }
        assertEquals(labels.size * labels.size, cells.size)
        for (cell in cells) {
            assertTrue(surface.perform(cell.serial, Act.PRESS))
            assertEquals(cell.info.name, "${rows.selectedColumn}，${rows.selectedKey}")
        }
    }
}
