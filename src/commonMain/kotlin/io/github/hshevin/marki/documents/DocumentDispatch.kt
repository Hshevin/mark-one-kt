package io.github.hshevin.marki

/**
 * Apply a committed document change once during the owner's notification. Each
 * callback concerns one tab or window. If a callback throws, the remaining steps
 * still run. The first failure is rethrown with later failures suppressed.
 *
 * Deselect old tabs, detach moved or closed tabs, attach in destination order,
 * release closed tabs, report final tab orders, select replacements and retire
 * empty windows. Moving within one window changes the order without reattaching.
 * For [DocumentChange.native] the system already owns attachment and window
 * destruction. Only selection, order and release notifications are delivered.
 */
fun <W : Any, T : Any> DocumentChange<W, T>.dispatch(
    deselect: (window: W, tab: T, next: T?) -> Unit = { _, _, _ -> },
    detach: (window: W, tab: T) -> Unit = { _, _ -> },
    attach: (window: W, tab: T, index: Int) -> Unit = { _, _, _ -> },
    release: (tab: T) -> Unit = {},
    tabsChanged: (window: W, tabs: List<T>) -> Unit = { _, _ -> },
    select: (window: W, tab: T) -> Unit = { _, _ -> },
    retire: (window: W) -> Unit = {},
) {
    claim()
    // Freeze the plan before calling back into a native host. Even a mutable cast
    // of the event's detached lists must not chop off pending release operations.
    val old = before.map { it.copy(tabs = it.tabs.toList()) }.associateBy { it.window }
    val current = after.map { it.copy(tabs = it.tabs.toList()) }.associateBy { it.window }
    val closed = removed.toList()
    val steps = DocumentCleanup()
    for ((window, group) in old) {
        val tab = group.selected ?: continue
        val next = current[window]?.selected
        if (tab !== next) steps.attempt { deselect(window, tab, next) }
    }
    if (!native) {
        for ((window, group) in old) {
            group.tabs.outside(current[window]?.tabs.orEmpty()) { _, tab ->
                steps.attempt { detach(window, tab) }
            }
        }
        for ((window, group) in current) {
            group.tabs.outside(old[window]?.tabs.orEmpty()) { index, tab ->
                steps.attempt { attach(window, tab, index) }
            }
        }
    }
    for (tab in closed) steps.attempt { release(tab) }
    for ((window, group) in current) {
        val original = old[window]?.tabs.orEmpty()
        val tabs = group.tabs
        if (original.size != tabs.size || tabs.indices.any { tabs[it] !== original[it] })
            steps.attempt { tabsChanged(window, tabs.toList()) }
    }
    for ((window, group) in current) {
        val tab = group.selected ?: continue
        if (tab !== old[window]?.selected) steps.attempt { select(window, tab) }
    }
    if (!native) for (window in old.keys) if (window !in current) steps.attempt { retire(window) }
    steps.finish()
}

// A non-native change is one add, move or close (possibly all). The common
// members keep their relative order when a group grows or shrinks. A same-size
// reorder never needs detach/attach. Use identity even for equal documents.
private inline fun <T : Any> List<T>.outside(retained: List<T>, visit: (Int, T) -> Unit) {
    if (size <= retained.size) return
    var cursor = 0
    for ((index, item) in withIndex()) {
        if (retained.getOrNull(cursor) === item) cursor++ else visit(index, item)
    }
}

/** Preserve a fatal error even if a preceding cleanup had already failed. */
internal class DocumentCleanup(private var failure: Throwable? = null) {
    fun attempt(action: () -> Unit) {
        try { action() } catch (other: Throwable) {
            val first = failure
            if (first == null) failure = other
            else if (first is Exception && other !is Exception) {
                other.addSuppressed(first)
                failure = other
            } else if (first !== other) first.addSuppressed(other)
        }
    }

    fun finish() { failure?.let { throw it } }
}
