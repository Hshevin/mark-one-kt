package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** Cheap identity metadata, even for rows outside the materialized window.
 * Use the same local ID, subject and enabled state as the primary [Ui.collectionItem]. */
data class CollectionTarget(val id: String, val subject: String? = null, val enabled: Boolean = true) {
    init { require(id.isNotBlank()) }
}

/** Row-major, zero-based navigation. [rowHeight] excludes [rowGap]. For unequal rows
 * [rowBounds] supplies their actual y and height relative to the collection instead.
 * With columns = 1, equal top coordinates in [rowBounds] form a visual line of
 * variable-width cells. Supply one rectangle per item, sorted by top then left.
 * Use a stable, immutable [revision] for the current ordering and filter. */
class CollectionNavigation(
    val rowHeight: Double, val columns: Int = 1, val rowGap: Double = 0.0, val top: Double = 0.0,
    val revision: Any? = Unit, val indexOf: ((String) -> Int)? = null,
    val rowBounds: ((Int) -> Rect)? = null, val item: (Int) -> CollectionTarget,
) {
    init {
        require(columns > 0 && rowHeight.isFinite() && rowHeight > 0.0)
        require(rowGap.isFinite() && rowGap >= 0.0 && (rowHeight + rowGap).isFinite() && top.isFinite())
    }

    internal fun row(number: Int): Rect {
        val at = rowBounds?.invoke(number) ?: Rect(0.0, top + number * (rowHeight + rowGap), 0.0, rowHeight)
        require(at.y.isFinite() && at.h > 0 && at.bottom.isFinite()) { "Invalid bounds for row $number" }
        return at
    }

    /** Binary-search the adjacent line, then inspect only that line's enabled cells.
     * Preserve ordinary single-column skipping when neither line is a grid. */
    private fun adjacent(current: Int, count: Int, step: Int): Int? {
        val origin = row(current)
        val neighbor = current + step
        if (neighbor !in 0 until count) return current
        val sameLine = row(neighbor).top == origin.top
        val index = when {
            !sameLine -> neighbor
            step > 0 -> firstRow(count) { row(it).top > origin.top }
            else -> firstRow(count) { row(it).top >= origin.top } - 1
        }
        if (index !in 0 until count) return current
        val top = row(index).top
        if (!sameLine && (index + step !in 0 until count || row(index + step).top != top)) return null
        var best = current
        var distance = Double.POSITIVE_INFINITY
        var i = index
        while (i in 0 until count) {
            val cell = row(i)
            if (cell.top != top) break
            val dx = kotlin.math.abs(cell.centerX - origin.centerX)
            if (dx < distance && item(i).enabled) {
                distance = dx
                best = i
            }
            i += step
        }
        return best
    }

    internal fun next(key: String, current: Int, count: Int, height: Double): Int {
        val last = count - 1
        val step = if (key == "left" || key == "up" || key == "pageUp" || key == "end") -1 else 1
        val start = current / columns
        val lastRow = last / columns
        val column = current % columns
        fun cell(line: Int): Int {
            val first = line * columns
            return first + minOf(last - first, column)
        }
        val to = when (key) {
            "home" -> 0
            "end" -> last
            "left", "right" -> current + step
            "up", "down" -> {
                if (columns == 1 && rowBounds != null) adjacent(current, count, step)?.let { return it }
                val line = start + step
                if (line !in 0..lastRow) return current
                cell(line)
            }
            "pageUp", "pageDown" -> {
                val edge = row(start).y + step * height
                val target = if (step > 0) firstRow(lastRow + 1) { row(it).y > edge } - 1
                    else firstRow(lastRow + 1) { row(it).y >= edge }
                val line = if (step > 0) maxOf(start + 1, target) else minOf(start - 1, target)
                if (line < 0) 0 else if (line > lastRow) last else cell(line)
            }
            else -> return current
        }
        // Vertical arrows keep the column across disabled cells. A short final
        // row or a page ending in disabled items falls back within the jump.
        var index = to
        while (index in 0..last) {
            if (item(index).enabled) return index
            if (key == "up" || key == "down") {
                val line = index / columns + step
                if (line !in 0..lastRow) break
                index = cell(line)
            } else index += step
        }
        if (key == "pageUp" || key == "pageDown" || key == "down" && to == last) {
            index = to
            while (index != current) {
                index -= step
                if (index != current && item(index).enabled) return index
            }
        }
        return current
    }
}

