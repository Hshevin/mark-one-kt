@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.native.runtime.NativeRuntimeApi::class,
    kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.COpaquePointer
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

// The standalone probe links just the production queue, binding and Win32 clock.
// Time advances explicitly. No platform event loop runs.
fun interface Cancellation { fun cancel() }
object MainLoop { fun after(ms: Int, work: () -> Unit): Cancellation = error("Unexpected real timer") }

private fun window(index: Int) = checkNotNull(driver_window(index))
private val left = window(0)
private val right = window(1)
private val leftPanel = window(2)
private val rightPanel = window(3)
private val first = window(4)
private val second = window(5)
private val sibling = window(6)
private fun hooked(window: COpaquePointer) = driver_hooked(window) != 0

private class Host {
    val time = TestTimeSource()
    val clock = SystemFrameClock(hwnd = first, time = time)
    var timer: (() -> Unit)? = null
    var delay = 0
    var calls = 0
    var redraws = 0
    val frames = FrameQueue({ redraws++ }, time) { ms, action ->
        check(timer == null)
        timer = action
        delay = ms
        Cancellation { timer = null }
    }.also { it.install(clock) }

    fun request() = frames.next { calls++ }
    fun fire() {
        time += delay.milliseconds
        checkNotNull(timer)()
    }
    fun complete() {
        driver_finish()
        driver_dispatch()
    }
    fun verify(expected: Int) {
        check(calls == expected && redraws == expected)
    }
    fun close() {
        frames.close()
        if (driver_pending() != 0) complete()
        check(timer == null && driver_live() == 0 && driver_pending() == 0)
        check((0..6).none { hooked(window(it)) })
    }
}

private fun failedReference(): WeakReference<SystemFrameClock> {
    val clock = SystemFrameClock(hwnd = first)
    clock.refresh(requested = true)
    check(!clock.visible)
    return WeakReference(clock)
}

private fun failedOpen() {
    driver_allow(leftPanel, 0)
    driver_visible(leftPanel, 0)
    val ref = failedReference()
    GC.collect()
    check(ref.get() == null) // No orphaned StableRef from the failed open.
    val host = Host()
    host.request()
    val attempts = driver_attempts()
    repeat(100) { host.frames.changed(); host.frames.resumeIfNeeded() }
    check(driver_attempts() == attempts)
    for (ms in listOf(50, 100, 200, 400, 500)) {
        check(host.delay == ms && !host.frames.armed && !hooked(first))
        host.fire()
        host.verify(0)
    }
    driver_allow(leftPanel, 1)
    driver_visible(leftPanel, 1)
    host.fire()
    check(hooked(first) && driver_pending() == 1)
    host.complete()
    host.verify(1)
    check(host.frames.lastSource == FrameSource.DXGI_VBLANK && host.timer == null)
    host.close()
    println("Failed open: owner released, bounded retries, zero hidden callbacks, native recovery")
}

private fun cancellation() {
    driver_allow(leftPanel, 0)
    val host = Host()
    val ticket = host.request()
    check(host.delay == 17)
    driver_visible(leftPanel, 0)
    host.fire() // The fallback discovered a hide before hooks were available.
    check(!host.frames.armed && host.delay == 33)
    val late = checkNotNull(host.timer)
    ticket.cancel()
    val attempts = driver_attempts()
    host.time += 1000.milliseconds
    late()
    host.frames.resumeIfNeeded()
    check(host.timer == null && driver_attempts() == attempts)
    host.request()
    val afterClose = checkNotNull(host.timer)
    host.close()
    afterClose()
    host.verify(0)
    driver_allow(leftPanel, 1)
    driver_visible(leftPanel, 1)
    println("Hidden fallback: no redraw or retry after cancel and close")
}

