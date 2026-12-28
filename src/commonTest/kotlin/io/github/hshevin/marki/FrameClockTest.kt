package io.github.hshevin.marki

import kotlin.test.*
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/** The display and the timeout advance independently. No sleeps or screen needed. */
internal class FakeFrameClock : FrameClock {
    override val source = FrameSource.GTK_FRAME_CLOCK
    override var visible = true
    override var changed: (() -> Unit)? = null
    var available = true
    var requests = 0
    var closed = false
    var pending: ((Long) -> Unit)? = null
    override fun request(ready: (Long) -> Unit): Boolean {
        check(!closed && visible && pending == null)
        requests++
        if (!available) return false
        pending = ready
        return true
    }
    fun pulse(nanos: Long) {
        val action = checkNotNull(pending)
        pending = null
        action(nanos)
    }
    fun show(value: Boolean) {
        visible = value
        changed?.invoke()
    }
    override fun cancel() { pending = null }
    override fun close() {
        check(!closed && pending == null)
        closed = true
    }
}

class FrameClockTest {
    private var delay = 0
    private var alarm: (() -> Unit)? = null
    private var redraws = 0
    private val display = FakeFrameClock()
    private val time = TestTimeSource()
    private val frames = FrameQueue({ redraws++ }, time) { milliseconds, work ->
        assertNull(alarm)
        delay = milliseconds
        alarm = work
        Cancellation { alarm = null }
    }.also { it.install(display) }

    @Test fun oneSignalForAllRegionsAndOneCallPerCallback() {
        val calls = mutableListOf<String>()
        val first = { calls += "left" }
        val another = { calls += "right" }
        val ticket = frames.next(first)
        frames.next(first)
        frames.next(another)
        assertEquals(1, display.requests)
        val staleAlarm = assertNotNull(alarm)
        display.pulse(100_000_000L)
        staleAlarm()
        assertEquals(listOf("left", "right"), calls)
        assertEquals(1, redraws)
        assertNull(alarm)
        assertNull(display.pending)
        frames.next(first)
        ticket.cancel()
        display.pulse(102_777_778L)
        assertEquals(listOf("left", "right", "left"), calls)
        assertEquals(2, redraws)
        assertEquals(102_777_778L, frames.lastSignalNanos)
    }

    @Test fun callbackCanCancelAnotherAndRequestItselfForAnotherRefresh() {
        lateinit var sibling: Cancellation
        lateinit var action: () -> Unit
        var count = 0
        action = {
            sibling.cancel()
            if (++count == 1) {
                frames.next(action)
                frames.next(action)
            }
        }
        frames.next(action)
        sibling = frames.next { fail("Cancelled during dispatch") }
        display.pulse(1_000_000L)
        assertEquals(1, count)
        assertEquals(2, display.requests)
        val watchdog = alarm
        display.pulse(1_000_000L)
        display.pulse(999_000L)
        assertSame(watchdog, alarm)
        assertEquals(1, count)
        display.pulse(35_000_000L)
        assertEquals(2, count)
        assertEquals(2, redraws)
        assertFalse(frames.armed)
    }

    @Test fun cancellingTheLastRequestDisarmsBothSourcesAndIgnoresLateSignals() {
        val first = frames.next { fail() }
        val last = frames.next { fail() }
        first.cancel()
        val stale = assertNotNull(display.pending)
        val staleAlarm = assertNotNull(alarm)
        last.cancel()
        last.cancel()
        assertNull(alarm)
        assertNull(display.pending)
        frames.next {}
        stale(100L)
        staleAlarm()
        assertEquals(0, redraws)
        display.pulse(200L)
        assertEquals(1, redraws)
    }

    @Test fun hidingSuspendsOutstandingWorkUntilRestoreAndOutputChangesReplaceTheWait() {
        frames.next {}
        val stale = assertNotNull(display.pending)
        display.show(false)
        assertNull(alarm)
        assertNull(display.pending)
        frames.next {}
        assertEquals(1, display.requests)
        stale(100L)
        display.show(true)
        val oldOutput = assertNotNull(display.pending)
        display.changed?.invoke()
        oldOutput(101L)
        assertEquals(0, redraws)
        display.pulse(2L)
        assertEquals(1, redraws)
        assertNull(display.pending)
        display.show(false)
        display.show(true)
        assertEquals(3, display.requests)
    }

    @Test fun hiddenAtDeliveryNeverSpendsTheRequestOnAFallbackFrame() {
        frames.next {}
        display.visible = false
        assertNotNull(alarm)()
        assertEquals(0, redraws)
        assertFalse(frames.armed)
        display.show(true)
        display.pulse(42L)
        assertEquals(1, redraws)
    }

    @Test fun watchdogIsDistinctFromUnavailableAndRealSignalsWinAgainAfterRecovery() {
        frames.next {}
        val timeout = delay
        val late = assertNotNull(display.pending)
        assertNotNull(alarm)()
        assertEquals(FrameSource.TIMER_TIMEOUT, frames.lastSource)
        assertEquals(0L, frames.lastSignalNanos)
        frames.next {}
        assertTrue(delay < timeout)
        late(10L)
        assertEquals(1, redraws)
        display.pulse(20L)
        assertEquals(display.source, frames.lastSource)
        frames.next {}
        assertEquals(timeout, delay)
        display.pulse(0L)
        assertEquals(2, redraws)
        assertTrue(delay < timeout)
        assertNotNull(alarm)()
        assertEquals(FrameSource.TIMER_UNAVAILABLE, frames.lastSource)
        time += 1.seconds
        display.available = false
        frames.next {}
        assertTrue(delay < timeout)
        assertNotNull(alarm)()
        assertEquals(4, redraws)
        assertEquals(FrameSource.TIMER_UNAVAILABLE, frames.lastSource)
    }

    @Test fun failedWaitBacksOffWithoutCreatingAnIdleTimerOrDelayingANewOutput() {
        frames.next {}
        display.pulse(0L)
        assertNotNull(alarm)()
        repeat(5) {
            frames.next {}
            assertNotNull(alarm)()
        }
        assertEquals(1, display.requests)
        assertNull(alarm)
        time += 1.seconds
        frames.next {}
        assertEquals(2, display.requests)
        display.pulse(0L)
        display.changed?.invoke()
        assertEquals(3, display.requests)
        display.pulse(7L)
        assertEquals(display.source, frames.lastSource)
        assertNull(alarm)
    }

    @Test fun movingTheViewAndClosingInsideACallbackRetireEveryOldTicket() {
        val replacement = FakeFrameClock()
        frames.next {
            frames.next { fail("New group leaked") }
            frames.close()
        }
        frames.next { fail("Rest of the group survived close") }
        val late = assertNotNull(display.pending)
        frames.install(replacement)
        assertTrue(display.closed)
        late(1L)
        assertEquals(0, redraws)
        replacement.pulse(2L)
        frames.next { fail() }.cancel()
        frames.close()
        assertTrue(replacement.closed)
        assertNull(alarm)
        assertEquals(0, redraws)
    }
}
