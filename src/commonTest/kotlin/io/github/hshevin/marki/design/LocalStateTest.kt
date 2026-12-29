package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class LocalStateTest {
    private class Draft(val name: String) {
        val count = stateOf(0)
        var releases = 0
        var completed = 0
        fun arrive() {
            if (releases == 0) {
                completed++
                count.value++
            }
        }
        fun release() { assertEquals(1, ++releases, name) }
    }

    private class Meter : Canvas by TestCanvas(), TextMeasurementCanvas {
        override val textMeasurementKey = "local"
        override fun labelWidth(words: String, size: Double, strong: Boolean) = words.length * size * .55
    }

    private class Host : SurfacePeer, AutoCloseable {
        val surface = Surface(this, object : SurfaceContent {})
        val ui = UiState(surface, animate = false)
        val second = UiState(surface, "second", animate = false)
        val theme = Theme(false)
        val box = Rect(0.0, 0.0, 290.0, 168.0)
        var subject = "book"
        var redraws = 0
        var after: Scene.() -> Unit = {}
        var edits = 0
        override fun redraw() { redraws++ }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean { edits++; return true }
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? = null
        override fun copy(text: String) = false

        fun paint(layout: Boolean = false, show: Boolean = true, body: Ui.() -> Unit) {
            val draw = { hits: MutableList<Hit>, hover: String?, down: String? ->
                val scene = Scene(Meter(), palette, 1.0, hits, hover, down)
                scene.layoutOnly = layout
                surface.describe(scene, box) {
                    if (show) scene.scope(subject) { ui.paint(scene, box, theme, body = body) }
                    scene.after()
                }
            }
            if (layout) surface.layout(draw) else surface.frame(1.0, draw)
        }
        override fun close() = surface.close()
    }

    @Test fun rowsFollowStableKeysWithoutLeakingToOtherSubjectsOrSurfaces() {
        val key = LocalKey("draft", Draft::release)
        val row = StableKey<String>("row") { it }
        fun Host.paintRows(vararg items: String): Map<String, Draft> {
            val result = mutableMapOf<String, Draft>()
            paint {
                for (item in items) keyed(row, item) {
                    val draft = remember(key) { Draft(item) }
                    result[item] = draft
                    button("increment", "$item ${draft.count.value}") { draft.count.value++ }
                }
            }
            return result
        }
        Host().use { a -> Host().use { b ->
            val initial = a.paintRows("A", "B]/%")
            val draft = initial.getValue("B]/%")
            val other = b.paintRows("B]/%").getValue("B]/%")
            assertNotSame(draft, other)
            val at = a.surface.targets.last().at.center
            a.surface.press(at)
            a.surface.release(at)
            val moved = a.paintRows("C", "B]/%", "A")
            assertSame(draft, moved["B]/%"])
            assertSame(initial["A"], moved["A"])
            assertEquals(1, draft.count.value)
            assertEquals(0, other.count.value)
            a.paintRows("A")
            assertEquals(1, draft.releases)
            assertEquals(0, draft.count.observerCount)
            assertEquals(1, moved.getValue("C").releases)
            assertEquals(0, other.releases)
            a.subject = "another"
            assertNotSame(initial["A"], a.paintRows("A")["A"])
            assertEquals(1, initial.getValue("A").releases)
            b.close()
            assertEquals(1, other.releases)
        } }
    }

    @Test fun skippedOffscreenRegionsRetainTheirSlotsAndReplayedReads() = Host().use { h ->
        val key = LocalKey("draft", Draft::release)
        var next = 0
        var declarations = 0
        var paints = 0
        lateinit var saved: Draft
        fun draw(layout: Boolean = false) = h.paint(layout) {
            text("above", "Top", size = Size(height = 500.0))
            region("container", Unit) {
                region("editor", Unit, Size(height = 64.0)) {
                    declarations++
                    saved = remember(key) { Draft("${++next}") }
                    val label = saved.count.value.toString()
                    custom("preview", Size(height = 60.0)) { bounds -> paints++; label(label, bounds) }
                }
            }
        }
        draw(true)
        val first = saved
        repeat(3) { draw() }
        assertEquals(0, paints)
        assertEquals(1, first.count.observerCount)
        assertEquals(1, declarations)
        h.ui.scroll.scrollTo(500.0)
        draw()
        assertEquals(1, paints)
        assertEquals(1, declarations)
        first.count.value = 7
        draw(true)
        draw()
        assertSame(first, saved)
        assertEquals(1, next)
        assertEquals(2, declarations)
        assertEquals(0, saved.releases)
        h.paint(show = false) {}
        assertEquals(1, saved.releases)
        assertEquals(0, saved.count.observerCount)
        draw()
        assertNotSame(first, saved)
        h.ui.clear()
        h.ui.clear()
        assertEquals(1, saved.releases)
    }

    @Test fun duplicateOrFailedDeclarationsAndLateSiblingsDiscardOnlyCandidates() = Host().use { h ->
        val slot = LocalKey("draft", Draft::release)
        val created = mutableListOf<Draft>()
        fun Ui.open(name: String) = remember(slot, name) { Draft(name).also { created += it } }
        fun draw(name: String, failAt: String? = null) {
            h.after = { if (failAt == "sibling") error("sibling") }
            h.paint {
                region("tools", name to failAt) {
                    val draft = open(name)
                    text("count", draft.count.value.toString())
                    when (failAt) {
                        "duplicate" -> open("second")
                        "declare" -> error("declaration")
                        "measure" -> control("bad", "Bad", measure = { error("measure") }, onPress = {}) {}
                        "draw" -> custom("bad", Size(height = 22.0)) { error("paint") }
                        "replay" -> custom("bad", Size(height = 22.0)) { foreground { drawNative { error("submit") } } }
                    }
                }
            }
        }
        draw("first")
        val first = created.single()
        for (stage in listOf("duplicate", "declare", "measure", "draw", "replay", "sibling")) {
            val before = created.size
            val failure = assertFails { draw(stage, stage) }
            if (stage == "duplicate") assertContains(failure.message.orEmpty(), "Duplicate local")
            assertEquals(before + 1, created.size, stage)
            val failed = created.last()
            assertEquals(1, failed.releases, stage)
            assertEquals(0, failed.count.observerCount, stage)
            assertEquals(0, first.releases, stage)
            assertEquals(1, first.count.observerCount, stage)
            draw("first")
            assertEquals(before + 1, created.size, stage)
        }
        draw("last")
        val last = created.last()
        assertEquals(1, first.releases)
        assertEquals(0, first.count.observerCount)
        h.surface.flushRedraw()
        val redraws = h.redraws
        first.arrive()
        first.count.value++
        h.surface.flushRedraw()
        assertEquals(0, first.completed)
        assertEquals(redraws, h.redraws)
        assertEquals(0, last.count.value)
        h.close()
        assertTrue(created.all { it.releases == 1 && it.count.observerCount == 0 })
    }

    @Test fun reentrantClearAndCloseWithdrawBothPendingAndAlreadyMountedValues() {
        for (mode in listOf("inside", "sibling", "close")) Host().use { h ->
            val slot = LocalKey("draft", Draft::release)
            lateinit var old: Draft
            lateinit var next: Draft
            h.paint { old = remember(slot) { Draft("old") } }
            h.after = { if (mode == "sibling") h.ui.clear() else if (mode == "close") h.close() }
            h.paint {
                next = remember(slot, "replacement") { Draft("next") }
                text("status", next.count.value.toString())
                if (mode == "inside") h.ui.clear()
            }
            assertEquals(1, old.releases, mode)
            assertEquals(1, next.releases, mode)
            assertEquals(0, next.count.observerCount, mode)
            assertTrue(h.surface.targets.isEmpty())
        }
    }

    @Test fun unmountingAnOuterRegionAlsoReleasesTheNestedLifetime() {
        for (manual in listOf(true, false)) Host().use { h ->
            val slot = LocalKey("draft", Draft::release)
            lateinit var inner: Draft
            h.paint {
                custom("child", Size(height = 100.0)) { bounds ->
                    h.second.paint(this, bounds, h.theme) {
                        inner = remember(slot) { Draft("inner") }
                        button("use", inner.count.value.toString()) { inner.count.value++ }
                    }
                }
            }
            assertEquals(1, inner.count.observerCount)
            if (manual) h.ui.clear() else h.paint(show = false) {}
            assertEquals(1, inner.releases)
            assertEquals(0, inner.count.observerCount)
            assertTrue(h.surface.targets.isEmpty())
        }
    }

    internal fun aQueuedCompletionCannotInvalidateAReplacement(pump: (() -> Boolean) -> Unit) = Host().use { h ->
        val slot = LocalKey("draft", Draft::release)
        lateinit var model: Draft
        fun show(key: String) = h.paint {
            model = remember(slot, key) { Draft(key) }
            text("result", model.count.value.toString())
        }
        show("first")
        val old = model
        var delivered = false
        h.surface.post {
            old.arrive()
            // Even unchecked late changes to the detached value have no subscription.
            old.count.value++
            delivered = true
        }
        show("replacement")
        val version = h.surface.versions.requested
        pump { delivered }
        assertEquals(1, old.releases)
        assertEquals(0, old.completed)
        assertEquals(0, model.count.value)
        assertEquals(version, h.surface.versions.requested)
        assertEquals(0, old.count.observerCount)
        assertEquals(1, model.count.observerCount)
    }

    @Test fun firstSubscriptionNoticesAWriteBetweenDeclarationAndPublication() = Host().use { h ->
        val text = stateOf("first")
        val slot = LocalKey<Any>("slot")
        h.after = { text.value = "second" }
        h.paint {
            remember(slot) { Any() }
            button("show", text.value) {}
        }
        assertTrue(h.surface.staleModel)
        h.after = {}
        h.paint {
            remember(slot) { error("lost slot") }
            button("show", text.value) {}
        }
        assertEquals("second", h.surface.targets.single().name)
        assertFalse(h.surface.staleModel)
    }

    @Test fun explicitClearAndBadDisposersStillEndEveryLifetimeOnce() = Host().use { h ->
        val calls = mutableListOf<String>()
        val failing = LocalKey<String>("dispose") { calls += it; error(it) }
        h.paint {
            idScope("first") { remember(failing) { "a" } }
            idScope("second") { remember(failing) { "b" } }
        }
        val error = assertFailsWith<IllegalStateException> { h.ui.clear() }
        assertEquals("a", error.message)
        assertEquals("b", error.suppressedExceptions.single().message)
        h.ui.clear()
        assertEquals(listOf("a", "b"), calls)
    }

    @Test fun aBadDisposerCannotStrandAnotherUnmountedRegion() = Host().use { h ->
        val released = mutableListOf<String>()
        val key = LocalKey<String>("row") { released += it; error(it) }
        h.after = { h.second.paint(this, h.box, h.theme) { remember(key) { "second" } } }
        h.paint { remember(key) { "first" } }
        h.after = {}
        val failure = assertFailsWith<IllegalStateException> { h.paint(show = false) {} }
        assertEquals("first", failure.message)
        assertEquals("second", failure.suppressedExceptions.single().message)
        h.paint {}
        h.close()
        assertEquals(listOf("first", "second"), released)
    }

    @Test fun aDifferentTypedDescriptorWithTheSameNameNeverReusesAnOldCast() = Host().use { h ->
        val first = LocalKey("item", Draft::release)
        val other = LocalKey<MutableList<String>>("item")
        lateinit var value: Draft
        h.paint { value = remember(first) { Draft("old") } }
        h.paint { assertEquals("new", remember(other) { mutableListOf("new") }.single()) }
        assertEquals(1, value.releases)
        assertFailsWith<IllegalArgumentException> { LocalKey<Any>(" ") }
        h.paint { assertEquals("new", remember(other) { error("unexpected init") }.single()) }
    }
}
