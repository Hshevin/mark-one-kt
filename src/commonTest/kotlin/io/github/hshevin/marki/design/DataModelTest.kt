package io.github.hshevin.marki.design

import kotlin.test.*

class DataModelTest {
    private data class Item(val id: String, val label: String = id, val parent: String? = null, val rank: Int = 0)
    private val label = DataColumn<Item>("name", "Name", comparator = compareBy { it.label },
        edit = { row, text -> if (text.isBlank()) null else row.copy(label = text) }) { it.label }
    private val columns = listOf(label, DataColumn<Item>("rank", "Rank", comparator = compareBy { it.rank }) {
        it.rank.toString()
    }, DataColumn<Item>("id", "Id") { it.id })
    private val branch = listOf(Item("c", parent = "a"), Item("g", parent = "d"), Item("b"),
        Item("a"), Item("d", parent = "a"), Item("f", parent = "b"))
    private fun tree() = DataModel(branch, columns, Item::id, Item::parent)
    private fun DataModel<Item>.ids() = (0 until count).map(::keyAt)

    @Test fun immutableSnapshotsKeyedSelectionAndAtomicChanges() {
        val source = mutableListOf(Item("a"), Item("b"), Item("c"))
        val model = DataModel(source, columns, Item::id, enabled = { it.id != "b" })
        source.clear()
        assertTrue(model.select("c", "rank"))
        assertFalse(model.select("b"))
        assertFalse(model.select("a", "gone"))
        assertFalse(model.select("missing"))
        model.replace(listOf(Item("c", "New"), Item("a")))
        assertEquals("c", model.selectedKey)
        assertEquals("rank", model.selectedColumn)
        assertEquals(0, model.selectedIndex)
        assertEquals("New", model[0].label)
        assertEquals(2, model.totalCount)
        assertFailsWith<IllegalArgumentException> { model.replace(listOf(Item("same"), Item("same"))) }
        assertEquals(listOf("c", "a"), model.ids())
        assertFalse(model.update(Item("b")))
        model.replace(listOf(Item("a")))
        assertNull(model.selectedKey)
        assertEquals(-1, model.selectedIndex)
        assertEquals(-1, model.indexOf("b"))
        model.replace(emptyList())
        assertEquals(0, model.count)
        assertFailsWith<IndexOutOfBoundsException> { model[0] }
    }

    @Test fun stableSortFilterAndEditsKeepTheKeyNotTheSlot() {
        val changes = mutableListOf<Item>()
        val model = DataModel(listOf(Item("z", rank = 10), Item("b", rank = 2), Item("a", rank = 2)),
            columns, Item::id, onEdit = { changes.add(it) })
        model.select("b")
        model.sortBy(DataSort("rank"))
        assertEquals(listOf("b", "a", "z"), model.ids())
        model.sortBy(DataSort("rank", false))
        assertEquals(listOf("z", "b", "a"), model.ids())
        model.filter { it.rank > 3 }
        assertEquals(listOf("z"), model.ids())
        assertEquals("b", model.selectedKey)
        assertEquals(-1, model.selectedIndex)
        model.update(Item("b", rank = 20))
        assertEquals(0, model.selectedIndex)
        assertTrue(changes.isEmpty())
        model.filter(null)
        model.sortBy(DataSort("name"))
        val original = assertNotNull(model.row("b"))
        val snapshot = model.entry(model.selectedIndex).version
        assertFalse(model.commit("b", label, snapshot, ""))
        assertTrue(model.commit("b", label, snapshot, "A"))
        assertEquals(0, model.selectedIndex)
        assertEquals(listOf("A"), changes.map { it.label })
        assertFalse(model.commit("b", label, snapshot, "late"))
        model.sortBy(null)
        assertEquals(listOf("z", "b", "a"), model.ids())
        model.replace(listOf(original))
        assertFalse(model.commit("b", label, snapshot, "removed and added"))
        assertFailsWith<IllegalArgumentException> { model.sortBy(DataSort("id")) }
        assertFailsWith<IllegalArgumentException> { model.sortBy(DataSort("unknown")) }
        assertEquals(listOf("b"), model.ids())
    }

