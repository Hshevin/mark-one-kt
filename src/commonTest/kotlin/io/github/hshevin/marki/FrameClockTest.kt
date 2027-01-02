package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/** The display and the timeout advance independently. No sleeps or screen needed. */
internal class FakeFrameClock : FrameClock {
    override val source = FrameSource.GTK_FRAME_CLOCK
    override var visible = true
    override var changed: (() -> Unit)? = null
    override var visibilityRetryMs: Int? = null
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
    private lateinit var display: FakeFrameClock
    private lateinit var time: TestTimeSource
    private lateinit var frames: FrameQueue

    // Kotlin/Native reuses the test instance when the runner repeats a suite.
    @BeforeTest fun reset() {
        delay = 0
        alarm = null
        redraws = 0
        display = FakeFrameClock()
        time = TestTimeSource()
        frames = FrameQueue({ redraws++ }, time) { milliseconds, work ->
            assertNull(alarm)
            delay = milliseconds
            alarm = work
            Cancellation { alarm = null }
        }.also { it.install(display) }
    }

    @Test fun explicitHideDuringDeliverySuppressesVisibilityProbesUntilShown() {
        display.visibilityRetryMs = 25
        var calls = 0
        frames.next { frames.suspended = true }
        frames.next { calls++ }
        display.pulse(1L)
        display.show(false)
        frames.resumeIfNeeded()
        assertNull(alarm)
        assertEquals(0, calls)
        display.show(true)
        assertNull(display.pending)
        frames.suspended = false
        display.pulse(2L)
        assertEquals(1, calls)
    }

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

    @Test fun variableRefreshFollowsTheNextSignalAndAReplacementOutputCanChangeEpoch() {
        val intervals = listOf(2_777_778L, 8_333_333L, 16_666_667L, 41_666_667L, 6_944_444L)
        var timestamp = 0L
        val received = mutableListOf<Long>()
        val callback = { received += frames.lastSignalNanos }
        for (interval in intervals) {
            frames.next(callback)
            assertTrue(delay.milliseconds > interval.nanoseconds)
            time += interval.nanoseconds
            timestamp += interval
            display.pulse(timestamp)
            assertEquals(timestamp, received.last())
        }
        frames.next(callback)
        val old = assertNotNull(display.pending)
        val replacement = FakeFrameClock()
        frames.install(replacement)
        old(timestamp + 1L)
        assertEquals(intervals.size, received.size)
        replacement.pulse(1L)
        assertEquals(1L, received.last())
        assertEquals(intervals.size + 1, redraws)
        assertNull(alarm)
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

    @Test fun aHostPaintCanResumeAMissedShowWithoutReplacingALiveRequest() {
        display.visible = false
        frames.next {}
        frames.resumeIfNeeded()
        assertNull(alarm)
        display.visible = true
        frames.resumeIfNeeded()
        val token = assertNotNull(display.pending)
        val timeout = assertNotNull(alarm)
        frames.resumeIfNeeded()
        assertSame(token, display.pending)
        assertSame(timeout, alarm)
        display.pulse(1L)
        frames.resumeIfNeeded()
        assertEquals(1, redraws)
        assertEquals(1, display.requests)
        assertFalse(frames.armed)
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

    @Test fun ninetySilentRequestsDoNotWaitNinetyFullTimeouts() {
        var elapsed = 0
        repeat(90) {
            frames.next {}
            val late = assertNotNull(display.pending)
            elapsed += delay
            time += delay.milliseconds
            assertNotNull(alarm)()
            late(it + 1L)
            assertEquals(FrameSource.TIMER_TIMEOUT, frames.lastSource)
            assertFalse(frames.armed)
        }
        assertEquals(90, redraws)
        assertTrue(elapsed < 2_000, "Repeated full wait took $elapsed ms")
    }

    @Test fun aSlowOutputRetakesTheClockAfterAMissedFirstRefresh() {
        for (hz in listOf(24, 30, 50)) for (rounded in listOf(17, 31)) {
            val source = FakeFrameClock()
            var now = 0L
            var deadline = 0L
            var timer: (() -> Unit)? = null
            var native = 0
            var fallback = 0
            val queue = FrameQueue({}, time) { ms, work ->
                assertNull(timer)
                deadline = now + (if (ms == 17) rounded else ms) * 1_000_000L
                timer = work
                Cancellation { timer = null }
            }
            queue.install(source)
            fun request() {
                queue.next {
                    if (queue.lastSource == source.source) native++ else fallback++
                    request()
                }
            }
            fun advance(to: Long) {
                time += (to - now).nanoseconds
                now = to
            }
            request()
            // A driver has one in-flight wait. Its completion still belongs to the old
            // request if a timer won before that wait finished.
            repeat(120) { index ->
                val completion = assertNotNull(source.pending)
                val at = 100_000_000L + index * (1_000_000_000L / hz)
                while (deadline < at) {
                    advance(deadline)
                    assertNotNull(timer)()
                }
                advance(at)
                if (completion === source.pending) source.pulse(now) else completion(now)
            }
            assertTrue(fallback > 0)
            assertTrue(native >= 90, "Only $native of 120 signals at $hz Hz with a $rounded ms fallback")
            assertEquals(source.source, queue.lastSource)
            queue.close()
            assertNull(timer)
        }
    }

    @Test fun reducedMotionReleasesTheLastLiveRegionAndManualPlaybackNeverArmsTheDisplay() {
        val output = FakeFrameClock()
        val surface = Surface(object : SurfacePeer {
            override fun redraw() { redraws++ }
            override fun copy(text: String) = false
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
        }, object : SurfaceContent {})
        surface.installFrameClock(output)
        var now = 0L
        val clock = MotionClock { now }
        val live = listOf(UiState(surface, "left"), UiState(surface, "right"))
        for (region in live) region.transitions!!.clock = clock
        val manual = UiState(clock, surface, "manual")
        val box = Rect(0.0, 0.0, 240.0, 120.0)
        fun paint(on: Boolean, reduced: Boolean = false) = surface.frame(1.0) { hits, over, down ->
            val scene = Scene(TestCanvas(), palette, 1.0, hits, over, down)
            for (state in live + manual) {
                val theme = Theme(false, motion = Motion(reduced = reduced && state !== manual))
                state.paint(scene, box, theme) { motion.value("x", if (on) 20.0 else 0.0, tween(180)) }
            }
        }
        try {
            paint(false)
            assertEquals(0, output.requests)
            paint(true)
            paint(true)
            assertEquals(1, output.requests)
            now += 10
            output.pulse(10_000_000L)
            assertEquals(1, redraws)
            paint(true)
            val stale = assertNotNull(output.pending)
            paint(true, reduced = true)
            assertNull(output.pending)
            assertFalse(surface.frames.armed)
            stale(30_000_000L)
            assertEquals(1, redraws)
            now += 20
            paint(false, reduced = true)
            assertEquals(2, output.requests)
        } finally { surface.close() }
        assertTrue(output.closed)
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
