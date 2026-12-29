package io.github.hshevin.marki

/** A detached snapshot. Stable window keys use equality, document objects use identity. */
data class DocumentGroup<W : Any, T : Any>(val window: W, val tabs: List<T>, val selected: T?)

/** Published after the entire transition. A move changes groups without retiring a document.
 * [native] means that the host already performed this rearrangement. */
class DocumentChange<W : Any, T : Any> internal constructor(
    val before: List<DocumentGroup<W, T>>, val after: List<DocumentGroup<W, T>>,
    val previousActive: W?, val active: W?, val added: List<T>, val removed: List<T>, val native: Boolean,
) {
    private var available = true

    internal fun claim() {
        check(available) { "Dispatch a change only once, inside its changed callback" }
        available = false
    }

    internal fun end() { available = false }
}

/** An approval is bound to the exact model that was checked and can be spent only once. */
class DocumentClose internal constructor(private var apply: (() -> Boolean)?) {
    fun commit(): Boolean {
        val operation = apply ?: return false
        apply = null
        return operation()
    }
    fun cancel() { apply = null }
}

private fun <T : Any> List<T>.position(tab: T) = indexOfFirst { it === tab }

private fun <W : Any, T : Any> List<DocumentGroup<W, T>>.snapshot() =
    map { it.copy(tabs = it.tabs.toList()) }

/**
 * Owner-thread document model shared by native shells. A registered window can be empty
 * during construction. Moving or removing its last document retires the source window.
 * The application owns document data, saving, view attachment and native resources.
 *
 * Read the new state from [changed], including during synchronous notebook notifications.
 * An identical reconciliation, selection or reorder succeeds without a second notification.
 * Conflicting nested changes are rejected. A thrown [mayClose] leaves the model intact.
 */
