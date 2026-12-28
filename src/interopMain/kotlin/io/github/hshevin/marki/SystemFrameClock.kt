@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*
import kotlin.math.ceil
import kotlin.time.DurationUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** One lazy platform source for the whole surface lifetime, including WinView migrations. */
internal class SystemFrameClock(
    private val window: COpaquePointer? = null, private var hwnd: COpaquePointer? = null,
    private val time: TimeSource = TimeSource.Monotonic,
) : FrameClock {
    override val source = if (MARKI_FRAME_DXGI != 0) FrameSource.DXGI_VBLANK else FrameSource.GTK_FRAME_CLOCK
    override var changed: (() -> Unit)? = null
    private var owner: StableRef<SystemFrameClock>? = null
    private var handle: COpaquePointer? = null
    private var token = 0L
    private var ready: ((Long) -> Unit)? = null
    private var closed = false
    private var showing = false
    private var retryAt: TimeMark? = null
    private var backoff = INITIAL_RETRY_MS

    override val visible: Boolean
        get() {
            if (closed) return false
            sync()
            return showing
        }

    override val visibilityRetryMs: Int?
        get() = retryAt?.let { ceil(-it.elapsedNow().toDouble(DurationUnit.MILLISECONDS)).toInt().coerceAtLeast(1) }

    override fun refresh(): Boolean = !closed && (handle != null || retryAt != null) && sync()

    /** Detach even when the new host is hidden or there are no animation requests. */
    fun attach(target: COpaquePointer) {
        check(!closed && window == null)
        cancel()
        hwnd = target
        retryAt = null
        backoff = INITIAL_RETRY_MS
        if (handle != null) sync(target)
        changed?.invoke()
    }

    private fun open(): COpaquePointer? {
        val ref = StableRef.create(this)
        val result = marki_frame_open(window, hwnd, ref.asCPointer(), staticCFunction { data, id, nanos ->
            data!!.asStableRef<SystemFrameClock>().get().signal(id, nanos)
        })
        if (result == null) ref.dispose() else {
            owner = ref
            handle = result
        }
        return result
    }

    private fun sync(target: COpaquePointer? = null): Boolean {
        val wasShowing = showing
        val retry = retryAt
        if (retry?.hasNotPassedNow() == true) {
            showing = marki_frame_host_visible(window, hwnd) != 0
            return wasShowing != showing
        }

        val clock = handle ?: open()
        val state = if (clock != null) marki_frame_sync(clock, target, if (retry != null) 1 else 0)
            else MARKI_FRAME_UNBOUND
        val unbound = state and MARKI_FRAME_UNBOUND != 0
        if (unbound) {
            // A failed open owns no stable reference. A failed move keeps the single
            // native wait slot, without window hooks, until a later bind succeeds.
            retryAt = time.markNow() + backoff.milliseconds
            backoff = minOf(backoff * 2, 500)
        } else {
            retryAt = null
            backoff = INITIAL_RETRY_MS
        }
        showing = if (clock == null) marki_frame_host_visible(window, hwnd) != 0 else state and MARKI_FRAME_VISIBLE != 0
        return wasShowing != showing || state and MARKI_FRAME_CHANGED != 0 || retry != null && !unbound
    }

    override fun request(ready: (Long) -> Unit): Boolean {
        val clock = handle ?: return false
        if (retryAt != null || marki_frame_request(clock, ++token) == 0) return false
        this.ready = ready
        return true
    }

    private fun signal(id: Long, nanos: Long) {
        if (closed) return
        if (id == 0L) {
            changed?.invoke()
        } else if (id == token) {
            val callback = ready
            ready = null
            callback?.invoke(nanos)
        }
    }

    override fun cancel() {
        if (ready == null) return
        ready = null
        marki_frame_cancel(handle)
    }

    override fun close() {
        if (closed) return
        closed = true
        cancel()
        handle?.let { marki_frame_close(it) }
        handle = null
        owner?.dispose()
        owner = null
        retryAt = null
    }

    private companion object { const val INITIAL_RETRY_MS = 50 }
}
