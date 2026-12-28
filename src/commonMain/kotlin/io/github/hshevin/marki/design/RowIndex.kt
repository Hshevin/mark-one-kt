package io.github.hshevin.marki.design

/**
 * Source indices never change meaning within a snapshot. Resolve sorting, filtering and
 * ancestry here, outside layout. Flat rows in source order need no projection at all.
 */
internal class RowIndex(
    size: Int, parent: ((Int) -> Int)?, matches: ((Int) -> Boolean)?, compare: Comparator<Int>?,
) {
    private val parents = parent?.let { IntArray(size, it) }
    private val depths = if (parent == null) null else IntArray(size)
    private val children = mutableMapOf<Int, MutableList<Int>>()
    private val order = IntArray(size)
    private val positions = IntArray(size) { -1 }

    var count = 0
        private set

    init {
        if (parents != null) {
            for (i in parents.indices) children.getOrPut(parents[i]) { mutableListOf() }.add(i)
            // Breadth-first traversal works with children preceding their parents and very
            // deep trees. Unvisited nodes belong to a cycle or depend on one.
            var end = 0
            for (root in children[-1].orEmpty()) order[end++] = root
            var next = 0
            val levels = checkNotNull(depths)
            while (next < end) {
                val index = order[next++]
                for (child in children[index].orEmpty()) {
                    levels[child] = levels[index] + 1
                    order[end++] = child
                }
            }
            require(end == size) { "Cyclic data rows" }
            if (matches != null) {
                val accepted = BooleanArray(size, matches)
                for (i in order.lastIndex downTo 0) {
                    val index = order[i]
                    if (accepted[index] && parents[index] >= 0) accepted[parents[index]] = true
                }
                for (group in children.values) group.removeAll { !accepted[it] }
            }
            if (compare != null) for (group in children.values) group.sortWith(compare)
        } else if (compare == null) {
            for (i in 0 until size) if (matches?.invoke(i) != false) append(i)
        } else {
            val flat = (0 until size).filterTo(mutableListOf()) { matches?.invoke(it) != false }
            flat.sortWith(compare)
            for (index in flat) append(index)
        }
    }

    private fun append(index: Int) {
        positions[index] = count
        order[count++] = index
    }

    /** Reuse the already sorted sibling lists when a branch is toggled. */
    fun expand(open: (Int) -> Boolean) {
        if (parents == null) return
        for (i in 0 until count) positions[order[i]] = -1
        count = 0
        val stack = ArrayDeque<Iterator<Int>>()
        stack.addLast(children[-1].orEmpty().iterator())
        while (stack.isNotEmpty()) {
            val group = stack.last()
            if (!group.hasNext()) {
                stack.removeLast()
                continue
            }
            val index = group.next()
            append(index)
            val below = children[index]
            if (!below.isNullOrEmpty() && open(index)) stack.addLast(below.iterator())
        }
    }

    fun sourceAt(index: Int): Int {
        if (index !in 0 until count) throw IndexOutOfBoundsException("Row $index of $count")
        return order[index]
    }

    fun position(source: Int) = positions[source]
    fun depth(source: Int) = depths?.get(source) ?: 0
    fun hasChildren(source: Int) = !children[source].isNullOrEmpty()
    fun parent(source: Int) = parents?.get(source) ?: -1
}
