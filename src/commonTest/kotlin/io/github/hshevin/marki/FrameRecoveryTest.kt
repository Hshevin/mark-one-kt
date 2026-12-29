package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import kotlin.test.*

class FrameRecoveryTest {
    private class Peer : SurfacePeer {
        var redraws = 0
        var visible = true
        override fun redraw() { redraws++ }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? = null
        override fun showEditor(visible: Boolean) { this.visible = visible }
        override fun copy(text: String) = false
    }

    @Test fun synchronousCallersCanCatchDeclarationFailuresAndErrorsRemainFatal() {
        val surface = Surface(Peer(), object : SurfaceContent {})
        val failure = IllegalArgumentException("duplicate")
        val fatal = AssertionError("fatal")
        try {
            assertSame(failure, assertFailsWith<IllegalArgumentException> {
                surface.frame(1.0) { _, _, _ -> throw failure }
            })
            assertFalse(surface.frameRecovery.failed)
            assertSame(fatal, assertFailsWith<AssertionError> {
                surface.frameRecovery.guard { surface.frame(1.0) { _, _, _ -> throw fatal } }
            })
            assertFalse(surface.frameRecovery.failed)
        } finally { surface.close() }
    }

    @Test fun anInterruptedFrameRevokesTargetsAndRequiresAnExplicitFullRetry() {
        val peer = Peer()
        val surface = Surface(peer)
        val ui = UiState(surface, animate = false)
        surface.attach(ui)
        surface.enableSemantics()
        val area = Rect(0.0, 0.0, 340.0, 220.0)
        val editor = TextField("field", "Name")
        val theme = Theme(false)
        val log = mutableListOf<String>()
        var attempts = 0
        var reports = 0
        var retryInReport = true
        val recovery = surface.frameRecovery
        recovery.onFailure = {
            reports++
            assertIs<IllegalArgumentException>(it)
            retryInReport = recovery.retry()
        }
        fun paint(label: String, fail: Boolean = false) = recovery.guard {
            surface.frameRetained(1.0, null) { targets, hover, pressed ->
                attempts++
                val scene = Scene(MeasuredCanvas(), theme.palette.colors(), 1.0, targets, hover, pressed)
                surface.describe(scene, area) {
                    ui.paint(scene, area, theme) {
                        button("save", "Save") { log += label }
                        textField(editor)
                        list("list", "Actions", 1, 0, Size(height = 42.0)) {
                            ListRow("first", "First") { log += "list $label" }
                        }
                    }
                    // Fail even after this region has finished declaring its own controls.
                    require(!fail) { "later owner failed" }
                }
            }
        }
        try {
            assertTrue(paint("before"))
            surface.focus(editor)
            assertTrue(paint("before"))
            val serial = surface.semantics.nodes.single { it.info.id == "save" }.serial
            assertSame(editor, surface.editing)
            assertFalse(paint("partial", true))
            assertTrue(recovery.failed)
            assertFalse(retryInReport)
            assertTrue(surface.targets.isEmpty())
            assertTrue(surface.semantics.nodes.isEmpty())
            assertFalse(peer.visible)
            assertFalse(surface.perform(serial, Act.PRESS))
            assertFalse(surface.key(Key("enter")))
            assertFalse(ui.key(Key("enter")))
            val previous = peer.redraws
            repeat(8) {
                surface.invalidate()
                surface.invalidateArea(area)
                surface.flushRedraw()
                assertFalse(paint("automatic"))
            }
            assertEquals(previous, peer.redraws)
            assertEquals(3, attempts)
            assertEquals(1, reports)
            assertTrue(recovery.retry())
            assertFalse(recovery.retry())
            assertEquals(previous + 1, peer.redraws)
            assertFalse(ui.key(Key("enter")))
            assertTrue(paint("valid"))
            assertFalse(recovery.failed)
            assertFalse(assertNotNull(surface.lastPaint).partial)
            assertTrue(peer.visible)
            assertFalse(surface.perform(serial, Act.PRESS))
            val fresh = surface.semantics.nodes.single { it.info.id == "save" }.serial
            assertTrue(surface.perform(fresh, Act.PRESS))
            assertEquals(listOf("valid"), log)
        } finally { surface.close() }
        assertFalse(recovery.retry())
        assertFalse(recovery.guard { fail("closed view") })
        assertNull(recovery.onFailure)
    }

    @Test fun defaultReportingWaitsForAnObservedEditAndAllowsOnlyOneAutomaticAttempt() {
        val peer = Peer()
        val surface = Surface(peer, object : SurfaceContent {})
        val ui = UiState(surface, animate = false)
        val rows = stateOf("ok")
        val area = Rect(0.0, 0.0, 300.0, 220.0)
        val recovery = surface.frameRecovery
        var attempts = 0
        fun paint() = recovery.guard {
            surface.frame(1.0) { hits, over, down ->
                val scene = Scene(MeasuredCanvas(), palette, 1.0, hits, over, down)
                surface.describe(scene, area) {
                    ui.paint(scene, area, Theme(false)) {
                        attempts++
                        button("record", rows.value) {}
                        if (rows.value.startsWith("bad")) button("record", "Duplicate") {}
                    }
                }
            }
        }
        try {
            assertTrue(paint())
            rows.value = "bad"
            assertFalse(paint())
            val before = peer.redraws
            repeat(4) {
                rows.value = "bad"
                surface.invalidate()
                surface.invalidateArea(area)
                surface.flushRedraw()
                assertFalse(paint())
            }
            assertEquals(2, attempts)
            assertEquals(before, peer.redraws)
            rows.value = "fixed"
            surface.flushRedraw()
            assertEquals(before + 1, peer.redraws)
            assertTrue(paint())
            assertEquals("fixed", surface.targets.single().name)
            rows.value = "bad"
            assertFalse(paint())
            rows.value = "bad again"
            surface.flushRedraw()
            assertFalse(paint())
            rows.value = "fixed again"
            assertTrue(recovery.failed)
            assertFalse(paint())
            assertEquals(5, attempts)
            assertTrue(recovery.retry())
            assertTrue(paint())
            assertFalse(recovery.failed)
        } finally { surface.close() }
    }