    @Test fun childrenMayPrecedeParentsAndSortOnlyMovesSiblings() {
        val model = tree()
        assertEquals(listOf("b", "a"), model.ids())
        assertEquals(false, model.expanded("a"))
        assertNull(model.expanded("f"))
        assertFalse(model.setExpanded("f", true))
        assertTrue(model.setExpanded("d", true))
        assertTrue(model.setExpanded("a", true))
        assertFalse(model.setExpanded("a", true))
        assertEquals(listOf("b", "a", "c", "d", "g"), model.ids())
        assertTrue(model.select("g"))
        assertEquals("d", model.parentKey("g"))
        assertEquals(2, model.depthAt(model.selectedIndex))
        model.sortBy(DataSort("name"))
        assertEquals(listOf("a", "c", "d", "g", "b"), model.ids())
        model.sortBy(DataSort("name", false))
        assertEquals(listOf("b", "a", "d", "g", "c"), model.ids())
        model.setExpanded("a", false)
        assertEquals("a", model.selectedKey)
        assertEquals(true, model.expanded("d"))
        model.setExpanded("a", true)
        assertEquals(3, model.indexOf("g"))
        model.expandAll()
        assertEquals(listOf("b", "f", "a", "d", "g", "c"), model.ids())
        model.select("g")
        model.expandAll(false)
        assertEquals(listOf("b", "a"), model.ids())
        assertEquals("a", model.selectedKey)
        model.sortBy(null)
        model.setExpanded("a", true)
        assertEquals(listOf("b", "a", "c", "d"), model.ids())
    }

    @Test fun matchesRevealAncestorsAndRestoreOriginalBranches() {
        val model = tree()
        model.setExpanded("b", true)
        model.select("f")
        model.filter { it.id == "g" }
        assertEquals(listOf("a", "d", "g"), model.ids())
        assertEquals("f", model.selectedKey)
        assertEquals(-1, model.selectedIndex)
        model.setExpanded("d", false)
        assertEquals(listOf("a", "d"), model.ids())
        model.expandAll()
        assertEquals(listOf("a", "d", "g"), model.ids())
        model.expandAll(false)
        assertEquals(listOf("a"), model.ids())
        model.filter(null)
        assertEquals(listOf("b", "f", "a"), model.ids())
        assertEquals(1, model.selectedIndex)
        model.filter { false }
        assertEquals(0, model.count)
        model.filter(null)
        assertEquals(1, model.selectedIndex)
    }

    @Test fun reparentingAndMalformedSnapshotsCannotCorruptAProjection() {
        val model = tree()
        model.expandAll()
        model.select("f")
        model.update(Item("f", parent = "d"))
        assertEquals(listOf("b", "a", "c", "d", "g", "f"), model.ids())
        val original = model.ids()
        assertFailsWith<IllegalArgumentException> { model.update(Item("a", parent = "g")) }
        assertFailsWith<IllegalArgumentException> { model.update(Item("d", parent = "gone")) }
        assertFailsWith<IllegalArgumentException> { model.replace(listOf(Item("a", parent = "a"))) }
        assertFailsWith<IllegalArgumentException> { model.replace(listOf(Item("x", parent = "y"))) }
        assertEquals(original, model.ids())
        assertNull(model.parentKey("a"))
        assertEquals("a", model.parentKey("d"))
        model.replace(branch.reversed())
        assertEquals("f", model.selectedKey)
        assertEquals("b", model.parentKey("f"))
        assertEquals(true, model.expanded("a"))
        model.replace(emptyList())
        model.replace(branch)
        assertEquals(listOf("b", "a"), model.ids())
        assertNull(model.selectedKey)
    }

    @Test fun deepTreesDoNotDependOnTheNativeCallStack() {
        val depth = 12_000
        val model = DataModel(List(depth) { i -> Item(i.toString(), parent = if (i == 0) null else (i - 1).toString()) },
            columns, Item::id, Item::parent)
        model.filter { it.id == (depth - 1).toString() }
        assertEquals(depth, model.count)
        assertEquals(depth - 1, model.depthAt(depth - 1))
        model.select((depth - 1).toString())
        model.expandAll(false)
        assertEquals("0", model.selectedKey)
        assertEquals(1, model.count)
        model.filter(null)
        model.expandAll()
        assertEquals(depth, model.count)
    }

