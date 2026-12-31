package io.github.hshevin.marki

import kotlin.test.*

internal class TestCanvas : Canvas {
    var depth = 0
    var origin = Pt.ZERO
    val clips = mutableListOf<Rect>()
    val labels = mutableListOf<String>()
    private val stack = mutableListOf<Pt>()
    override fun save() { depth++; stack += origin }
    override fun restore() { depth--; origin = stack.removeLast() }
    override fun translate(x: Double, y: Double) { origin += Pt(x, y) }
    override fun clip(box: Rect) { clips += box.translate(origin.x, origin.y) }
    override fun fill(box: Rect, color: Rgba) = Unit
    override fun circle(center: Pt, radius: Double, color: Rgba) = Unit
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {
        labels += words
    }
}

private val color = Rgba(0, 0, 0)
internal val palette = SceneStyle(color, color, color)

class ControlsTest {
    private val box = Rect(10.0, 20.0, 40.0, 30.0)
    private val surface = TestCanvas()
    private var events = 0
    private val controls = Controls { events++ }
    private fun scene() = controls.scene(surface, palette, 1.25)

    @Test fun aCoreHostCanUseDefaultsOrJustThreeColors() {
        assertSame(SceneStyle.light, controls.scene(surface).colors)
        val options = WindowOptions("defaults", "Defaults")
        assertSame(SceneStyle.light, options.colors(false))
        assertSame(SceneStyle.dark, options.colors(true))
        val style = SceneStyle(Rgba(0, 0, 0), Rgba(255, 255, 255), Rgba(5, 42, 100))
        assertSame(style, controls.scene(surface, style).colors)
        assertTrue(style.hover.luminance() < style.pressed.luminance())
        assertEquals(Rgba(255, 255, 255), style.onAccent)
    }

    @Test fun descriptionsIncludeDisabledAndSelectedControlsWithoutExposingTheirActions() {
        val live = scene()
        val described = live.describeControls {
            live.inside(box) {
                live.item("close", Rect(-10.0, 0.0, 28.0, 26.0), "Close", role = Role.BUTTON, enabled = false) { fail() }
                live.item("row", Rect(22.0, 0.0, 42.0, 26.0), "Paper", selected = true) {}
                live.hit("clipped", Rect(44.0, 0.0, 30.0, 18.0)) { fail() }
            }
        }
        assertEquals(listOf(
            ControlInfo("close", Rect(10.0, 20.0, 18.0, 26.0), "Close", Role.BUTTON, enabled = false),
            ControlInfo("row", Rect(32.0, 20.0, 18.0, 26.0), "Paper", Role.ITEM, selected = true),
        ), described)
        assertEquals("row", controls.hits.single().id)
        assertFalse(controls.press(Pt(14.0, 30.0)))
        val modal = live.describeControls {
            live.drag("resize", box) {}
            live.clearControls()
            live.item("choice", box, "Keep", role = Role.BUTTON, selected = true) {}
        }
        assertEquals(listOf(ControlInfo("choice", box, "Keep", Role.BUTTON, selected = true)), modal)
        assertEquals("choice", controls.hits.single().id)
        assertEquals(2, described.size)
    }

    @Test fun nestedClipsAndTextUseTheSameLogicalSpaceAsClicks() {
        val items = mutableListOf<Hit>()
        val scene = Scene(surface, palette, 2.0, items, null, null)
        with(scene) {
            inside(box) {
                inside(Rect(-8.0, 6.0, 30.0, 50.0)) {
                    label("Test", Rect(0.0, 0.0, 50.0, 48.0))
                    item("first", Rect(0.0, 0.0, 50.0, 48.0), "Test", role = Role.BUTTON) {}
                    label("×", Rect(10.0, 0.0, 18.0, 18.0))
                    item("last", Rect(10.0, 0.0, 18.0, 18.0), "Close", role = Role.BUTTON) {}
                }
                inside(Rect(42.0, 0.0, 10.0, 10.0)) { fail("outside") }
            }
        }
        assertEquals(listOf(box, Rect(2.0, 26.0, 30.0, 50.0)), surface.clips)
        assertEquals(Rect(10.0, 26.0, 22.0, 24.0), items.first().at)
        assertEquals(listOf("Test", "×"), surface.labels)
        val top = assertNotNull(items.hitAt(Pt(17.0, 34.0)))
        assertEquals("Close", top.name)
        assertEquals(Role.BUTTON, top.role)
        assertNull(items.hitAt(Pt(9.0, 28.0)))
        assertEquals(Pt.ZERO, surface.origin)
        assertEquals(0, surface.depth)
    }

