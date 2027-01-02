package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class ToastTest {
    private var now = 0L
    private var deadline = 0L
    private var wake: (() -> Unit)? = null
    private val notice = ToastState { delay, work ->
        assertNull(wake)
        deadline = now + delay
        wake = work
        Cancellation { if (wake === work) wake = null }
    }
    private var composing = false
    private var ended = 0
    private val host = Surface(object : SurfacePeer {
        override fun redraw() {}
        override val composing get() = this@ToastTest.composing
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? { ended++; return null }
        override fun copy(text: String) = false
    }, object : SurfaceContent {})
    private val display = FakeFrameClock()
    private val ui = UiState(host).apply { transitions!!.clock = MotionClock { now } }
    private val area = Rect(11.0, 21.0, 298.0, 220.0)
    private var reduced = true
    private var mounted = true
    private var content: Ui.() -> Unit = {}
    private var trace = Trace()

    init {
        host.installFrameClock(display)
        host.enableSemantics()
        host.keyboardNavigation = true
        host.refreshForInput = ::paint
    }

    @AfterTest fun close() = host.close()

    private fun paint() {
        trace = Trace()
        host.frame(1.0) { hits, hover, down ->
            val scene = Scene(MeasuredCanvas(), Scheme.light, 1.0, hits, hover, down)
            host.describe(scene, area) {
                ui.paint(scene, area, Theme(false, motion = Motion(reduced = reduced)), trace) {
                    if (mounted) toast("notice", notice)
                    content()
                }
            }
        }
    }

    private fun node(id: String) = host.semantics.nodes.single { it.info.id == id }
    private fun key(name: String) = host.key(Key(name))
    private fun advance(ms: Long) {
        now += ms
        if (now >= deadline) wake?.let { wake = null; it() }
        paint()
    }

    @Test fun oneWakeupAndSameKeyRestartsWithoutHidingOrReusingAction() {
        reduced = false
        paint()
        assertNull(wake)
        notice.show("First", "Undo", 500, "send") {}
        paint()
        assertTrue(host.targets.isEmpty())
        assertNotNull(display.pending)
        advance(200)
        assertNull(display.pending)
        val status = node("notice/message")
        assertEquals(Role.STATUS, status.info.role)
        val action = node("notice/action")
        val stale = assertNotNull(wake)
        advance(100)
        assertSame(stale, wake)
        notice.show("Second", "Undo", 500, "send") {}
        stale()
        paint()
        assertEquals(status.serial, node("notice/message").serial)
        assertEquals("Second", node("notice/message").info.name)
        assertNotEquals(action.serial, node("notice/action").serial)
        advance(499)
        assertNotNull(notice.current)
        advance(1)
        assertNull(notice.current)
        assertNull(wake)
        assertTrue(host.targets.isEmpty())
        assertTrue(host.semantics.nodes.isEmpty())
        assertNull(display.pending)
    }

    @Test fun hoverAndDragOutsidePreserveRemainingTime() {
        notice.show("Sent", "Undo", 1000) { fail() }
        paint()
        now = 300
        host.move(node("notice/message").info.at.center)
        paint()
        assertNull(wake)
        advance(1500)
        host.press(node("notice/action").info.at.center)
        host.move(area.center)
        paint()
        assertNull(wake)
        advance(2000)
        host.release(area.center)
        paint()
        assertEquals(now + 700, deadline)
        advance(700)
        assertNull(notice.current)
    }

    @Test fun focusTraversalPausesAndActionMayShowAnotherMessage() {
        content = { button("page", "Page") {} }
        paint()
        assertTrue(key("f6"))
        notice.show("Sent", "Undo") { notice.show("Undone") }
        paint()
        assertEquals(node("page").serial, host.semantics.focus)
        assertEquals(8000L, deadline)
        assertTrue(key("tab"))
        paint()
        val old = node("notice/action").serial
        assertEquals(old, host.semantics.focus)
        assertNull(wake)
        advance(10000)
        assertTrue(key("space"))
        paint()
        assertEquals("Undone", node("notice/message").info.name)
        assertEquals(now + 3500, deadline)
        assertFalse(host.perform(old, Act.PRESS))
    }

    @Test fun replacementRetiresMouseKeyboardAndReaderEvenWithSameLabel() {
        var runs = 0
        notice.show("One", "Undo") { fail() }
        paint()
        val old = node("notice/action")
        host.press(old.info.at.center)
        notice.show("Two", "Undo") { runs++ }
        paint()
        host.release(old.info.at.center)
        assertFalse(host.perform(old.serial, Act.PRESS))
        assertTrue(key("f6"))
        paint()
        val second = node("notice/action")
        assertEquals(second.serial, host.semantics.focus)
        notice.show("New", "Undo") { runs++ }
        paint()
        key("space")
        assertEquals(0, runs)
        val live = node("notice/action")
        assertTrue(host.perform(live.serial, Act.PRESS))
        paint()
        assertFalse(host.perform(live.serial, Act.PRESS))
        assertEquals(1, runs)
        assertNull(wake)
    }

    @Test fun dialogOwnsEscapeAndSuspendsTheNotice() {
        var open = false
        content = { dialog("modal", open, "Save", onDismiss = { open = false }) { button("ok", "OK") {} } }
        notice.show("Done", "Undo", 900) { fail() }
        paint()
        val old = node("notice/action")
        now = 400
        open = true
        paint()
        assertNull(wake)
        assertFalse(host.perform(old.serial, Act.PRESS))
        assertTrue(host.semantics.nodes.none { it.info.id.startsWith("notice/") })
        advance(2000)
        assertTrue(key("escape"))
        assertFalse(open)
        paint()
        assertEquals(now + 500, deadline)
        advance(500)
        assertNull(notice.current)
    }

    @Test fun unmountClearAndCloseCancelOutstandingWork() {
        repeat(3) { step ->
            mounted = true
            notice.show("Done", "Undo") { fail() }
            paint()
            val old = node("notice/action")
            val stale = assertNotNull(wake)
            when (step) {
                0 -> { mounted = false; paint() }
                1 -> ui.clear()
                else -> host.close()
            }
            assertNull(wake)
            stale()
            assertNull(notice.current)
            assertFalse(host.perform(old.serial, Act.PRESS))
            if (step != 2) {
                mounted = true
                paint()
                assertNull(wake)
                assertTrue(host.targets.isEmpty())
            }
        }
    }

    @Test fun reducedMotionWrapsImmediatelyAndLeavesPageGeometryAndInputAlone() {
        var clicks = 0
        content = {
            button("page", "Page") { clicks++ }
            spacer()
            text("long", "word ".repeat(150))
        }
        paint()
        assertEquals(0, display.requests)
        val before = trace["page"]
        val maximum = ui.scroll.maximum
        notice.show("已发送给会议室里用于演示项目报告的平板电脑", "撤销") {}
        paint()
        assertEquals(before, trace["page"])
        assertEquals(maximum, ui.scroll.maximum)
        val box = trace["notice"]
        assertEquals(box, area.intersection(box))
        assertEquals(area.center.x, box.center.x)
        assertTrue(trace.labels.count { it.id == "notice/message" } > 1)
        host.press(before.center)
        host.release(before.center)
        assertEquals(1, clicks)
        host.wheel(before.center, 0.0, 35.0)
        paint()
        assertTrue(ui.scroll.offset > 0)
        assertEquals(box, trace["notice"])
        notice.dismiss()
        paint()
        assertTrue(trace.items.none { it.id == "notice" })
        assertEquals(0, display.requests)
        assertNull(wake)
    }

    @Test fun noticeMovesAboveTheEditorInsteadOfUnderIt() {
        val field = TextField("draft", "Draft", multiline = true)
        content = {
            custom("history", Size(height = 110.0)) {}
            textArea(field)
        }
        notice.show("Sent")
        paint()
        val resting = trace["notice"]
        assertTrue(resting.intersects(trace["draft"]))
        host.focus(field)
        paint()
        val moved = trace["notice"]
        assertFalse(moved.intersects(trace["draft"]))
        assertTrue(moved.y >= area.y && moved.bottom < trace["draft"].y)
        // Scrolling moves the editor in the same frame, without waiting for its native placement.
        content = {
            custom("history", Size(height = 90.0)) {}
            textArea(field)
        }
        paint()
        assertFalse(trace["notice"].intersects(trace["draft"]))
        host.finishText()
        paint()
        assertEquals(resting, trace["notice"])
    }

    @Test fun appearingAndExpiringLeaveTheComposingEditorAlone() {
        val field = TextField("draft", "Draft")
        content = { textField(field) }
        paint()
        host.focus(field)
        composing = true
        notice.show("Ready")
        paint()
        assertSame(field, host.focused)
        advance(3500)
        assertSame(field, host.focused)
        assertEquals(0, ended)
    }
}