    internal fun plainInvalidationRetriesOnce(pump: (() -> Boolean) -> Unit) {
        val peer = Peer()
        val view = Surface(peer, object : SurfaceContent {})
        val recovery = view.frameRecovery
        val box = Rect(0.0, 0.0, 200.0, 120.0)
        val theme = Theme(false)
        val ui = UiState(view, animate = false)
        var broken = true
        var paints = 0
        fun paint() = recovery.guard {
            view.frameRetained(1.0, box) { hits, hover, pressed ->
                paints++
                val scene = Scene(MeasuredCanvas(), palette, 1.0, hits, hover, pressed)
                view.describe(scene, box) {
                    ui.paint(scene, box, theme) {
                        button("a", "A") {}
                        if (broken) button("a", "Duplicate") {}
                    }
                }
            }
        }
        fun pause(ms: Int) {
            var done = false
            view.after(ms) { done = true }
            pump { done }
        }
        try {
            assertFalse(paint()) // First layout failed. There is no previous stateOf subscription.
            val before = peer.redraws
            view.enableSemantics()
            view.redraw()
            view.invalidateObserved()
            view.requestLayout()
            repeat(5) { assertFalse(paint()) }
            pause(320)
            assertTrue(recovery.failed)
            assertEquals(before, peer.redraws)
            repeat(5) { view.invalidate() }
            assertTrue(recovery.failed)
            pump { !recovery.failed }
            assertEquals(before + 1, peer.redraws)
            assertFalse(paint())
            // Failed retried draw: elapsed time alone must never cause another attempt.
            pause(600)
            assertTrue(recovery.failed)
            assertEquals(2, paints)
            assertEquals(before + 1, peer.redraws)
            broken = false
            repeat(7) { view.invalidateArea(Rect(2.0, 2.0, 5.0, 8.0)) }
            assertTrue(recovery.failed)
            pump { !recovery.failed }
            assertEquals(before + 2, peer.redraws)
            assertTrue(paint())
            assertFalse(assertNotNull(view.lastPaint).partial)
            assertEquals("A", view.targets.single().name)
            assertEquals("a", view.semantics.nodes.single().info.id)
            broken = true
            assertFalse(paint())
            view.invalidate()
            recovery.onFailure = { fail("installing a reporter takes over recovery") }
            pause(320)
            assertTrue(recovery.failed)
            assertEquals(before + 2, peer.redraws)
            recovery.onFailure = null
            view.invalidate()
            view.close()
            assertTrue(recovery.failed)
        } finally { view.close() }
    }

    internal fun anUnrelatedChangeCannotConsumeRecovery(pump: (() -> Boolean) -> Unit) {
        val peer = Peer()
        val host = Surface(peer, object : SurfaceContent {})
        val recovery = host.frameRecovery
        val data = stateOf("ok")
        val clock = stateOf(0)
        val observed = UiObservation(host)
        var attempts = 0
        fun paint() = recovery.guard {
            host.frame(1.0) { _, _, _ ->
                attempts++
                observed.observe {
                    clock.value
                    check(data.value == "ok") { "invalid document" }
                }
            }
        }
        try {
            assertTrue(paint())
            data.value = "bad"
            assertFalse(paint())
            clock.value++
            assertFalse(paint())
            val before = peer.redraws
            repeat(20) { clock.value++ }
            data.value = "ok"
            host.flushRedraw()
            assertTrue(recovery.failed)
            assertEquals(before, peer.redraws)
            assertEquals(3, attempts)
            pump { !recovery.failed }
            host.flushRedraw()
            assertEquals(before + 1, peer.redraws)
            assertTrue(paint())
            assertEquals(4, attempts)
            data.value = "bad"
            assertFalse(paint())
            clock.value++
            assertFalse(paint())
            data.value = "ok"
            assertTrue(recovery.failed)
            recovery.onFailure = { fail("a custom reporter owns recovery") }
            assertTrue(recovery.retry())
            assertTrue(paint())
        } finally { host.close() }
    }

    @Test fun repeatedFailureOnlyReportsOncePerExplicitAttemptEvenWhenCancelThrows() {
        val surface = Surface(Peer(), object : SurfaceContent {
            override fun cancel() = error("cancel")
        })
        val failures = mutableListOf<Exception>()
        val recovery = surface.frameRecovery
        recovery.onFailure = { failures += it }
        try {
            surface.press(Pt(10.0, 10.0))
            repeat(2) {
                assertFalse(recovery.guard { error("bad frame") })
                assertFalse(recovery.guard { error("should not run") })
                assertTrue(recovery.retry())
            }
            assertEquals(listOf("bad frame", "bad frame"), failures.map { it.message })
            assertEquals("cancel", failures.first().suppressedExceptions.single().message)
        } finally { surface.close() }
    }
}
