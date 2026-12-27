package io.github.hshevin.marki

/** Cancellation is idempotent. Call on the UI thread, including from inside the callback. */
fun interface Cancellation {
    fun cancel()
}

/** The application's existing event loop. Call [start] on the UI thread before dispatching work. */
expect object MainLoop {
    fun start()
    /** Enqueue from any thread. Always runs asynchronously on the UI thread. */
    fun post(work: () -> Unit)
    /** Schedule once from the UI thread. Even a zero delay runs on a later turn. */
    fun after(milliseconds: Int, work: () -> Unit): Cancellation
}

/** Serial background work. [run] executes inline when called from this same queue. */
expect class SerialQueue(name: String) {
    fun post(work: () -> Unit)
    fun <T> run(work: () -> T): T
}

/** The timer and a retained cancellation handle both drop their reference to the view on completion. */
internal class ViewTimer(
    private var pending: MutableSet<ViewTimer>?,
    private var work: (() -> Unit)?,
) : Cancellation {
    private var timer: Cancellation? = null

    fun schedule(milliseconds: Int) {
        timer = MainLoop.after(milliseconds) {
            val action = work
            clear()
            action?.invoke()
        }
    }

    private fun clear() {
        pending?.remove(this)
        pending = null
        work = null
        timer = null
    }

    override fun cancel() {
        val handle = timer
        clear()
        handle?.cancel()
    }
}