    @Test fun aFailedChildRestoresBothClipAndOrigin() {
        var selected = false
        with(scene()) {
            assertFailsWith<IllegalStateException> { inside(box) { error("drawing failed") } }
            item("ok", box, "Choose", role = Role.BUTTON) { selected = true }
        }
        controls.press(box.center)
        controls.release(box.center)
        assertTrue(selected)
        assertEquals(0, surface.depth)
    }

    @Test fun onlyTheSameEnabledControlInTheCurrentFrameCanFire() {
        val calls = mutableListOf<String>()
        fun frame(id: String, name: String, enabled: Boolean = true) {
            scene().item(id, box, name, role = Role.BUTTON, enabled = enabled) { calls += name }
        }
        frame("a", "old")
        controls.press(box.center)
        frame("a", "new")
        controls.release(box.center)
        controls.release(box.center)
        controls.press(box.center)
        frame("b", "reused position")
        controls.release(box.center)
        controls.press(box.center)
        frame("b", "no longer available", false)
        controls.release(box.center)
        frame("a", "lost capture")
        controls.press(box.center)
        controls.cancel()
        controls.release(box.center)
        controls.press(box.center)
        controls.release(Pt.ZERO)
        assertEquals(listOf("new"), calls)
        val before = events
        controls.move(Pt.ZERO)
        controls.cancel()
        assertEquals(before, events)
    }

    @Test fun aTemporaryReplacementOrDisableCancelsTheClickEvenAfterTheOriginalReturns() {
        var activated = 0
        fun frame(subject: String, enabled: Boolean = true) {
            scene().item("close", box, "Close", role = Role.BUTTON, subject = subject, enabled = enabled) { activated++ }
        }
        frame("one")
        assertTrue(controls.press(box.center))
        frame("two")
        frame("one")
        controls.release(box.center)
        assertEquals(0, activated)
        assertTrue(controls.press(box.center))
        frame("one", enabled = false)
        frame("one")
        controls.release(box.center)
        assertEquals(0, activated)
        assertTrue(controls.press(box.center))
        controls.scene(snapshot = true) { hits, hover, down -> Scene(surface, palette, 1.0, hits, hover, down) }
        frame("one")
        controls.release(box.center)
        assertEquals(1, activated)
    }

    @Test fun snapshotKeepsLiveTargetsAndHoverOnlyRepaintsTheAffectedArea() {
        val areas = mutableListOf<Rect>()
        var activated = false
        val ui = Controls({ events++ }, { areas += it })
        fun draw(snapshot: Boolean = false) = ui.scene(snapshot) { hits, hover, pressed ->
            Scene(surface, palette, 1.0, hits, hover, pressed)
        }
        val right = box.translate(60.0, 0.0)
        val live = draw()
        live.item("left", box, "Left", role = Role.BUTTON) { fail("wrong control") }
        live.item("right", right, "Right", role = Role.BUTTON) { activated = true }
        ui.move(box.center)
        assertTrue(ui.hovering)
        ui.move(right.center)
        assertEquals(listOf(box, box.union(right)), areas)
        assertEquals(0, events)
        assertTrue(ui.press(right.center))
        val target = ui.hits.last()
        val snapshot = draw(snapshot = true)
        assertTrue(snapshot.active("right"))
        snapshot.item("right", right, "Snapshot", role = Role.BUTTON) { fail("non-interactive layer took the click") }
        assertSame(target, ui.hits.last())
        ui.release(right.center)
        assertTrue(activated)
        assertEquals(1, events)
        assertFalse(ui.press(Pt.ZERO))
        assertFalse(ui.hovering)
    }

