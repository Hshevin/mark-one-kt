package io.github.hshevin.marki

import kotlin.random.Random
import kotlin.test.*

class DockLayoutTest {
    private val work = Rect(0.0, 0.0, 900.0, 600.0)
    private val pos = Rect(620.0, 380.0, 200.0, 160.0)
    private val odd = " a 🪶:图层\n/1"
    private fun spec(id: String, dock: Dock, visible: Boolean = true) =
        PanelSpec(id, "Title $id", dock, Pt(100.0, 80.0), visible)
    private val panels = listOf(
        spec("tools", Dock.left(160.0)),
        spec("layers", Dock.right()),
        spec(odd, Dock.Tab("layers")),
        spec("props", Dock.bottom(130.0, "layers")),
        spec("info", Dock.Floating(pos)),
        spec("hidden", Dock.top(), false),
    ).associateBy { it.id }
    private val geometry = DockGeometry(panels, Pt(200.0, 120.0), WorkspaceStyle())
    private val layout = DockLayout().reconcile(panels)
    private fun DockLayout.box(id: String, bounds: Rect = work): Rect = geometry.areas(this, bounds)
        .flatMap { it.leaves }.single { id in it.tabs?.ids.orEmpty() }.bounds

    @Test fun defaultsAndNestedSplitsRespectAllMinimaAndKeepTheirPreferences() {
        assertEquals(Rect(0.0, 0.0, 160.0, 600.0), layout.box("tools"))
        assertEquals(Rect(660.0, 470.0, 240.0, 130.0), layout.box("props"))
        assertEquals(Rect(660.0, 0.0, 240.0, 470.0), layout.box(odd))
        assertEquals("layers", layout.tabs(odd)?.active)
        assertEquals(setOf("hidden"), layout.closed)
        assertEquals(Pt(400.0, 160.0), geometry.minimum(layout.root))
        val tiny = Rect(50.0, 10.0, 200.0, 80.0)
        assertEquals(Rect(200.0, 50.0, 50.0, 40.0), layout.box("props", tiny))
        assertEquals(Rect(50.0, 10.0, 50.0, 80.0), layout.box("tools", tiny))
        assertEquals(Rect(50.0, 10.0, 200.0, 80.0), layout.box("info", tiny))
        assertEquals(pos, layout.box("info"))
        assertEquals(240.0, layout.box("props").w)
        val folded = layout.collapse("tools", true).collapse("props", true)
        assertEquals(32.0, folded.box("tools").w)
        assertEquals(32.0, folded.box("props").h)
        assertEquals(layout, folded.select("tools").select("props"))
        assertEquals(32.0, layout.collapse("info", true).box("info").h)
        val right = geometry.areas(layout, work).first().dividers.last()
        assertEquals(275.0, right.resized(625.0).size)
    }

    @Test fun aMovePrunesEmptyParentsPreservesTheCenterAndCannotDropOnAMissingTarget() {
        val moved = layout.move(DockTabs(listOf(odd)), DockDrop.Edge(DockSide.TOP, 90.0, "tools"))
        assertEquals(90.0, moved.box(odd).h)
        assertEquals(510.0, moved.box("tools").h)
        val merged = moved.move(DockTabs(listOf("props")), DockDrop.Tab("layers", "layers"))
        assertEquals(DockTabs(listOf("props", "layers")), merged.tabs("props"))
        assertEquals(600.0, merged.box("layers").h)
        assertSame(merged, merged.move(merged.tabs("layers")!!, DockDrop.Tab("props")))
        assertSame(merged, merged.move(DockTabs(listOf("layers")), DockDrop.Edge(DockSide.RIGHT, 200.0, "lost")))
        val closeAll = merged.close(merged.panels().toSet())
        assertSame(DockCenter, closeAll.root)
        assertTrue(closeAll.floating.isEmpty())
        assertEquals(panels.keys, closeAll.closed)
        val reopen = closeAll.open(panels.getValue(odd))
        assertEquals(240.0, reopen.box(odd).w)
        assertFalse(odd in reopen.closed)
    }

    @Test fun serializationOmitsTitlesAndReconcilesAddedRemovedAndClosedPanels() {
        val before = layout.select(odd).close(setOf("tools")).collapse("props", true)
            .move(DockTabs(listOf("info")), DockDrop.Free(pos.translate(-900.0, 40.0), native = true))
        val data = before.encode()
        assertFalse("Title" in data)
        assertEquals(before, decodeLayout(data))
        val updated = panels - "layers" - "hidden" + ("new" to spec("new", Dock.Tab(odd)))
        val after = decodeLayout(data)!!.reconcile(updated)
        assertEquals(setOf("tools"), after.closed)
        assertEquals(DockTabs(listOf(odd, "new"), odd), after.tabs("new"))
        assertTrue(after.tabs("props")!!.collapsed)
        assertEquals(before.detached, after.detached)
        assertEquals(updated.keys, after.panels().toSet() + after.closed)
        assertEquals(DockLayout(), before.reconcile(emptyMap()))
        val store = MemoryWorkspaceStore()
        store.write("one", "wide", data)
        assertEquals(data, store.read("one", "wide"))
        assertNull(store.read("two", "wide"))
    }

    @Test fun damagedDataIsRejectedIncludingDuplicateIdsInvalidNumbersAndBadTreeShape() {
        val valid = layout.encode()
        for (i in valid.indices) assertNull(decodeLayout(valid.take(i)), "truncated at $i")
        val duplicate = layout.copy(closed = setOf("tools"))
        val cases = listOf(
            valid + "?", valid.replace("MarkI/1", "MarkI/2"), duplicate.encode(),
            valid.replace("240.0", "NaN"), valid.replace("160.0", "Infinity"),
            valid.replace("620.0", "-1E300"), valid.replace("200.0", "-1.0"),
            layout.copy(root = DockTabs(listOf("tools"))).encode(),
            layout.copy(floating = layout.floating + layout.floating).encode(),
            "MarkI/1 C 2147483647 ", "MarkI/1 " + "S RIGHT 20 ".repeat(2000),
            "MarkI/1 C 0 0 1 300 xxx", "MarkI/1 C 0 0 1 1  ", "x".repeat(200_001),
        )
        for (bad in cases) assertNull(decodeLayout(bad))
        assertFailsWith<IllegalArgumentException> { Dock.bottom(Double.NaN) }
        assertFailsWith<IllegalArgumentException> { Dock.Floating(work.copy(x = Double.POSITIVE_INFINITY)) }
    }

    @Test fun repeatedMovesNeverDuplicateOrLoseAPanel() {
        val random = Random(810)
        var live = layout
        repeat(500) {
            val id = panels.keys.random(random)
            val target = live.panels().randomOrNull(random)
            val selected = DockTabs(listOf(id))
            live = when (random.nextInt(6)) {
                0 -> live.close(setOf(id))
                1 -> live.open(panels.getValue(id))
                2 -> live.move(selected, DockDrop.Free(pos, random.nextBoolean()))
                3 -> live.move(selected, DockDrop.Edge(DockSide.entries.random(random), 140.0, target))
                4 -> if (target != null) live.move(selected, DockDrop.Tab(target)) else live.select(id)
                else -> live.collapse(id, true)
            }
            assertEquals(panels.size, live.panels().size + live.closed.size)
            assertEquals(panels.keys, live.panels().toSet() + live.closed)
            assertEquals(live, decodeLayout(live.encode()))
            assertEquals(1, geometry.areas(live, work).first().leaves.count { it.tabs == null })
        }
    }
}
