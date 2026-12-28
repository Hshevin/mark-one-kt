package io.github.hshevin.marki

import kotlin.test.*

class AccessRegionsTest {
    private val box = Rect(4.0, 6.0, 88.0, 24.0)
    private val merged = AccessRegions()
    private val events = mutableListOf<String>()

    private class Probe(val enable: () -> Unit = {}) : AccessibilitySource {
        var requests = 0
        var reads = 0
        var frame = Semantics.EMPTY
        var command: (Long, Act, String?) -> Boolean = { _, _, _ -> fail("Stale action") }
        override fun enableSemantics() { requests++; enable() }
        override val semantics get() = frame.also { reads++ }
        override fun perform(serial: Long, act: Act, text: String?) = command(serial, act, text)
        // Frame sources may be value objects. Only the very same instance can keep a route.
        override fun equals(other: Any?) = other is Probe
        override fun hashCode() = 1
    }

    private fun Controls.draw(title: String, subject: String = "doc", focused: Boolean = false) {
        val scene = scene(TestCanvas(), palette, 1.0)
        describe(scene, box) {
            scene.describe(ControlInfo("list", box, "Documents", Role.LIST))
            scene.item("open", box, title, selected = true, focused = focused, parent = "list", index = 1,
                count = 2, subject = subject) { events += title }
        }
    }

    private fun node(id: String) = merged.semantics.nodes.single { it.info.id == id }

    @Test fun registrationDoesNotObserveAnyChildUntilTheFirstQuery() {
        val old = Probe()
        val current = Probe()
        merged.update(listOf(AccessRegion("body", old)))
        merged.update(listOf(AccessRegion("body", current)))
        assertSame(Semantics.EMPTY, merged.semantics)
        assertFalse(merged.perform(1L, Act.PRESS))
        assertEquals(0, old.requests + old.reads + current.requests + current.reads)
        merged.enableSemantics()
        merged.enableSemantics()
        merged.update(listOf(AccessRegion("body", current, Pt(8.0, 7.0))))
        assertEquals(1, current.requests)
        assertTrue(merged.semantics.nodes.isEmpty())
        assertEquals(0, old.requests + old.reads)
        merged.update(listOf(AccessRegion("body", current), AccessRegion("side", old)))
        assertEquals(1, old.requests)
        assertEquals(1, current.requests)
    }

    @Test fun equalLocalIdsAndSerialsKeepSeparateParentsOriginsActionsAndOneFocus() {
        val tabs = Controls {}
        val side = Controls {}
        val title = AccessRegion("title", tabs)
        val panel = AccessRegion("side", side, Pt(100.0, 35.0))
        merged.update(listOf(title, panel))
        merged.enableSemantics()
        tabs.draw("Tabs", focused = true)
        side.draw("Sidebar", focused = true)
        val before = merged.semantics
        assertSame(before, merged.semantics)
        assertEquals(4, before.nodes.map { it.serial }.toSet().size)
        val left = node("title/open")
        val right = node("side/open")
        assertEquals(node("title/list").serial, left.parent)
        assertEquals(node("side/list").serial, right.parent)
        assertEquals("side/list", right.info.parent)
        assertEquals(box, left.info.at)
        assertEquals(box.translate(100.0, 35.0), right.info.at)
        assertEquals("doc", right.info.subject)
        assertEquals(1, right.info.index)
        assertEquals(2, right.info.count)
        assertTrue(right.info.selected)
        assertEquals(right.serial, before.focus)
        assertEquals(right, before.nodes.single { it.info.focused })
        assertTrue(merged.perform(left.serial, Act.FOCUS))
        assertEquals(left.serial, merged.semantics.focus)
        merged.update(listOf(panel.copy(origin = Pt(-4.0, 5.0)), title), "side")
        assertEquals(right.serial, merged.semantics.focus)
        assertEquals(right.serial, node("side/open").serial)
        assertEquals(box.translate(-4.0, 5.0), node("side/open").info.at)
        assertEquals(listOf("side/list", "side/open", "title/list", "title/open"),
            merged.semantics.nodes.map { it.info.id })
        merged.update(listOf(title), "side")
        assertNull(merged.semantics.focus)
        assertFalse(merged.semantics.nodes.any { it.info.focused })
        assertFalse(merged.perform(right.serial, Act.PRESS))
        tabs.draw("Renamed", focused = true)
        assertTrue(merged.perform(left.serial, Act.PRESS))
        assertEquals(listOf("Renamed"), events)
    }

