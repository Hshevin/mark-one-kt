package io.github.hshevin.marki

/**
 * A boundary for painting or rebuilding input layout from a native callback. A synchronous
 * [Surface.frame] outside [guard] continues to throw to its Kotlin caller. Only [Exception]
 * is recoverable here. An Error (including a failed assertion) is never converted to a frame.
 */
class FrameRecovery internal constructor(private val owner: Surface) {
    /** Called once per failed attempt on the UI thread. Defaults to printing the exception. */
    var onFailure: ((Exception) -> Unit)? = null
    var failed = false
        private set
    private var reporting = false
    internal var generation = 0L
        private set

    /** For an application-owned native paint entry, guard the whole draw including cleanup.
     * False means the operation was skipped or failed. The drawing destination can
     * contain partial pixels. Always release borrowed resources in finally. */
    fun guard(draw: () -> Unit): Boolean {
        if (failed || owner.closed) return false
        return try {
            draw()
            !failed
        } catch (failure: Exception) {
            report(failure)
            false
        }
    }

    private fun report(failure: Exception) {
        if (failed) {
            failure.printStackTrace()
            return
        }
        failed = true
        reporting = true
        generation++
        val handler = onFailure
        try {
            if (!owner.closed) owner.rejectFrame(failure)
            if (handler == null) failure.printStackTrace()
            else try {
                handler(failure)
            } catch (other: Exception) {
                failure.printStackTrace()
                if (other !== failure) other.printStackTrace()
            }
        } finally { reporting = false }
    }

    /** After fixing the model, explicitly request one full frame. Call on the UI thread
     * after [onFailure] returns, e.g. from a user action or a posted task. */
    fun retry(): Boolean {
        if (!failed || reporting || owner.closed) return false
        failed = false
        owner.invalidate()
        return true
    }
}

/** Revoke each independent resource even if a cancellation callback itself fails. */
internal inline fun Exception.cleanUp(action: () -> Unit) {
    try { action() } catch (other: Exception) { if (other !== this) addSuppressed(other) }
}
