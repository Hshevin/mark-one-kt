package io.github.hshevin.marki

/**
 * A boundary for painting or rebuilding input layout from a native callback. A synchronous
 * [Surface.frame] outside [guard] continues to throw to its Kotlin caller. Only [Exception]
 * is recoverable here. An Error (including a failed assertion) is never converted to a frame.
 */
class FrameRecovery internal constructor(private val owner: Surface) {
    /** Called once per failed attempt on the UI thread. Defaults to printing the exception. */
    var onFailure: ((Exception) -> Unit)? = null
        set(value) {
            field = value
            if (value != null || owner.closed) cancelPending()
        }
    var failed = false
        private set
    private var reporting = false
    private var guarding = false
    private var displayed = false
    private var nextDelay = 0
    private var pending: Cancellation? = null
    internal var generation = 0L
        private set

    /** For an application-owned native paint entry, guard the whole draw including cleanup.
     * False means the operation was skipped or failed. The drawing destination can
     * contain partial pixels. Always release borrowed resources in finally. */
    fun guard(draw: () -> Unit): Boolean {
        if (failed || owner.closed) return false
        val outer = guarding
        guarding = true
        return try {
            draw()
            if (!outer && displayed && !failed) recovered()
            !failed
        } catch (failure: Exception) {
            report(failure)
            false
        } finally {
            guarding = outer
            if (!outer) displayed = false
        }
    }

    /** A layout-only callback or a successful request to schedule work is not a recovery. */
    internal fun frameCompleted() {
        if (guarding) displayed = true else recovered()
    }

    private fun cancelPending() {
        pending?.cancel()
        pending = null
    }

    private fun recovered() {
        nextDelay = 0
        cancelPending()
    }

    private val automatic get() = failed && !guarding && !reporting && !owner.closed && onFailure == null

    /** A confirmed write can recover immediately, even if an earlier, less specific
     * invalidate() is pending. After another failure both sources share the backoff. */
    internal fun modelChanged(): Boolean {
        if (!automatic) return false
        if (nextDelay == 0) {
            cancelPending()
            nextDelay = INITIAL_DELAY
            failed = false
            return true
        }
        requestAfterChange()
        return false
    }

    /** A plain model has no observable revision. Treat an application invalidation
     * as one request, never as proof that the invalid declaration was repaired. */
    internal fun requestAfterChange() {
        if (!automatic || pending != null) return
        val delay = maxOf(INITIAL_DELAY, nextDelay)
        pending = owner.after(delay) {
            pending = null
            if (automatic) {
                nextDelay = minOf(4000, delay * 2)
                failed = false
                // An embedded peer may redraw synchronously, including throwing again.
                guard { owner.requestLayout() }
            }
        }
    }

    private companion object { const val INITIAL_DELAY = 250 }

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
        cancelPending()
        failed = false
        owner.invalidate()
        return true
    }
}

/** Revoke each independent resource even if a cancellation callback itself fails. */
internal inline fun Exception.cleanUp(action: () -> Unit) {
    try { action() } catch (other: Exception) { if (other !== this) addSuppressed(other) }
}
