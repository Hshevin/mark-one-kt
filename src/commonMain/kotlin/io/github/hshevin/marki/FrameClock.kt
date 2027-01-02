package io.github.hshevin.marki

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal enum class FrameSource {
    APPKIT_DISPLAY_LINK, CORE_VIDEO_DISPLAY_LINK, GTK_FRAME_CLOCK, DXGI_VBLANK, TIMER_UNAVAILABLE, TIMER_TIMEOUT,
}

/** Per-view, UI-thread-only. A successful request delivers at most one asynchronous signal.
 * The timestamp is native monotonic time in nanoseconds. Zero reports a failed native wait.
 * [changed] reports visibility or output changes, even when there is no outstanding request. */
internal interface FrameClock {
    val source: FrameSource
    val visible: Boolean
    /** Only needed while hidden and unable to observe the host. Never requests a redraw. */
    val visibilityRetryMs: Int? get() = null
    /** Poll the binding before reading visible. An idle host paint must not open a new source. */
    fun refresh(requested: Boolean = false): Boolean = false
    var changed: (() -> Unit)?
    fun request(ready: (Long) -> Unit): Boolean
    fun cancel()
    fun close()
}

/** One pending group per surface. The native clock and watchdog race for the same generation.
 * Timers are also used for custom peers that have no display connection. */
internal class FrameQueue(
    private val redraw: () -> Unit,
    private val time: TimeSource = TimeSource.Monotonic,
    private val after: (Int, () -> Unit) -> Cancellation = MainLoop::after,
) {
    private var clock: FrameClock? = null
    private var waiting: MutableMap<() -> Unit, Ticket>? = null
    private var alarm: Cancellation? = null
    private var visibilityProbe: Cancellation? = null
    private var generation = 0L
    private var lastNative = 0L
    private var fallbackUntil: TimeMark? = null
    private var retryAt: TimeMark? = null
    var suspended = false
        set(value) {
            if (field == value) return
            field = value
            changed()
        }
    private var dispatching = false
    private var closed = false

    // The platform probes inspect the winning signal from inside a callback.
    var lastSource: FrameSource? = null
        private set
    var lastSignalNanos = 0L
        private set
    val armed get() = alarm != null

    fun install(next: FrameClock) {
        check(!closed)
        stop()
        clock?.changed = null
        clock?.close()
        clock = next
        next.changed = ::changed
        changed()
    }

    fun changed() {
        stop()
        resetTiming()
        arm()
    }

    private fun resetTiming() {
        lastNative = 0L
        fallbackUntil = null
        retryAt = null
    }

    /** A host may resume drawing a child directly without sending it a window message. */
    fun resumeIfNeeded() {
        if (closed || suspended || dispatching) return
        // Repair existing hooks on paint, but never retry a failed binding without demand.
        if (waiting == null && clock?.visibilityRetryMs != null) return
        if (clock?.refresh() == true || waiting != null && !armed && visibilityProbe == null) changed()
    }

    fun next(ready: () -> Unit) = next(true, ready)

    fun next(autoRedraw: Boolean, ready: () -> Unit): Cancellation {
        if (closed) return Cancellation {}
        val group = waiting ?: linkedMapOf<() -> Unit, Ticket>().also { waiting = it }
        val ticket = group.getOrPut(ready) { Ticket(this, ready) }
        if (autoRedraw) ticket.redraw = true
        arm()
        return ticket
    }

    // Keeping a cancelled or completed ticket must not retain the surface or its callbacks.
    private class Ticket(private var queue: FrameQueue?, private var ready: (() -> Unit)?) : Cancellation {
        val pending get() = ready != null
        var redraw = false
        fun take(): (() -> Unit)? {
            val result = ready
            ready = null
            queue = null
            return result
        }

        override fun cancel() {
            val owner = queue ?: return
            val callback = take() ?: return
            val group = owner.waiting ?: return
            if (group[callback] !== this) return
            group.remove(callback)
            if (group.isEmpty()) {
                owner.waiting = null
                owner.stop()
            }
        }
    }

    private fun visible(delivering: Boolean = false): Boolean {
        val current = clock ?: return true
        // A silent reparent can be discovered by a request or timer before any host paint.
        // Neither a late signal nor the previous output's retry deadline belongs to the new one.
        if (current.refresh(requested = true)) {
            resetTiming()
            if (delivering) {
                arm()
                return false
            }
        }
        if (current.visible) return true
        val delay = current.visibilityRetryMs ?: return false
        val id = ++generation
        visibilityProbe = after(delay) {
            if (id == generation) {
                stop()
                arm()
            }
        }
        return false
    }

    private fun arm() {
        if (suspended || waiting == null || dispatching || armed || visibilityProbe != null || closed || !visible()) return
        val id = ++generation
        val native = retryAt?.hasPassedNow() != false && clock?.request { signal(id, it) } == true
        // A short fallback deadline is too short to observe a full refresh on a 24/30 Hz
        // output. Bound the fallback period even if the driver sends no availability event.
        val fullWait = native && fallbackUntil?.hasNotPassedNow() != true
        val delay = if (fullWait) SIGNAL_TIMEOUT_MS else FALLBACK_MS
        alarm = after(delay) {
            if (id == generation) {
                if (fullWait) fallbackUntil = time.markNow() + 500.milliseconds
                deliver(if (native) FrameSource.TIMER_TIMEOUT else FrameSource.TIMER_UNAVAILABLE, 0L)
            }
        }
    }

    private fun signal(id: Long, nanos: Long) {
        if (id != generation) return
        val current = clock ?: return
        if (nanos <= 0L) {
            // Re-enumerating adapters for every fallback frame can itself stall slow drivers.
            // A new output or a restore always retries immediately.
            stop()
            retryAt = time.markNow() + 500.milliseconds
            arm()
        } else if (nanos <= lastNative) {
            // Never consume a second group on the same refresh, or extend its watchdog.
            current.request { signal(id, it) }
        } else {
            lastNative = nanos
            fallbackUntil = null
            retryAt = null
            deliver(current.source, nanos)
        }
    }

    private fun stop() {
        ++generation
        alarm?.cancel()
        alarm = null
        visibilityProbe?.cancel()
        visibilityProbe = null
        clock?.cancel()
    }

    private fun deliver(source: FrameSource, nanos: Long) {
        stop()
        if (!visible(delivering = true)) return
        val group = waiting ?: return
        waiting = null
        lastSource = source
        lastSignalNanos = nanos
        dispatching = true
        try {
            var full = false
            for (ticket in group.values) {
                if (closed || suspended) break
                val ready = ticket.take() ?: continue
                if (ticket.redraw) full = true
                ready()
            }
            if (!closed && full) redraw()
        } finally {
            // A callback may hide its window. Keep the remaining tickets cancellable.
            for ((ready, ticket) in group) {
                if (suspended && !closed && ticket.pending) {
                    val next = waiting ?: linkedMapOf<() -> Unit, Ticket>().also { waiting = it }
                    val replacement = next.getOrPut(ready) { ticket }
                    if (ticket.redraw) replacement.redraw = true
                    if (replacement === ticket) continue
                }
                ticket.take()
            }
            dispatching = false
            arm()
        }
    }

    fun close() {
        if (closed) return
        closed = true
        stop()
        waiting?.values?.forEach { it.take() }
        waiting = null
        clock?.changed = null
        clock?.close()
        clock = null
    }

    private companion object {
        const val SIGNAL_TIMEOUT_MS = 80
        const val FALLBACK_MS = 17
    }
}
