@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class,
    kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.autoreleasepool
import platform.Foundation.*
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*

class MainLoopTest {
    @Test fun deferredCollectionPressUsesOnlyTheNewlyPublishedFocus() {
        io.github.hshevin.marki.design.CollectionKeyboardTest().queued(::pump)
    }

    @Test fun animationsAcrossRegionsShareATickAndStopAtRest() {
        io.github.hshevin.marki.design.AnimationLoopTest().run(::pump)
    }

    @Test fun observedWritesShareOneRequestAndStopAtClose() {
        io.github.hshevin.marki.design.ObservationTest().coalesces(::pump)
    }

    @Test fun borrowedAndStandaloneBindingsShareOneModalSession() {
        WindowTest().parentDialogs(::pump)
    }

    @Test fun printingProtectsTheModalSessionAndLateResults() {
        WindowTest().printCallbacks(::pump)
    }

    @Test fun pickerYieldsToTheSystemAndDropsStaleRequests() {
        WindowTest().pickerCallbacks(::pump)
    }

    @Test fun changingAnotherEmbeddedFieldWaitsForItsCurrentLayout() {
        SemanticsTest().deferredTextChange(::pump)
    }

    @Test fun aLaterModelCorrectionCanStillRecoverAfterATimerUpdate() {
        FrameRecoveryTest().anUnrelatedChangeCannotConsumeRecovery(::pump)
    }

    @Test fun plainModelAndExplicitInvalidationGetOneDeferredFullRetry() {
        FrameRecoveryTest().plainInvalidationRetriesOnce(::pump)
    }

    @Test fun localStateRejectsRetiredCompletions() {
        io.github.hshevin.marki.design.LocalStateTest().aQueuedCompletionCannotInvalidateAReplacement(::pump)
    }

    @Test fun delayedHintsFollowTheLiveTargetAndNeverTakeInput() {
        SemanticsTest().delayedHint(::pump)
    }

    @Test fun deferredActionsRequireTheSameLiveTargetOnTheNextTurn() {
        SemanticsTest().deferredActions(::pump)
    }

    private fun pump(done: () -> Boolean) {
        val deadline = NSDate.dateWithTimeIntervalSinceNow(3.0)
        while (!done() && deadline.timeIntervalSinceNow > 0) autoreleasepool {
            NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01))
        }
        assertTrue(done())
    }

    @Test fun postingFromTheUIAndABackgroundQueueAlwaysEnqueuesWork() {
        MainLoop.start()
        val calls = mutableListOf<Pair<Int, Boolean>>()
        val queue = SerialQueue("posted work")
        MainLoop.post {
            calls += 1 to NSThread.isMainThread
            MainLoop.post { calls += 3 to NSThread.isMainThread }
        }
        queue.post {
            val worker = !NSThread.isMainThread
            MainLoop.post { calls += 2 to (worker && NSThread.isMainThread) }
        }
        queue.run { Unit }
        assertTrue(calls.isEmpty())
        pump { calls.size == 3 }
        assertEquals(listOf(1 to true, 2 to true, 3 to true), calls)
    }

    @Test fun cancellingAnImmediateTimerCannotAffectItsSuccessor() {
        MainLoop.start()
        val calls = mutableListOf<String>()
        val first = MainLoop.after(0) { calls += "cancelled" }
        first.cancel()
        first.cancel()
        lateinit var next: Cancellation
        next = MainLoop.after(0) {
            calls += if (NSThread.isMainThread) "next" else "wrong thread"
            next.cancel()
        }
        assertTrue(calls.isEmpty())
        pump { calls.isNotEmpty() }
        next.cancel()
        var done = false
        MainLoop.after(10) { done = true }
        pump { done }
        assertEquals(listOf("next"), calls)
    }

    @Test fun detachingAnEmbeddedViewDropsBothPostedWorkAndPendingTimers() {
        val view = MacView(NSMakeRect(0.0, 0.0, 100.0, 100.0))
        val surface = view.attach(object : SurfaceContent {}) { _, _, _ -> }
        var calls = 0
        surface.post { calls++ }
        surface.after(0) { calls++ }
        view.detach()
        var done = false
        MainLoop.after(10) { done = true }
        pump { done }
        assertEquals(0, calls)
    }

    private class Owner { var calls = 0 }

    private fun delayed(milliseconds: Int): Pair<WeakReference<Owner>, Cancellation> {
        val owner = Owner()
        return WeakReference(owner) to MainLoop.after(milliseconds) { owner.calls++ }
    }

    @Test fun retainingAFinishedOrCancelledTimerDoesNotKeepItsCallbackAlive() {
        MainLoop.start()
        val (cancelled, first) = autoreleasepool { delayed(60_000) }
        first.cancel()
        GC.collect()
        assertNull(cancelled.get())
        val (finished, next) = autoreleasepool { delayed(0) }
        var done = false
        MainLoop.after(10) { done = true }
        pump { done }
        GC.collect()
        assertNull(finished.get())
        first.cancel()
        next.cancel()
    }
}
