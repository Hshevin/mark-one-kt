@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*

/** The platform binding is created on first demand. Native callbacks never outlive close(). */
internal class SystemFrameClock(
    private val window: COpaquePointer? = null, private val hwnd: COpaquePointer? = null,
) : FrameClock {
    override val source = if (MARKI_FRAME_DXGI != 0) FrameSource.DXGI_VBLANK else FrameSource.GTK_FRAME_CLOCK
    override var changed: (() -> Unit)? = null
    private var owner: StableRef<SystemFrameClock>? = null
    private var handle: COpaquePointer? = null
    private var token = 0L
    private var ready: ((Long) -> Unit)? = null

    override val visible: Boolean
        get() {
            if (owner == null) {
                val ref = StableRef.create(this)
                owner = ref
                handle = marki_frame_open(window, hwnd, ref.asCPointer(), staticCFunction { data, id, nanos ->
                    data!!.asStableRef<SystemFrameClock>().get().signal(id, nanos)
                })
            }
            return handle?.let { marki_frame_visible(it) != 0 } ?: true
        }

    override fun request(ready: (Long) -> Unit): Boolean {
        val clock = handle ?: return false
        if (marki_frame_request(clock, ++token) == 0) return false
        this.ready = ready
        return true
    }

    private fun signal(id: Long, nanos: Long) {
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
        cancel()
        handle?.let { marki_frame_close(it) }
        handle = null
        owner?.dispose()
        owner = null
    }
}
