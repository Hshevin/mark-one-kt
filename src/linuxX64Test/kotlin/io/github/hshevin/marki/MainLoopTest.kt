@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.marki_gtk_iteration
import kotlinx.cinterop.toKString
import platform.posix.getenv
import platform.posix.pthread_self
import platform.posix.setenv
import platform.posix.unsetenv
import platform.posix.usleep
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The GLib default context needs no display or GTK window. */
class MainLoopTest {
    @Test fun deferredCollectionPressUsesOnlyTheNewlyPublishedFocus() {
        io.github.hshevin.marki.design.CollectionKeyboardTest().queued(::pumpUntil)
    }

    @Test fun animationsAcrossRegionsShareATickAndStopAtRest() {
        io.github.hshevin.marki.design.AnimationLoopTest().run(::pumpUntil)
    }

    @Test fun observedWritesShareOneRequestAndStopAtClose() {
        io.github.hshevin.marki.design.ObservationTest().coalesces(::pumpUntil)
    }

    @Test fun borrowedAndStandaloneBindingsShareOneModalSession() {
        WindowTest().parentDialogs(::pumpUntil)
    }

    @Test fun printingProtectsTheModalSessionAndLateResults() {
        WindowTest().printCallbacks(::pumpUntil)
    }

    @Test fun pickerYieldsToTheSystemAndDropsStaleRequests() {
        WindowTest().pickerCallbacks(::pumpUntil)
    }

    @Test fun aLaterModelCorrectionCanStillRecoverAfterATimerUpdate() {
        FrameRecoveryTest().anUnrelatedChangeCannotConsumeRecovery(::pumpUntil)
    }

    @Test fun plainModelAndExplicitInvalidationGetOneDeferredFullRetry() {
        FrameRecoveryTest().plainInvalidationRetriesOnce(::pumpUntil)
    }

    @Test fun localStateRejectsRetiredCompletions() {
        io.github.hshevin.marki.design.LocalStateTest().aQueuedCompletionCannotInvalidateAReplacement(::pumpUntil)
    }

    @Test fun delayedHintsFollowTheLiveTargetAndNeverTakeInput() {
        SemanticsTest().delayedHint(::pumpUntil)
    }

    @Test fun deferredActionsRequireTheSameLiveTargetOnTheNextTurn() {
        SemanticsTest().deferredActions(::pumpUntil)
    }

    private fun pumpUntil(done: () -> Boolean) {
        val start = TimeSource.Monotonic.markNow()
        while (!done()) {
            if (start.elapsedNow() > 5.seconds) fail("GLib did not deliver the main-loop callback")
            if (marki_gtk_iteration() == 0) usleep(1000u)
        }
    }

    @Test fun workerAndNestedPostsAlwaysUseALaterTurnOnThePumpingThread() {
        MainLoop.start()
        val main = pthread_self()
        val events = mutableListOf<String>()
        val worker = SerialQueue("test-submit")
        val sender = worker.run {
            MainLoop.post {
                events += if (pthread_self() == main) "UI" else "worker"
                MainLoop.post { events += "nested" }
                events += "returned"
            }
            pthread_self()
        }
        assertNotEquals(main, sender)
        assertTrue(events.isEmpty())
        pumpUntil { events.size >= 3 }
        assertEquals(listOf("UI", "returned", "nested"), events)
    }

    @Test fun zeroDelayCanBeCancelledBeforeDispatchAndFromItsOwnCallback() {
        MainLoop.start()
        var count = 0
        assertFailsWith<IllegalArgumentException> { MainLoop.after(-1) {} }
        val skipped = MainLoop.after(0) { count += 100 }
        skipped.cancel()
        skipped.cancel()
        assertEquals(0, marki_gtk_iteration(), "Cancellation must remove the native source")
        lateinit var active: Cancellation
        active = MainLoop.after(0) {
            count++
            active.cancel()
        }
        assertEquals(0, count)
        pumpUntil { count != 0 }
        active.cancel()
        assertEquals(0, marki_gtk_iteration())
        assertEquals(1, count)
    }

    private class Target(val action: () -> Unit) {
        fun run() = action()
    }

    private fun schedule(delay: Int, action: () -> Unit): Pair<Cancellation, WeakReference<Target>> {
        val target = Target(action)
        return MainLoop.after(delay, target::run) to WeakReference(target)
    }

    @Test fun neitherCancelledNorDeliveredCallbackRetainsItsOwner() {
        MainLoop.start()
        var count = 0
        val (pending, removed) = schedule(60_000) { count += 100 }
        val (finished, fired) = schedule(5) { count++ }
        pending.cancel()
        pumpUntil { count != 0 }
        GC.collect()
        assertNull(removed.get())
        assertNull(fired.get())
        // Keep both tickets alive through the collection.
        pending.cancel()
        finished.cancel()
        assertEquals(1, count)
    }

    private fun closedSurface(calls: MutableList<String>): Pair<Cancellation, WeakReference<Surface>> {
        val surface = Surface(object : SurfacePeer {
            override fun redraw() {}
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
            override fun copy(text: String) = false
        }, object : SurfaceContent {})
        val ticket = surface.after(60_000) { surface.invalidate() }
        surface.after(0) { calls += "timer" }
        surface.post { calls += "post" }
        surface.close()
        return ticket to WeakReference(surface)
    }

    @Test fun closingSurfaceRemovesTimersAndIgnoresQueuedPosts() {
        val calls = mutableListOf<String>()
        val (ticket, surface) = closedSurface(calls)
        MainLoop.post { calls += "done" }
        pumpUntil { "done" in calls }
        assertEquals(listOf("done"), calls)
        GC.collect()
        assertNull(surface.get())
        ticket.cancel()
    }

    private fun failAfterFactory(calls: MutableList<String>): WeakReference<Window> {
        var ref: WeakReference<Window>? = null
        val failure = assertFailsWith<IllegalStateException> {
            withSystemWindow(options, { window ->
                calls += "factory"
                ref = WeakReference(window)
                window.post { calls += "post" }
                window.after(0) { calls += "timer" }
                window.after(60_000) { window.invalidate() }
                object : WindowContent {
                    override fun paint(scene: Scene, bounds: Rect) = fail("No native window")
                    override fun closed() { calls += "closed" }
                }
            }) { _, _ -> fail("GTK unexpectedly found a display") }
        }
        assertEquals("Cannot create a desktop window", failure.message)
        return assertNotNull(ref)
    }

    @Test fun failedNativeWindowCreationClosesFactoryContentBeforeTheNextTurn() {
        // Exercise gtk_init_check without connecting to a real desktop, including on a developer machine.
        val old = listOf("GDK_BACKEND", "DISPLAY").associateWith { getenv(it)?.toKString() }
        val calls = mutableListOf<String>()
        val window = try {
            setenv("GDK_BACKEND", "x11", 1)
            unsetenv("DISPLAY")
            failAfterFactory(calls)
        } finally {
            for ((name, value) in old) if (value == null) unsetenv(name) else setenv(name, value, 1)
        }
        MainLoop.post { calls += "done" }
        pumpUntil { "done" in calls }
        assertEquals(listOf("factory", "closed", "done"), calls)
        GC.collect()
        assertNull(window.get())
    }
}
