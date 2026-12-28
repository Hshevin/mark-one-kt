package io.github.hshevin.marki.design

/**
 * A random-access snapshot. [indexOf] is the inverse of the model's stable key, or -1.
 * Keep the snapshot immutable until replaced. A flat unsorted view reads rows on demand.
 */
class IndexedRows<T : Any>(
    val count: Int, val indexOf: (String) -> Int, val row: (Int) -> T,
) {
    init { require(count >= 0) }
}

private fun <T : Any> indexed(rows: List<T>, key: (T) -> String): IndexedRows<T> {
    val copy = rows.toList()
    val positions = HashMap<String, Int>(copy.size)
    copy.forEachIndexed { i, row ->
        val id = key(row)
        require(id.isNotBlank() && positions.put(id, i) == null) { "Missing or duplicate row key '$id'" }
    }
    return IndexedRows(copy.size, { positions[it] ?: -1 }, copy::get)
}

/**
 * [width] is the minimum logical width. [weight] divides any surplus. A comparator makes the
 * heading sortable. Supply [edit] to parse a single-line draft into a new row, or null to reject.
 */
class DataColumn<T : Any>(
    val id: String, val title: String, val width: Double = 160.0, val weight: Double = 1.0,
    val comparator: Comparator<T>? = null, val edit: ((T, String) -> T?)? = null,
    val editable: (T) -> Boolean = { true }, val text: (T) -> String,
) {
    init {
        require(id.isNotBlank() && title.isNotBlank())
        require(width.isFinite() && width > 0 && weight.isFinite() && weight >= 0)
    }
}

data class DataSort(val column: String, val ascending: Boolean = true)

/**
 * Retain on the UI thread, outside the declaration. Keys are global within a snapshot.
 * [parent] returns the parent key or null for a root. Sort is stable among siblings. A filter
 * includes matching paths, leaving the unfiltered expansion state intact. [onEdit] receives
 * accepted native edits only. [onSelect] runs when the selected key changes, including removal.
 * [rowName] supplies a stable reader label even when column zero is
 * scrolled away. External writes use [update] or [replace], then invalidate the host.
 */