/** 为列表或多列网格提供方向键、整行翻页和焦点揭示。只需声明可见行和相邻行，激活复用 collectionItem 的 onPress。嵌入宿主需开启 Surface.keyboardNavigation 并转交按键。 */
fun Ui.navigableCollection(
    id: String, name: String, count: Int, navigation: CollectionNavigation,
    size: Size = Size.Natural, content: Ui.() -> Unit,
) = declareCollection(id, name, count, navigation, size, content)

/** Request focus from an event. True means accepted, subject to revalidation at layout. */
fun UiState.focusItem(collectionId: String, index: Int): Boolean =
    (input.focusTarget(collectionId) as? CollectionInput)?.request(index) == true

/** [itemId] is local to the collection. Supply [CollectionNavigation.indexOf] for unmounted items. */
fun UiState.focusItem(collectionId: String, itemId: String): Boolean =
    (input.focusTarget(collectionId) as? CollectionInput)?.request(itemId) == true

/** No callback or hit is kept in a pending destination. A changed presentation
 * must not transfer a queued Enter to another item occupying the same slot. */
private data class CollectionFocus(
    override val ownerId: String, val scope: String?, val revision: Any?, val count: Int,
    val columns: Int, val index: Int, val target: CollectionTarget, val row: Rect,
    val scroll: ScrollState, val width: Double, val height: Double,
) : FocusDestination

internal class CollectionInput(
    private val state: UiState, private val list: ItemCollection, private val navigation: CollectionNavigation,
    private val ids: UiIds, private val scope: String?, private val block: ControlEntry, private val port: ScrollPort,
) : FocusTarget {
    private val box get() = block.box

    private fun describeTarget(index: Int, target: CollectionTarget) = CollectionFocus(
        block.id, scope, block.revision, list.count, navigation.columns, index, target,
        navigation.row(index / navigation.columns), port.scroll, box.w, port.box.h,
    )

    fun request(id: String): Boolean {
        if (id.isBlank()) return false
        val index = navigation.indexOf?.invoke(id) ?: list.items[ids[id]]?.index ?: return false
        return request(index, id)
    }

    fun request(index: Int, expected: String? = null): Boolean {
        if (index !in 0 until list.count) return false
        val target = navigation.item(index)
        if (!target.enabled || expected != null && expected != target.id) return false
        val declared = list.items[ids[target.id]]
        if (declared != null && (declared.role != Role.ITEM || !declared.enabled ||
                declared.index != index || declared.subject != target.subject)) return false
        val next = describeTarget(index, target)
        return state.binding.requestFocus(next) {
            port.reveal(box.y + next.row.top, box.y + next.row.bottom)
        }
    }

    override fun move(event: Key, from: SemanticNode?, destination: FocusDestination?): Boolean {
        val pending = destination as? CollectionFocus
        if (destination != null && pending == null) return true
        val index = pending?.index ?: from?.info?.index ?: return false
        if (index !in 0 until list.count) return false
        val target = navigation.item(index)
        if (!target.enabled) return false
        if (pending != null) {
            if (describeTarget(index, target) != pending) return false
        } else {
            val info = from?.info ?: return false
            val member = list.items[info.id] ?: return false
            if (info.id != ids[target.id] || member.subject != target.subject || member.index != index) return false
        }
        val next = navigation.next(event.name, index, list.count, port.box.h)
        return next == index || request(next)
    }

    override fun matches(scene: Scene, id: String, destination: FocusDestination): Boolean {
        val focus = destination as? CollectionFocus ?: return false
        val member = list.items[id] ?: return false
        val target = focus.target
        return member.role == Role.ITEM && member.index == focus.index && member.enabled &&
            member.subject == target.subject && ids[target.id] == id && scene.scoped(null) == scope &&
            describeTarget(member.index, target) == focus && navigation.item(member.index) == target
    }
}