    @Test fun remountingAndReplacingASubjectRevokesActionsWithoutAnIntermediateQuery() {
        val panel = Controls {}
        val region = AccessRegion("panel", panel, subject = "one")
        merged.enableSemantics()
        merged.update(listOf(region))
        panel.draw("A")
        val first = node("panel/open").serial
        merged.update(listOf(region.copy(subject = "two")))
        merged.update(listOf(region))
        assertFalse(merged.perform(first, Act.PRESS))
        val second = node("panel/open").serial
        panel.draw("B", subject = "another action")
        assertFalse(merged.perform(second, Act.PRESS))
        val third = node("panel/open").serial
        merged.clear()
        merged.update(listOf(region))
        assertFalse(merged.perform(third, Act.PRESS))
        val fourth = node("panel/open").serial
        panel.invalidateSemantics()
        assertFalse(merged.perform(fourth, Act.PRESS))
        panel.draw("Live", subject = "another action")
        assertTrue(merged.perform(fourth, Act.PRESS))
        assertEquals(listOf("Live"), events)
    }

    @Test fun equalSourcesCanReplaceEachOtherAndRemoveThemselvesDuringAnAction() {
        val a = Probe()
        val b = Probe()
        val field = SemanticNode(23L, ControlInfo("text", box, "Title", Role.FIELD))
        a.frame = Semantics(9, listOf(field), null)
        b.frame = a.frame
        val home = AccessRegion("nested/path", a)
        val other = AccessRegion("nested", Probe().apply {
            frame = Semantics(1, listOf(SemanticNode(23L, field.info.copy(id = "path/text"))), null)
        })
        merged.update(listOf(home, other))
        merged.enableSemantics()
        val first = node("nested%2Fpath/text")
        val kept = node("nested/path/text")
        merged.update(listOf(home.copy(source = b), other))
        assertFalse(merged.perform(first.serial, Act.SET_TEXT, "stale"))
        b.command = { serial, act, text ->
            assertEquals(23L, serial)
            assertEquals(Act.SET_TEXT, act)
            assertEquals("文🌊", text)
            merged.update(listOf(other))
            assertEquals(listOf(kept), merged.semantics.nodes)
            true
        }
        val live = node("nested%2Fpath/text")
        assertTrue(merged.perform(live.serial, Act.SET_TEXT, "文🌊"))
        assertFalse(merged.perform(live.serial, Act.SET_TEXT, "late"))
        assertEquals(listOf(kept), merged.semantics.nodes)
    }

    @Test fun changesDuringEnableAndInvalidRegistrationsLeaveOnlyTheLiveTree() {
        val removed = Probe()
        val survivor = Probe()
        val replacement = AccessRegion("next", survivor)
        val first = Probe { merged.update(listOf(replacement)) }
        merged.update(listOf(AccessRegion("first", first), AccessRegion("removed", removed)))
        merged.enableSemantics()
        assertEquals(0, removed.requests)
        assertEquals(1, survivor.requests)
        val nested = AccessRegions().apply { update(listOf(AccessRegion("nested", merged))) }
        assertFailsWith<IllegalArgumentException> { merged.update(listOf(AccessRegion("loop", nested))) }
        assertFailsWith<IllegalArgumentException> { merged.update(listOf(replacement, replacement)) }
        assertFailsWith<IllegalArgumentException> { merged.update(listOf(replacement.copy(origin = Pt(Double.NaN, 2.0)))) }
        survivor.frame = Semantics(1, listOf(SemanticNode(88, ControlInfo("item", box, "Item", Role.BUTTON))), null)
        assertEquals("next/item", merged.semantics.nodes.single().info.id)
    }

    @Test fun removingAnOuterRegionDuringInvalidationAlsoRetiresNestedActions() {
        var close = false
        val panel = Controls { if (close) merged.clear() }
        val nested = AccessRegions().apply { update(listOf(AccessRegion("tools", panel))) }
        merged.update(listOf(AccessRegion("doc", nested)))
        merged.enableSemantics()
        panel.draw("Old action")
        val button = node("doc/tools/open")
        close = true
        assertFalse(merged.perform(button.serial, Act.PRESS))
        assertTrue(merged.semantics.nodes.isEmpty())
        assertTrue(events.isEmpty())
    }

    @Test fun duplicateLocalSerialsAndMissingParentsCannotBorrowAValidActionFromAnotherSource() {
        val malformed = Probe()
        val button = ControlInfo("item", box, "Hit", Role.BUTTON)
        malformed.frame = Semantics(2, listOf(SemanticNode(5, button), SemanticNode(5, button.copy(id = "other")),
            SemanticNode(6, button.copy(id = "child"), 5), SemanticNode(7, button.copy(id = "alien"), 8)), 5)
        val valid = Probe().apply { frame = Semantics(2, listOf(SemanticNode(8, button)), null) }
        merged.update(listOf(AccessRegion("a", malformed), AccessRegion("b", valid)))
        merged.enableSemantics()
        assertEquals("b/item", merged.semantics.nodes.single().info.id)
        assertNull(merged.semantics.focus)
    }
}
