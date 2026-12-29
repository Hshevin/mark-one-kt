@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class, kotlin.native.concurrent.ObsoleteWorkersApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.concurrent.atomics.AtomicReference
import kotlin.native.concurrent.Worker
import kotlin.test.*
import kotlin.time.TimeSource

class StateThreadTest {
    private val jobs = SerialQueue("observation-tests")
    private fun <T> onWorker(block: () -> T): Result<T> {
        val main = Worker.current.id
        val completed = AtomicReference<Result<T>?>(null)
        jobs.post {
            completed.store(runCatching {
                assertNotEquals(main, Worker.current.id, "a real worker thread is required")
                block()
            })
        }
        val start = TimeSource.Monotonic.markNow()
        while (completed.load() == null && start.elapsedNow().inWholeSeconds < 10)
            Worker.current.park(1_000, process = false)
        return checkNotNull(completed.load())
    }

    private fun host() = Surface(object : SurfacePeer {
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? = null
        override fun copy(text: String) = false
    }, object : SurfaceContent {})

    @Test fun workersCannotChangeBoundStateOrNotifyItsView() {
        val surface = host()
        val ui = UiState(surface)
        val number = stateOf(0)
        val theme = Theme(false)
        try {
            surface.frame(1.0) { h, o, p ->
                val scene = Scene(MeasuredCanvas(), theme.palette.colors(), 1.0, h, o, p)
                val bounds = Rect(0.0, 0.0, 300.0, 200.0)
                surface.describe(scene, bounds) {
                    ui.paint(scene, bounds, theme) { text("n", "Value ${number.value}") }
                }
            }
            val revision = number.revision
            assertFalse(surface.needsFrame)
            assertIs<IllegalStateException>(onWorker { number.value = 1 }.exceptionOrNull())
            assertIs<IllegalStateException>(onWorker { number.value = 0 }.exceptionOrNull())
            assertEquals(0, number.value)
            assertEquals(revision, number.revision)
            assertFalse(surface.needsFrame)
            number.value = 1
            assertTrue(surface.needsFrame)
        } finally { ui.clear(); surface.close() }
    }

    @Test fun theLastObserverReleasesTheValueForAWorkerOrAnotherHost() {
        val number = onWorker { stateOf(3).also { it.value = 4 } }.getOrThrow()
        val first = host()
        val second = host()
        val left = UiObservation(first)
        val right = UiObservation(second)
        try {
            assertEquals(4, left.observe { number.value })
            assertEquals(4, right.observe { number.value })
            left.clear()
            assertIs<IllegalStateException>(onWorker { number.value = 6 }.exceptionOrNull())
            assertEquals(4, number.value)
            second.close()
            onWorker { number.value = 7 }.getOrThrow()
            assertEquals(7, left.observe { number.value })
            left.observe { Unit }
            onWorker { number.value = 8 }.getOrThrow()
            assertEquals(8, number.value)
        } finally { first.close(); second.close() }
    }

    @Test fun firstReadIsProtectedEvenBeforeCommitAndAFailedPassReleasesNewValues() {
        val surface = host()
        val observation = UiObservation(surface)
        val subscribed = stateOf(1)
        val new = stateOf(2)
        try {
            observation.observe { subscribed.value }
            assertFailsWith<IllegalArgumentException> {
                observation.observe {
                    new.value
                    assertIs<IllegalStateException>(onWorker { new.value = 3 }.exceptionOrNull())
                    throw IllegalArgumentException("reject frame")
                }
            }
            assertEquals(2, new.value)
            onWorker { new.value = 4 }.getOrThrow()
            assertIs<IllegalStateException>(onWorker { subscribed.value++ }.exceptionOrNull())
            assertIs<IllegalStateException>(onWorker { observation.clear() }.exceptionOrNull())
            assertIs<IllegalStateException>(onWorker { observation.observe { new.value } }.exceptionOrNull())
            assertEquals(1, subscribed.observerCount)
            assertEquals(0, new.observerCount)
            assertFalse(surface.needsFrame)
        } finally { surface.close() }
    }
}