    @Test fun indexedFlatSourceNeedsNoEagerRows() {
        var calls = 0
        val source = IndexedRows(Int.MAX_VALUE, { it.toIntOrNull() ?: -1 }) { calls++; Item(it.toString()) }
        val model = DataModel(source, columns, Item::id)
        assertEquals(Int.MAX_VALUE, model.count)
        assertEquals(0, calls)
        assertEquals("2147483646", model.keyAt(Int.MAX_VALUE - 1))
        assertEquals(1, calls)
        assertFailsWith<IllegalArgumentException> { model.row("-9") }
        assertFailsWith<IndexOutOfBoundsException> { model.keyAt(-1) }
        assertFailsWith<IndexOutOfBoundsException> { model[Int.MAX_VALUE] }
    }

    @Test fun selectionEventsAreKeyedAndOnlyRunAfterTheNewViewIsAvailable() {
        val events = mutableListOf<Pair<String?, Int>>()
        lateinit var data: DataModel<Item>
        data = DataModel(branch, columns, Item::id, Item::parent,
            onSelect = { events.add(it to data.selectedIndex) })
        data.expandAll()
        data.select("g")
        val i = data.selectedIndex
        data.select("g", "rank")
        data.sortBy(DataSort("name"))
        data.filter { it.id == "g" }
        data.filter(null)
        assertEquals("g" to i, events.single())
        data.setExpanded("a", false)
        assertEquals("a" to 0, events.last())
        data.replace(emptyList())
        assertEquals(null to -1, events.last())
        assertEquals(3, events.size)
    }

    @Test fun draftsUseRowRevisionsEvenForFreshObjectsAndChangesBackToAnEqualValue() {
        class Value(val id: String, val name: String)
        val column = DataColumn<Value>("name", "Name", edit = { row, text -> Value(row.id, text) }) { it.name }
        val input = IndexedRows(2, { it.toInt() }) { Value(it.toString(), "Original") }
        val data = DataModel(input, listOf(column), { it.id })
        val draft = data.entry(0).version
        data.update(Value("1", "Unrelated"))
        assertTrue(data.commit("0", column, draft, "Edited"))
        assertEquals("Edited", data[0].name)
        val second = data.entry(0).version
        data.update(Value("0", "Newer"))
        data.update(Value("0", "Edited"))
        assertFalse(data.commit("0", column, second, "Stale"))
        val third = data.entry(0).version
        data.replace(input)
        assertFalse(data.commit("0", column, third, "Old snapshot"))
    }

    @Test fun anUnrelatedCellWriteDoesNotRescanAFilteredSortedTree() {
        var reads = 0
        var parents = 0
        val source = IndexedRows(10_000, { it.toInt() }) { index ->
            reads++
            Item(index.toString(), parent = if (index % 100 == 0) null else (index / 100 * 100).toString())
        }
        val model = DataModel(source, columns, Item::id, parent = { parents++; it.parent })
        model.filter { it.rank < 3 }
        model.sortBy(DataSort("rank"))
        model.select("8005")
        val index = model.selectedIndex
        reads = 0
        parents = 0
        assertTrue(model.update(Item("8005", "Edited", "8000")))
        assertEquals(index, model.selectedIndex)
        assertEquals("Edited", model[index].label)
        assertTrue(reads <= 3, "An unrelated edit read $reads rows")
        assertEquals(2, parents)
        assertTrue(model.update(Item("8005", "Edited", "8000", 5)))
        assertEquals(-1, model.selectedIndex)
        assertEquals(9_999, model.count)
    }

    @Test fun malformedKeysAndColumnsAreRejected() {
        assertFailsWith<IllegalArgumentException> { DataModel(listOf(Item(" ")), columns, Item::id) }
        assertFailsWith<IllegalArgumentException> { DataModel(branch, listOf(label, label), Item::id) }
        assertFailsWith<IllegalArgumentException> { DataModel(branch, emptyList(), Item::id) }
        assertFailsWith<IllegalArgumentException> { DataColumn<Item>("", "Name") { it.id } }
        assertFailsWith<IllegalArgumentException> { DataColumn<Item>("x", "Name", width = Double.NaN) { it.id } }
        assertFailsWith<IllegalArgumentException> { DataColumn<Item>("x", "Name", weight = -1.0) { it.id } }
        val broken = DataModel(IndexedRows(2, { 0 }) { Item("x") }, columns, Item::id)
        assertFailsWith<IllegalArgumentException> { broken.keyAt(1) }
    }
}