private fun migration() {
    val host = Host()
    val initial = driver_submissions()
    host.request()
    repeat(100) { index ->
        val target = if (index % 2 == 0) second else first
        val panel = if (target == first) leftPanel else rightPanel
        driver_allow(panel, if (index % 3 == 0) 0 else 1)
        host.clock.attach(target)
        check(hooked(target) == (index % 3 != 0))
        check(driver_submissions() == initial + 1)
    }
    driver_allow(leftPanel, 1)
    driver_allow(rightPanel, 1)
    host.clock.attach(second)
    check(driver_submissions() == initial + 1 && !hooked(first) && hooked(second))
    host.complete()
    host.verify(0)
    host.complete()
    host.verify(1)

    // A notification was already posted before switching away and back to the same HWND.
    host.request()
    driver_finish()
    host.clock.attach(first)
    host.clock.attach(second)
    driver_dispatch()
    host.verify(1)
    host.complete()
    host.verify(1)
    host.complete()
    host.verify(2)

    // Lose the entire new hook chain while a previous wait is still inside the driver.
    host.request()
    driver_allow(leftPanel, 0)
    driver_visible(leftPanel, 0)
    host.clock.attach(first)
    host.complete()
    check(!hooked(first) && !hooked(second) && !host.frames.armed)
    driver_allow(leftPanel, 1)
    driver_visible(leftPanel, 1)
    host.fire()
    host.complete()
    host.verify(3)
    host.request()
    host.close()
    host.verify(3)
    println("100 migrations with partial failures: one outstanding wait, stale notices discarded")
}

private fun reparent() {
    val host = Host()
    host.request()
    driver_parent(leftPanel, rightPanel)
    host.frames.resumeIfNeeded() // Direct host paint, no window message.
    check(hooked(right) && hooked(rightPanel) && !hooked(left))
    driver_retire(left)
    host.complete()
    host.verify(0)
    host.complete()
    host.verify(1)

    driver_parent(first, sibling) // New ancestor, unchanged root.
    driver_move(first)
    check(hooked(sibling) && !hooked(rightPanel) && !hooked(leftPanel))
    driver_parent(first, leftPanel)
    host.request() // Visibility query alone must repair the chain.
    check(!hooked(sibling) && hooked(rightPanel))
    driver_parent(leftPanel, left)
    driver_retire(right) // Old root dies before a paint or a child notification.
    check(hooked(left) && !hooked(right) && !hooked(rightPanel))
    host.complete()
    host.verify(1)
    host.complete()
    host.verify(2)

    host.request()
    driver_parent(first, second) // The wait itself discovers the new hierarchy.
    host.complete()
    host.verify(2)
    check(hooked(second) && !hooked(left))
    host.complete()
    host.verify(3)
    host.close()
    driver_parent(first, leftPanel)
    println("Reparent: direct paint, same root, visibility check, old root teardown and late signal passed")
}

private fun workerFailures() {
    val host = Host()
    driver_accept(0, 1)
    host.request()
    check(driver_pending() == 0)
    host.fire()
    check(host.frames.lastSource == FrameSource.TIMER_UNAVAILABLE)
    driver_accept(1, 0)
    host.request()
    host.complete()
    host.fire()
    check(host.frames.lastSource == FrameSource.TIMER_TIMEOUT)
    driver_accept(1, 1)
    host.request()
    host.complete()
    check(host.frames.lastSource == FrameSource.DXGI_VBLANK)
    host.verify(3)
    host.close()
    println("Worker rejection and lost wake-up: fallback and fresh native signal passed")
}

private fun newOutputAfterFailure() {
    for (duringFallback in listOf(false, true)) {
        val host = Host()
        driver_output(0, 0)
        host.request()
        host.complete()
        check(host.delay == 17)
        if (!duringFallback) host.fire()
        val previous = host.calls
        driver_parent(leftPanel, rightPanel)
        driver_output(1, 1)
        // No paint or window message to notify the queue before its next visibility check.
        if (duringFallback) host.fire() else host.request()
        check(hooked(right) && !hooked(left) && driver_pending() == 1 && host.delay == 80)
        host.verify(previous)
        host.complete()
        host.verify(previous + 1)
        check(host.frames.lastSource == FrameSource.DXGI_VBLANK)
        host.close()
        driver_parent(leftPanel, left)
        driver_output(0, 1)
    }
    println("Silent output migration: request and fallback both discard the previous output's backoff")
}

fun main() {
    failedOpen()
    cancellation()
    migration()
    reparent()
    workerFailures()
    newOutputAfterFailure()
}