class DataModel<T : Any>(
    rows: IndexedRows<T>, columns: List<DataColumn<T>>, private val key: (T) -> String,
    private val parent: ((T) -> String?)? = null, val enabled: (T) -> Boolean = { true },
    val rowName: ((T) -> String)? = null, private val onSelect: (String?) -> Unit = {},
    private val onEdit: (T) -> Unit = {},
) {
    constructor(
        rows: List<T>, columns: List<DataColumn<T>>, key: (T) -> String,
        parent: ((T) -> String?)? = null, enabled: (T) -> Boolean = { true },
        rowName: ((T) -> String)? = null, onSelect: (String?) -> Unit = {}, onEdit: (T) -> Unit = {},
    ) : this(indexed(rows, key), columns, key, parent, enabled, rowName, onSelect, onEdit)

    val columns = columns.toList()
    private val columnIds = columns.indices.associateBy { columns[it].id }

    init {
        require(columns.isNotEmpty() && columnIds.size == columns.size) { "Missing or duplicate data columns" }
        require(columns.sumOf { it.width }.isFinite() && columns.sumOf { it.weight }.isFinite())
    }

    // Indexed sources may construct a fresh object per read. Compare row revisions rather
    // than object identity or user-defined equality when a native draft is submitted.
    private class Update<T>(val value: T, val version: Long)
    private var serial = 0L
    private var snapshot = 0L
    private var source = rows
    private val updates = mutableMapOf<Int, Update<T>>()
    private val open = mutableSetOf<String>()
    private val closedMatches = mutableSetOf<String>()
    private var predicate: ((T) -> Boolean)? = null
    var sort: DataSort? = null
        private set

    private var view = build(source, predicate, sort)
    val totalCount get() = source.count
    val count get() = view?.count ?: totalCount
    var selectedKey: String? = null
        private set
    var selectedColumn: String = columns.first().id
        private set
    private var selectedSource = -1
    val selectedIndex get() = if (selectedSource < 0) -1 else view?.position(selectedSource) ?: selectedSource

    // Used by each independent viewport to follow a selection once, without fighting the wheel.
    internal var reveal = 0L
        private set
    internal var reordered = 0L
        private set
    internal val subject = "data-${++nextModel}"

    init { project() }

    private companion object { var nextModel = 0L }

    private fun value(index: Int): T = updates[index]?.value ?: source.row(index)
    private fun version(index: Int) = updates[index]?.version ?: snapshot

    private fun keyFor(index: Int, row: T = value(index)): String {
        val id = key(row)
        require(id.isNotBlank() && source.indexOf(id) == index) { "Invalid row key '$id' at $index" }
        return id
    }

    private fun find(id: String, rows: IndexedRows<T> = source): Int {
        val index = rows.indexOf(id)
        if (index == -1) return -1
        require(index in 0 until rows.count && id.isNotBlank() && key(rows.row(index)) == id) {
            "Invalid source index $index for '$id'"
        }
        return index
    }

    private fun sourceAt(index: Int): Int {
        if (index !in 0 until count) throw IndexOutOfBoundsException("Row $index of $count")
        return view?.sourceAt(index) ?: index
    }

    internal class Entry<T>(
        val key: String, val value: T, val depth: Int, val expanded: Boolean?, val version: Long,
    )

    internal fun entry(index: Int): Entry<T> {
        val sourceIndex = sourceAt(index)
        val row = value(sourceIndex)
        val id = keyFor(sourceIndex, row)
        val expanded = if (view?.hasChildren(sourceIndex) == true) isOpen(id) else null
        return Entry(id, row, view?.depth(sourceIndex) ?: 0, expanded, version(sourceIndex))
    }

    fun keyAt(index: Int): String = keyFor(sourceAt(index))
    operator fun get(index: Int): T = value(sourceAt(index))
    fun row(key: String): T? = find(key).takeIf { it >= 0 }?.let(::value)

    /** Projected index, or -1 if missing, collapsed or filtered out. */
    fun indexOf(key: String): Int {
        val index = find(key)
        return if (index < 0) -1 else view?.position(index) ?: index
    }

    fun depthAt(index: Int): Int {
        val sourceIndex = sourceAt(index)
        return view?.depth(sourceIndex) ?: 0
    }

    fun parentKey(key: String): String? {
        val index = find(key)
        return if (index < 0) null else view?.parent(index)?.takeIf { it >= 0 }?.let { keyFor(it) }
    }

    internal fun columnIndex(id: String) = columnIds.getValue(id)

    /** Null clears the selection. Only enabled rows in the current projection can be selected. */
    fun select(key: String?, column: String = selectedColumn): Boolean {
        if (column !in columnIds) return false
        val index = key?.let { find(it) } ?: -1
        if (key != null && (index < 0 || view?.position(index) == -1 || !enabled(value(index)))) return false
        val changed = selectedKey != key
        selectedKey = key
        selectedSource = index
        selectedColumn = column
        reveal++
        if (changed) onSelect(key)
        return true
    }

    private fun build(
        rows: IndexedRows<T>, filter: ((T) -> Boolean)?, order: DataSort?, reset: Boolean = false,
    ): RowIndex? {
        if (parent == null && filter == null && order == null) return null
        fun read(i: Int) = if (reset) rows.row(i) else value(i)
        val parentAt: ((Int) -> Int)? = parent?.let { resolve ->
            { i ->
                val p = resolve(read(i))
                if (p == null) -1 else find(p, rows).also { require(it >= 0) { "Missing parent '$p'" } }
            }
        }
        val matches: ((Int) -> Boolean)? = filter?.let { include -> { i -> include(read(i)) } }
        val compare = order?.let {
            val sort = requireNotNull(columns[columnIndex(it.column)].comparator)
            val direction = if (it.ascending) sort else sort.reversed()
            // Materialize sort keys once, never ask an indexed provider for every comparison.
            val values = List(rows.count, ::read)
            Comparator<Int> { a, b -> direction.compare(values[a], values[b]) }
        }
        return RowIndex(rows.count, parentAt, matches, compare)
    }

    private fun project() {
        view?.expand { i -> isOpen(keyFor(i)) }
    }

    /** Replace the complete snapshot. Missing keys retire both selection and expansion. */
    fun replace(rows: List<T>) = replace(indexed(rows, key))

    fun replace(rows: IndexedRows<T>) {
        val next = build(rows, predicate, sort, reset = true)
        val selected = selectedKey?.let { find(it, rows) } ?: -1
        val retire = selectedKey != null && (selected < 0 || !enabled(rows.row(selected)))
        val removed = (open + closedMatches).filter { find(it, rows) < 0 }.toSet()
        source = rows
        view = next
        updates.clear()
        snapshot = ++serial
        open.removeAll(removed)
        closedMatches.removeAll(removed)
        selectedSource = selected
        project()
        if (retire) select(null)
    }

    /** Replace one value by key. Reapply the active sort and filter, including a changed parent. */
    fun update(row: T): Boolean {
        val id = key(row)
        val index = find(id)
        if (index < 0) return false
        val before = value(index)
        val comparator = sort?.let { columns[columnIndex(it.column)].comparator }
        val reindex = parent?.invoke(before) != parent?.invoke(row) ||
            predicate?.invoke(before) != predicate?.invoke(row) ||
            comparator != null && comparator.compare(before, row) != 0
        val previous = updates.put(index, Update(row, ++serial))
        // A value outside the active sort/filter/parent relationship needs no tree walk.
        if (reindex) {
            try {
                view = build(source, predicate, sort)
            } catch (failure: Throwable) {
                if (previous == null) updates.remove(index) else updates[index] = previous
                throw failure
            }
            project()
        }
        if (selectedKey == id && !enabled(row)) select(null)
        return true
    }

    /** Use null to restore source order. */
    fun sortBy(order: DataSort?) {
        require(order == null || columnIds[order.column]?.let { columns[it].comparator } != null) {
            "Unknown or unsortable column '${order?.column}'"
        }
        if (sort == order) return
        view = build(source, predicate, order)
        sort = order
        project()
        reordered++
    }

    /** Hidden selections retain their key. Use null to clear the filter. */
    fun filter(include: ((T) -> Boolean)?) {
        view = build(source, include, sort)
        predicate = include
        closedMatches.clear()
        project()
        reordered++
    }

    private fun isOpen(key: String) = if (predicate == null) key in open else key !in closedMatches

    /** Null denotes a leaf or missing key. */
    fun expanded(key: String): Boolean? {
        val index = find(key)
        return if (index < 0 || view?.hasChildren(index) != true) null else isOpen(key)
    }

    fun setExpanded(key: String, expanded: Boolean): Boolean {
        val old = expanded(key) ?: return false
        if (expanded == old) return false
        val selectedWasVisible = selectedIndex >= 0
        if (predicate == null) {
            if (expanded) open.add(key) else open.remove(key)
        } else {
            if (expanded) closedMatches.remove(key) else closedMatches.add(key)
        }
        project()
        if (!expanded && selectedWasVisible && selectedIndex < 0 && !select(key)) select(null)
        return true
    }

    /** Open or close all branches in a single projection pass. */
    fun expandAll(expanded: Boolean = true) {
        val index = view ?: return
        if (parent == null) return
        val selectedWasVisible = selectedIndex >= 0
        val changes = if (predicate == null) open else closedMatches
        changes.clear()
        if (expanded == (predicate == null)) {
            for (i in 0 until totalCount) if (index.hasChildren(i)) changes.add(keyFor(i))
        }
        project()
        if (!expanded && selectedWasVisible) {
            var selected = selectedKey
            while (selected != null && indexOf(selected) < 0) selected = parentKey(selected)
            if (!select(selected)) select(null)
        }
    }

    internal fun commit(id: String, column: DataColumn<T>, expected: Long, text: String): Boolean {
        val index = find(id)
        if (index < 0 || version(index) != expected || view?.position(index) == -1) return false
        val current = value(index)
        if (!enabled(current) || !column.editable(current)) return false
        val next = column.edit?.invoke(current, text) ?: return false
        if (key(next) != id || version(index) != expected || !update(next)) return false
        onEdit(next)
        return true
    }
}
