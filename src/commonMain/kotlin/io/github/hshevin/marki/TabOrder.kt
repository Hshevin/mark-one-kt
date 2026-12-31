package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/** A published stop may have only a serial (e.g. a virtual row), a declared
 * one only geometry. Neither the ordering nor a move retains a hit. */
internal class TabEntry(
    val owner: InputOwner?, val id: String, val field: TextField? = null, val serial: Long? = null,
    var stop: TabStop? = null, var reveal: (() -> Boolean)? = null,
)

internal fun List<TabEntry>.nextTab(reverse: Boolean, matches: (TabEntry) -> Boolean): TabEntry? {
    if (isEmpty()) return null
    val current = indexOfFirst(matches)
    return get(if (current < 0 && reverse) lastIndex else (current + if (reverse) -1 else 1).mod(size))
}
