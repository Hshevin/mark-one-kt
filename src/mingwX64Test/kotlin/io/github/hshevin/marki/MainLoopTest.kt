@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.native.runtime.NativeRuntimeApi::class,
    kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*
import platform.windows.*

class MainLoopTest {
    @Test fun deferredCollectionPressUsesOnlyTheNewlyPublishedFocus() {
        val window = start()
        io.github.hshevin.marki.design.CollectionKeyboardTest().queued { done ->
            while (!done()) dispatch(take(window, WM_APP))
        }
    }

    @Test fun animationsAcrossRegionsShareATickAndStopAtRest() {
        val window = start()
        io.github.hshevin.marki.design.AnimationLoopTest().run { done ->
            while (!done()) dispatch(take(window, WM_TIMER))
        }
    }

    @Test fun observedWritesShareOneRequestAndStopAtClose() {
        val window = start()
        io.github.hshevin.marki.design.ObservationTest().coalesces { done ->
            while (!done()) dispatch(take(window, WM_APP))
        }
    }

    @Test fun borrowedAndStandaloneBindingsShareOneModalSession() {
        val window = start()
        WindowTest().parentDialogs { done ->
            while (!done()) dispatch(take(window, WM_APP))
        }
    }

    @Test fun printingProtectsTheModalSessionAndLateResults() {
        val window = start()
        WindowTest().printCallbacks { done ->
            while (!done()) dispatch(take(window, WM_APP))
        }
    }

    @Test fun pickerYieldsToTheSystemAndDropsStaleRequests() {
        val window = start()
        WindowTest().pickerCallbacks { done ->
            while (!done()) dispatch(take(window, WM_APP))
        }
    }

    @Test fun aLaterModelCorrectionCanStillRecoverAfterATimerUpdate() {
        val window = start()
        FrameRecoveryTest().anUnrelatedChangeCannotConsumeRecovery { done ->
            while (!done()) dispatch(take(window, WM_TIMER))
        }
    }

    @Test fun plainModelAndExplicitInvalidationGetOneDeferredFullRetry() {
        val window = start()
        FrameRecoveryTest().plainInvalidationRetriesOnce { done ->
            while (!done()) dispatch(take(window, WM_TIMER))
        }
    }

    @Test fun localStateRejectsRetiredCompletions() {
        val window = start()
        io.github.hshevin.marki.design.LocalStateTest().aQueuedCompletionCannotInvalidateAReplacement { done ->
            while (!done()) dispatch(take(window, WM_APP))
        }
    }

    @Test fun delayedHintsFollowTheLiveTargetAndNeverTakeInput() {
        val window = start()
        SemanticsTest().delayedHint { done ->
            while (!done()) dispatch(take(window, WM_TIMER))
        }
    }

    @Test fun deferredActionsRequireTheSameLiveTargetOnTheNextTurn() {
        val window = start()
        SemanticsTest().deferredActions { done ->
            while (!done()) dispatch(take(window, WM_APP))
        }
    }

    // Remove a real message now, then let the test decide when it is safe to dispatch.
    private fun take(window: HWND?, kind: Int): CValue<MSG> = memScoped {
        val msg = alloc<MSG>()
        val end = GetTickCount64() + 5_000uL
        while (PeekMessageW(msg.ptr, window, kind.toUInt(), kind.toUInt(), PM_REMOVE.toUInt()) == 0) {
            if (GetTickCount64() >= end) fail("No message $kind arrived")
            Sleep(1u)
        }
        msg.readValue()
    }

    private fun dispatch(msg: CValue<MSG>) = memScoped { DispatchMessageW(msg.ptr) }

    private fun start(): HWND {
        MainLoop.start()
        MainLoop.start()
        var ready = false
        MainLoop.post { ready = true }
        assertFalse(ready)
        // A window closed by an earlier test can still have a discarded post ahead of us.
        var msg: CValue<MSG>
        do {
            msg = take(null, WM_APP)
            dispatch(msg)
        } while (!ready)
        return assertNotNull(msg.useContents { hwnd })
    }

    @Test fun postingFromAWorkerAndFromACallbackAlwaysUsesTheSameApplicationLoop() {
        val window = start()
        val ui = GetCurrentThreadId()
        val calls = mutableListOf<Pair<Int, UInt>>()
        val worker = SerialQueue("posting")
        worker.run {
            check(!MainLoop.isMainThread)
            MainLoop.post {
                calls += 1 to GetCurrentThreadId()
                MainLoop.post { calls += 3 to GetCurrentThreadId() }
            }
        }
        MainLoop.post { calls += 2 to GetCurrentThreadId() }
        assertTrue(calls.isEmpty())
        // An unrelated message may not take a task from the FIFO.
        SendMessageW(window, WM_APP.toUInt(), 42uL, 1L)
        assertTrue(calls.isEmpty())
        repeat(3) {
            dispatch(take(window, WM_APP))
            assertEquals(it + 1, calls.size)
        }
        assertEquals(listOf(1 to ui, 2 to ui, 3 to ui), calls)
    }

    @Test fun aQueuedTimerCannotRunAfterCancellationOrFireItsSuccessor() {
        val window = start()
        val calls = mutableListOf<String>()
        val old = MainLoop.after(0) { calls += "old" }
        val pending = take(window, WM_TIMER)
        SerialQueue("cancel").run { MainLoop.post(old::cancel) }
        dispatch(take(window, WM_APP))
        old.cancel()
        lateinit var next: Cancellation
        next = MainLoop.after(0) {
            calls += "next"
            next.cancel()
        }
        dispatch(pending)
        assertTrue(calls.isEmpty())
        val current = take(window, WM_TIMER)
        dispatch(current)
        dispatch(current)
        next.cancel()
        assertEquals(listOf("next"), calls)
    }

    private class Owner { var runs = 0 }

    private fun schedule(surface: Surface): Pair<WeakReference<Owner>, Cancellation> {
        val owner = Owner()
        return WeakReference(owner) to surface.after(60_000) { owner.runs++ }
    }

    @Test fun closingAnEmbeddedViewDropsPendingWorkAndReleasesACapturedOwner() {
        val loop = start()
        val parent = assertNotNull(CreateWindowExW(0u, "STATIC", "", WS_POPUP.toUInt(),
            0, 0, 160, 120, null, null, GetModuleHandleW(null), null))
        val surface = WinView(parent, object : SurfaceContent {}) {}.surface
        try {
            var runs = 0
            val (owner, token) = schedule(surface)
            surface.after(0) { runs++ }
            surface.post { runs++ }
            val timer = take(loop, WM_TIMER)
            surface.close()
            dispatch(timer)
            dispatch(take(loop, WM_APP))
            assertEquals(0, runs)
            GC.collect()
            assertNull(owner.get())
            token.cancel()
            token.cancel()
        } finally {
            surface.close()
            DestroyWindow(parent)
        }
    }
}
