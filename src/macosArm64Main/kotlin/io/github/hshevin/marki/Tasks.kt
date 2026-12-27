@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.Foundation.*
import platform.darwin.*

actual class SerialQueue actual constructor(name: String) {
    private val queue = checkNotNull(dispatch_queue_create(name, null))
    // The queue owns this address until its last task completes. Labels and worker threads may be shared.
    private val identity = checkNotNull(interpretCPointer<CPointed>(queue.objcPtr()))
    init { dispatch_queue_set_specific(queue, identity, identity, null) }

    actual fun post(work: () -> Unit) = dispatch_async(queue, work)
    actual fun <T> run(work: () -> T): T {
        if (dispatch_get_specific(identity) == identity) return work()
        var result: Result<T>? = null
        dispatch_sync(queue) { result = runCatching(work) }
        return checkNotNull(result).getOrThrow()
    }
}

actual object MainLoop {
    actual fun start() = Unit
    actual fun post(work: () -> Unit) = dispatch_async(dispatch_get_main_queue(), work)

    actual fun after(milliseconds: Int, work: () -> Unit): Cancellation {
        check(NSThread.isMainThread)
        require(milliseconds >= 0)
        // Invalidate the actual run-loop timer and drop the captured owner even if the caller keeps the handle.
        var pending: (() -> Unit)? = work
        var timer: NSTimer? = null
        timer = NSTimer.timerWithTimeInterval(milliseconds / 1000.0, repeats = false) {
            val action = pending
            pending = null
            timer = null
            action?.invoke()
        }.also { NSRunLoop.mainRunLoop.addTimer(it, NSRunLoopCommonModes) }
        return Cancellation {
            check(NSThread.isMainThread)
            pending = null
            timer?.invalidate()
            timer = null
        }
    }
}
