package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/** A published stop may have only a serial (e.g. a virtual row), a declared
 * one only geometry. Neither the ordering nor a move retains a hit. */
internal class TabEntry(
    val owner: InputOwner?, val id: String, val field: TextField? = null, val serial: Long? = null,
    val block: String? = null, var stop: TabStop? = null, var reveal: ((Boolean) -> Boolean)? = null,
)

internal fun List<TabEntry>.nextTab(reverse: Boolean, matches: (TabEntry) -> Boolean): TabEntry? {
    if (isEmpty()) return null
    val current = indexOfFirst(matches)
    if (current >= 0) return get((current + if (reverse) -1 else 1).mod(size))
    // At entry, or after a wheel has retired the live cursor, stay in the
    // viewport. In a gap take the nearest stop in the requested direction.
    val ordered = if (reverse) asReversed() else this
    return ordered.firstOrNull { it.serial != null || it.stop == null || it.stop?.side == 0 && it.stop?.block != true }
        ?: ordered.firstOrNull { it.stop?.side == (if (reverse) -1 else 1) }
        ?: ordered.first()
}

/** A block's members don't exist until layout. Keep directions, never a
 * callback or a guessed row index, while waiting for that publication. */
internal class TabRun(var reverse: Boolean) {
    val steps = ArrayDeque<Boolean>()
    val empty = mutableSetOf<Pair<InputOwner, String>>()
}