    @Test fun removingAPanelCancelsItsDragAndClearsOldTargetsOnce() {
        var cancelled = 0
        scene().drag("resize", box, cancel = { cancelled++ }, finish = { fail("removed panel committed") }) {}
        assertTrue(controls.press(box.center))
        controls.clear()
        controls.clear()
        controls.release(box.center)
        assertEquals(1, cancelled)
        assertTrue(controls.hits.isEmpty())
        assertFalse(controls.hovering || controls.pressed)
    }

    @Test fun passiveTextCanHoverButLeavesThePressToTheContent() {
        controls.scene { hits, hover, pressed ->
            hits += Hit("text", box, "Select", Role.TEXT, run = { fail("passive hit activated") }, passive = true)
            Scene(surface, palette, 1.0, hits, hover, pressed)
        }
        assertFalse(controls.press(box.center))
        assertTrue(controls.hovering)
        assertFalse(controls.pressed)
        controls.release(box.center)
    }

    @Test fun capturedDragKeepsItsOriginUntilReleasedOrCancelled() {
        val points = mutableListOf<Pt>()
        var cancelled = 0
        with(scene()) {
            inside(box) { drag("handle", Rect(0.0, 0.0, box.w, box.h), cancel = { cancelled++ }) { points += it } }
        }
        controls.press(box.center)
        scene()
        controls.move(Pt(70.0, 62.0))
        controls.cancel()
        controls.cancel()
        controls.release(box.center)
        assertEquals(listOf(Pt(20.0, 15.0), Pt(60.0, 42.0)), points)
        assertEquals(1, cancelled)
    }

    @Test fun removingADragHandleBeforeReleaseRollsBackThePreview() {
        var cancelled = false
        scene().drag("old", box, cancel = { cancelled = true }, finish = { fail("stale drag committed") }) {}
        controls.press(box.center)
        scene().drag("replacement", box) { fail("another handle should not receive the old gesture") }
        controls.release(box.center)
        assertTrue(cancelled)
    }

    @Test fun dragFinishesOnceInTheInitialCoordinateSpaceAcrossFrames() {
        val positions = mutableListOf<Pt>()
        var finishes = 0
        with(scene()) {
            inside(box) {
                drag("marker", Rect(0.0, 0.0, box.w, box.h), finish = { finishes++ }) { positions += it }
            }
        }
        controls.press(box.center)
        scene().drag("marker", box.translate(8.0, 2.0)) { fail("new frame must not restart the drag") }
        controls.move(Pt(33.0, 42.0))
        controls.release(Pt(112.0, -5.0))
        controls.release(Pt(112.0, -5.0))
        controls.cancel()
        assertEquals(1, finishes)
        assertEquals(listOf(Pt(20.0, 15.0), Pt(23.0, 22.0), Pt(102.0, -25.0)), positions)
    }

    @Test fun aLongLabelOnlySendsABoundedPrefixToTheSystemTextBreaker() {
        val prefix = "a".repeat(239)
        val words = prefix + "e\u0301" + "后".repeat(50_000)
        var result = ""
        fitLine(words, 500.0, { segment ->
            assertTrue(segment.length <= 240)
            DoubleArray(segment.length) { 1.0 }
        }, { input, start ->
            // Win32 needs a UTF-16 copy on every call. One more scalar disambiguates the last boundary.
            assertTrue(input.length <= 242, "Unexpectedly measured ${input.length} code units")
            start + if (input.getOrNull(start + 1) == '\u0301') 2 else 1
        }) { text, _ -> result = text }
        assertEquals(prefix + "…", result)
    }

    @Test fun ellipsisNeverSplitsAClusterOrOverflowsTheAvailableSpace() {
        fun line(value: String, width: Double): String {
            var shown = ""
            fitLine(value, width, { DoubleArray(it.length) { 1.0 } }, { text, start ->
                start + if (text[start].isHighSurrogate() || text.getOrNull(start + 1) == '\u0301') 2 else 1
            }) { text, measured ->
                assertTrue(measured <= width)
                shown = text
            }
            return shown
        }
        assertEquals("a…", line("a😃bc", 3.0))
        assertEquals("x…", line("xe\u0301bc", 3.0))
        assertEquals("x😃…", line("x😃bc", 4.0))
        assertEquals("字", line("字", 1.0))
        assertEquals("", line("no room", .5))
        assertEquals("a".repeat(239) + "…", line("a".repeat(239) + "😃", 500.0))
    }
}
