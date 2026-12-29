package io.github.hshevin.marki

/** Commit or revoke declarations as a group. Kept only until this layout ends, never
 * across input events. A nested registration can undo just its own suffix. */
internal class LayoutResults {
    private val actions = mutableListOf<(Boolean) -> Unit>()
    val checkpoint get() = actions.size

    fun add(action: (Boolean) -> Unit) { actions += action }

    fun finish(success: Boolean, mark: Int = 0, original: Throwable? = null) {
        var failure = original
        while (actions.size > mark) {
            val action = actions.removeAt(actions.lastIndex)
            failure = failure.releasing { action(success) }
        }
        if (failure != null && failure !== original) throw failure
    }
}

/** Run every independent cleanup, including after a failed disposer. */
internal inline fun Throwable?.releasing(action: () -> Unit): Throwable? {
    try { action() } catch (other: Throwable) {
        if (this == null) return other
        if (this is Exception && other !is Exception) {
            other.addSuppressed(this)
            return other
        }
        if (other !== this) addSuppressed(other)
    }
    return this
}