class DocumentWindows<W : Any, T : Any>(
    private val mayClose: (T) -> Boolean = { true },
    private val changed: (DocumentChange<W, T>) -> Unit = {},
) {
    private var groups = emptyList<DocumentGroup<W, T>>()
    private var revision = 0L
    private var checking = false
    internal val busy get() = checking || notifying
    private var pendingSnapshot: (() -> Unit)? = null

    // Native destruction cannot be vetoed. The adapter withdraws those handles
    // immediately and coalesces all removals in one complete, non-nested snapshot.
    internal fun reconcileWhenIdle(sync: () -> Unit) {
        if (busy) pendingSnapshot = sync else sync()
    }

    private inline fun <R> withReconciliation(notify: Boolean, action: () -> R): R {
        if (notify) notifying = true else checking = true
        var failure: Throwable? = null
        try { return action() } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            if (notify) notifying = false else checking = false
            val sync = pendingSnapshot
            pendingSnapshot = null
            if (sync != null) {
                val cleanup = DocumentCleanup(failure)
                cleanup.attempt(sync)
                cleanup.finish()
            }
        }
    }

    var notifying = false
        private set
    var active: W? = null
        private set
    val windows: List<W> get() = groups.map { it.window }
    val tabs: List<T> get() = groups.flatMap { it.tabs }
    val current: T? get() = active?.let(::selected)

    private fun group(window: W) = groups.firstOrNull { it.window == window }
    private fun source(tab: T) = groups.firstOrNull { it.tabs.position(tab) >= 0 }
    fun tabs(window: W): List<T> = group(window)?.tabs?.toList().orEmpty()
    fun selected(window: W): T? = group(window)?.selected
    fun owner(tab: T): W? = source(tab)?.window
    fun index(tab: T): Int = source(tab)?.tabs?.position(tab) ?: -1

    /** Wrap inside one group, without changing selection or activation. */
    fun neighbor(tab: T, offset: Int): T? {
        val items = source(tab)?.tabs ?: return null
        if (items.size < 2) return null
        return items[(items.position(tab).toLong() + offset).mod(items.size.toLong()).toInt()]
    }

    /** Stop at the first matching document, without materializing a flattened snapshot. */
    fun findTab(predicate: (T) -> Boolean): T? {
        val token = revision
        for (group in groups) for (item in group.tabs) {
            val matches = predicate(item)
            if (token != revision) return null
            if (matches) return item
        }
        return null
    }

    fun register(window: W): Boolean {
        if (group(window) != null) return false
        return publish(groups + DocumentGroup(window, emptyList(), null), active)
    }

    fun add(window: W, tab: T, index: Int = group(window)?.tabs?.size ?: 0, select: Boolean = true): Boolean {
        val target = group(window) ?: return false
        if (source(tab) != null || index !in 0..target.tabs.size) return false
        val next = target.insert(tab, index, select)
        return publish(replacing(next), if (select || active == null) window else active, added = listOf(tab))
    }

    fun select(tab: T, activate: Boolean = true): Boolean {
        val target = source(tab) ?: return false
        return publish(replacing(target.copy(selected = tab)), if (activate) target.window else active)
    }

    fun activate(window: W): Boolean = group(window) != null && publish(groups, window)

    /** [index] is the final zero-based position, after taking [tab] out of the old order. */
    fun move(tab: T, to: W, index: Int = Int.MAX_VALUE, select: Boolean = true): Boolean {
        val from = source(tab) ?: return false
        val target = group(to) ?: return false
        val remaining = from.without(tab)
        val destination = if (target === from) remaining else target
        val at = if (index == Int.MAX_VALUE) destination.tabs.size else index
        if (at !in 0..destination.tabs.size) return false
        val moved = destination.insert(tab, at, select || target === from && from.selected === tab)
        val next = groups.mapNotNull {
            when {
                it === target -> moved
                it === from -> remaining.takeIf { item -> item.tabs.isNotEmpty() }
                else -> it
            }
        }
        val focus = if (select || active == from.window && remaining.tabs.isEmpty()) to else active
        return publish(next, focus)
    }

    /** Import a native split, merge or reorder in one step. Never infer closure from an
     * incomplete native snapshot. Use [remove] for a document that has actually closed. */
    fun reconcile(groups: List<DocumentGroup<W, T>>, active: W?): Boolean =
        nativeChange(groups, active)

    // A native adapter can replace the representative window of a tab group while
    // unregistering its original owner. Publish both changes in one notification.
    internal fun nativeChange(
        groups: List<DocumentGroup<W, T>>, active: W?, added: T? = null, removed: List<T> = emptyList(),
    ): Boolean {
        val next = groups.snapshot()
        if (next.map { it.window }.distinct().size != next.size ||
            active != null && next.none { it.window == active }) return false
        val unplaced = tabs.toMutableList()
        if (added != null) {
            if (unplaced.position(added) >= 0) return false
            unplaced.add(added)
        }
        for (tab in removed) {
            val old = unplaced.position(tab)
            if (old < 0) return false
            unplaced.removeAt(old)
        }
        for (group in next) {
            val selected = group.selected
            if (selected == null && group.tabs.isNotEmpty() ||
                selected != null && group.tabs.position(selected) < 0) return false
            for (tab in group.tabs) {
                val index = unplaced.position(tab)
                if (index < 0) return false
                unplaced.removeAt(index)
            }
        }
        if (unplaced.isNotEmpty()) return false
        return publish(next, active, listOfNotNull(added), removed.toList(), native = true)
    }

    fun approve(tab: T): DocumentClose? =
        if (source(tab) == null) null else approve(listOf(tab)) { remove(tab) }
    fun approveWindow(window: W): DocumentClose? =
        group(window)?.let { approve(it.tabs) { removeWindow(window) } }
    fun approveAll(): DocumentClose? = approve(tabs, ::removeAll)
    fun close(tab: T) = approve(tab)?.commit() == true
    fun closeWindow(window: W) = approveWindow(window)?.commit() == true
    fun closeAll() = approveAll()?.commit() == true

    /** The host has already obtained consent, or the native object is gone. Never used to move. */
    fun remove(tab: T): Boolean {
        val target = source(tab) ?: return false
        val remaining = target.without(tab)
        val next = if (remaining.tabs.isEmpty()) groups.filterNot { it === target } else replacing(remaining)
        return publish(next, remainingActive(next), removed = listOf(tab))
    }

    fun removeWindow(window: W): Boolean {
        val target = group(window) ?: return false
        val next = groups.filterNot { it === target }
        return publish(next, remainingActive(next), removed = target.tabs.toList())
    }

    fun removeAll(): Boolean = publish(emptyList(), null, removed = tabs)

    private fun approve(items: List<T>, apply: () -> Boolean): DocumentClose? {
        if (busy) return null
        val token = revision
        withReconciliation(notify = false) {
            for (tab in items) if (!mayClose(tab) || pendingSnapshot != null) return null
        }
        return DocumentClose { revision == token && apply() }
    }

    private fun remainingActive(next: List<DocumentGroup<W, T>>) =
        if (active == null || next.any { it.window == active }) active
        else (next.lastOrNull { it.selected != null } ?: next.lastOrNull())?.window

    private fun replacing(item: DocumentGroup<W, T>) = groups.map { if (it.window == item.window) item else it }

    private fun DocumentGroup<W, T>.insert(tab: T, at: Int, select: Boolean) =
        copy(tabs = tabs.toMutableList().apply { add(at, tab) }, selected = if (select) tab else selected ?: tab)

    private fun DocumentGroup<W, T>.without(tab: T): DocumentGroup<W, T> {
        val at = tabs.position(tab)
        val next = tabs.toMutableList().apply { removeAt(at) }
        val replacement = if (selected !== tab) selected else next.getOrNull(at) ?: next.lastOrNull()
        return copy(tabs = next, selected = replacement)
    }

    private fun same(next: List<DocumentGroup<W, T>>) = groups.size == next.size && groups.indices.all { i ->
        val a = groups[i]
        val b = next[i]
        a.window == b.window && a.selected === b.selected && a.tabs.size == b.tabs.size &&
            a.tabs.indices.all { a.tabs[it] === b.tabs[it] }
    }

    private fun publish(
        next: List<DocumentGroup<W, T>>, focus: W?, added: List<T> = emptyList(),
        removed: List<T> = emptyList(), native: Boolean = false,
    ): Boolean {
        if (focus == active && same(next)) return true
        if (busy) return false
        val event = DocumentChange(groups.snapshot(), next.snapshot(), active, focus, added, removed, native)
        groups = next
        active = focus
        revision++
        withReconciliation(notify = true) {
            try { changed(event) } finally { event.end() }
        }
        return true
    }
}
