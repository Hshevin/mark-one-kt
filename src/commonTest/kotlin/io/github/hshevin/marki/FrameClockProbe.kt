package io.github.hshevin.marki

import kotlin.test.*
import kotlin.time.TimeSource

/** Record in memory. Printing from the callback would distort high-refresh measurements. */
internal class FrameClockProbe(
    private val pump: (() -> Boolean) -> Unit,
    private val isUI: () -> Boolean,
) : WindowContent {
    val options = WindowOptions("org.marki.frameclock", "MarkI frame probe", 240, 120, 120, 80) { palette }
    private var paints = 0
    private var calls = 0
    private var wrongThread = false

    override fun paint(scene: Scene, bounds: Rect) {
        paints++
        scene.fill(bounds, Rgba(25, 34, 44))
        scene.fill(Rect(0.0, 0.0, bounds.w * (calls % 90) / 90, 6.0), Rgba(116, 213, 201))
    }

    fun pause(milliseconds: Int = 130) {
        var done = false
        MainLoop.after(milliseconds) { done = true }
        pump { done }
    }

    private data class Sample(val source: FrameSource?, val native: Long, val ui: Long, val paints: Int)

    fun record(surface: Surface, expected: FrameSource, requireSignal: Boolean = false, count: Int = 90) {
        val samples = ArrayList<Sample>(count)
        val start = TimeSource.Monotonic.markNow()
        val frames = surface.frames
        var siblings = 0
        val sibling: () -> Unit = { siblings++ }
        lateinit var receive: () -> Unit
        fun request() {
            surface.nextFrame(receive)
            surface.nextFrame(receive)
            surface.nextFrame(sibling)
        }
        receive = {
            wrongThread = wrongThread || !isUI()
            calls++
            samples += Sample(frames.lastSource, frames.lastSignalNanos, start.elapsedNow().inWholeNanoseconds, paints)
            if (calls < count) request()
        }
        println("frame-start expected=$expected target=$count paints=$paints")
        request()
        try {
            pump { calls >= count }
        } finally {
            for ((i, s) in samples.withIndex()) {
                val delta = if (i == 0) 0 else s.ui - samples[i - 1].ui
                println("frame index=$i source=${s.source} signal_ns=${s.native} ui_ns=${s.ui} delta_ns=$delta paints=${s.paints}")
            }
            val native = samples.count { it.source == expected }
            val timeout = samples.count { it.source == FrameSource.TIMER_TIMEOUT }
            println("frame-summary expected=$expected signal=${if (native == 0) "NONE" else "RECEIVED"} " +
                "native=$native timeout=$timeout unavailable=${calls - native - timeout} calls=$calls siblings=$siblings " +
                "paints=$paints armed=${frames.armed} elapsed_ns=${start.elapsedNow().inWholeNanoseconds}")
        }
        assertEquals(count, calls)
        assertEquals(count, siblings)
        assertFalse(wrongThread)
        assertFalse(frames.armed)
        var previous = 0L
        var lastUI = 0L
        for (s in samples) {
            assertTrue(s.ui >= lastUI)
            lastUI = s.ui
            if (s.source == expected) {
                assertTrue(s.native > previous)
                previous = s.native
            } else {
                assertTrue(s.source == FrameSource.TIMER_TIMEOUT || s.source == FrameSource.TIMER_UNAVAILABLE)
                assertEquals(0L, s.native)
            }
        }
        if (requireSignal) assertTrue(previous > 0L, "No $expected callback")
        val cancelled = surface.nextFrame { calls++ }
        cancelled.cancel()
        pause()
        assertEquals(count, calls)
        assertFalse(frames.armed)
        println("frame-idle cancelled=1 extra_callbacks=${calls - count} armed=${frames.armed}")
    }

    fun suspended(surface: Surface, state: String, hide: () -> Unit, restore: () -> Unit) {
        var received = 0
        hide()
        surface.nextFrame { received++ }
        pause()
        assertEquals(0, received, "Unexpected frame while $state")
        assertFalse(surface.frames.armed)
        restore()
        pump { received != 0 }
        assertEquals(1, received)
        assertFalse(surface.frames.armed)
        println("frame-resume state=$state suspended_callbacks=0 restored=$received source=${surface.frames.lastSource}")
    }

    fun noSignal(surface: Surface) {
        val silent = FakeFrameClock()
        surface.installFrameClock(silent)
        var fired = 0
        val start = TimeSource.Monotonic.markNow()
        surface.nextFrame { fired++ }
        val stale = assertNotNull(silent.pending)
        pump { fired > 0 }
        val elapsed = start.elapsedNow().inWholeNanoseconds
        stale(123)
        assertEquals(FrameSource.TIMER_TIMEOUT, surface.frames.lastSource)
        assertEquals(1, fired)
        assertFalse(surface.frames.armed)
        println("frame-fallback injected=silent source=${surface.frames.lastSource} elapsed_ns=$elapsed calls=$fired")
    }
}
