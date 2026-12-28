@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.CoreVideo.*
import kotlin.concurrent.atomics.AtomicLong

/** For macOS 11–13. Only the serial queue touches the link, including stop and release.
 * Core Video claims one ticket on its own thread. The callback stays on the UI thread. */
internal class CoreVideoFrameClock(val display: UInt) {
    private val worker = SerialQueue("MarkI.CoreVideo")
    private val pending = AtomicLong(0L)
    private var link: CVDisplayLinkRef? = null // worker
    private var serial = 0L // UI
    private var ready: ((Long) -> Unit)? = null // UI

    fun request(ready: (Long) -> Unit) {
        val id = ++serial
        this.ready = ready
        pending.store(id)
        worker.post {
            if (pending.load() != id) return@post
            val current = link ?: create()?.also { link = it }
            if (current == null || !CVDisplayLinkIsRunning(current) && CVDisplayLinkStart(current) != kCVReturnSuccess) {
                if (pending.compareAndSet(id, 0L)) post(id, 0L)
            }
        }
    }

    private fun create(): CVDisplayLinkRef? = memScoped {
        val out = alloc<CVDisplayLinkRefVar>()
        if (CVDisplayLinkCreateWithCGDisplay(display, out.ptr) != kCVReturnSuccess) return null
        val result = out.value ?: return null
        val nanosPerTick = 1e9 / CVGetHostClockFrequency()
        val status = CVDisplayLinkSetOutputHandler(result) { _, now, _, _, _ ->
            val id = pending.exchange(0L)
            if (id != 0L) {
                val ticks = if (now != null && now.pointed.flags and kCVTimeStampHostTimeValid != 0uL)
                    now.pointed.hostTime else CVGetCurrentHostTime()
                post(id, (ticks.toDouble() * nanosPerTick).toLong())
            }
            kCVReturnSuccess
        }
        if (status == kCVReturnSuccess) result else {
            CVDisplayLinkRelease(result)
            null
        }
    }

    private fun post(id: Long, nanos: Long) = MainLoop.post {
        if (serial == id) {
            val callback = ready
            cancel()
            callback?.invoke(nanos)
        }
    }

    fun cancel() {
        if (ready == null) return
        ++serial
        ready = null
        pending.store(0L)
        worker.post {
            if (pending.load() == 0L) link?.let { if (CVDisplayLinkIsRunning(it)) CVDisplayLinkStop(it) }
        }
    }

    fun close() {
        cancel()
        worker.post {
            link?.let { CVDisplayLinkRelease(it) }
            link = null
        }
    }
}
