package io.github.hshevin.marki

import kotlin.test.*

class FixedWorkspaceTest {
    private val controls = Controls {}.apply { enableSemantics() }
    private val large = Rect(0.0, 0.0, 960.0, 600.0)
    private val fixedFloat = Rect(380.0, 330.0, 200.0, 160.0)
    private var centerWidth = 0.0
    private var clicked = 0
    private var committed: Rect? = null
    private val storage = object : WorkspaceStore {
        override fun read(workspace: String, preset: String): String = fail("Fixed layout read a preset")
        override fun write(workspace: String, preset: String, layout: String) = fail("Fixed layout wrote a preset")
    }
    private val definition: WorkspaceBuilder.() -> Unit = {
        center { scene, box ->
            centerWidth = box.w
            scene.snapDrag("shape", Rect(10.0, 12.0, 20.0, 16.0),
                listOf(SnapTarget("target", Rect(80.0, 120.0, 40.0, 50.0))), preview = {}) { committed = it }
        }
        panel("one", "First", Dock.left(220.0)) { scene, box ->
            scene.item("app-action", box.copy(h = 32.0), "Run", role = Role.BUTTON) { clicked++ }
        }
        panel("two", "Second", Dock.Tab("one")) { _, _ -> }
        panel("three", "Third", Dock.right()) { _, _ -> }
        panel("extra", "Extra", Dock.Floating(fixedFloat)) { _, _ -> }
        panel("hidden", "Hidden", visible = false) { _, _ -> }
    }
    private val locked = Workspace("app", {}, store = storage, build = definition)

    private fun frame(workspace: Workspace = locked, at: Rect = large) {
        val scene = controls.scene(TestCanvas(), palette, 1.5)
        controls.describe(scene, at) { workspace.paint(scene, at) }
    }

    private fun hit(id: String) = controls.hits.single { it.id == id }.at.center

    @Test fun defaultHasNoLayoutGestureSplitterMenuOrAccessibleMutation() {
        frame()
        val original = locked.save()
        assertNull(locked.docking)
        assertFalse(locked.canDetach)
        assertFalse(locked.key(Key("f2")))
        locked.showPanels()
        frame()
        assertTrue(controls.hits.filter { it.track != null }.all { it.id == "shape" })
        val nodes = controls.semantics.nodes
        assertTrue(nodes.none { it.info.role == Role.SPLITTER || it.info.role == Role.MENU })
        assertEquals(setOf("app/dock/tab/one", "app/dock/tab/two"),
            nodes.filter { it.info.id.startsWith("app/dock/") && it.info.acts.isNotEmpty() }.map { it.info.id }.toSet())
        val tab = hit("app/dock/tab/one")
        for (from in listOf(tab, Pt(220.0, 50.0), Pt(440.0, 345.0), Pt(578.0, 488.0))) {
            controls.press(from)
            controls.move(Pt(1500.0, -300.0))
            assertFalse(locked.dragging)
            frame()
            controls.release(Pt(1500.0, -300.0))
            assertEquals(original, locked.save())
        }
        assertTrue(locked.isFloating("extra"), "declared floating panel is fixed in place")
        assertFalse(locked.show("hidden"))
        assertFalse(locked.close("one"))
        assertFalse(locked.collapse("one"))
        assertFalse(locked.dock("one", Dock.right()))
        assertFalse(locked.detach("one"))
        assertEquals(original, locked.save())
    }

    @Test fun appClicksTabSelectionResponsiveSizingAndCanvasSnapsStillWork() {
        frame()
        val initialWidth = centerWidth
        val action = hit("app-action")
        controls.press(action)
        controls.release(action)
        assertEquals(1, clicked)
        val tab = hit("app/dock/tab/two")
        controls.press(tab)
        controls.release(tab)
        frame()
        assertTrue(locked.isSelected("two"))
        val first = controls.semantics.nodes.single { it.info.id == "app/dock/tab/one" }
        assertTrue(controls.perform(first.serial, Act.FOCUS))
        assertTrue(controls.perform(first.serial, Act.PRESS))
        assertTrue(locked.isSelected("one"))
        val shape = hit("shape")
        controls.press(shape)
        controls.release(shape + Pt(68.0, 2.0))
        assertEquals(Rect(80.0, 14.0, 20.0, 16.0), committed)
        val before = locked.save()
        frame(at = large.copy(w = 450.0))
        assertTrue(centerWidth < initialWidth)
        frame()
        assertEquals(initialWidth, centerWidth)
        assertEquals(before, locked.save())
    }

    @Test fun savedCustomLayoutIsRefusedAndTheStoreIsNotEvenConsulted() {
        val unlocked = Workspace("app", {}, docking = DockOptions(), build = definition)
        frame(unlocked)
        assertTrue(controls.hits.any { it.id == "app/dock/drag/one" })
        val serial = controls.semantics.nodes.single { it.info.id == "app/dock/close/one" }.serial
        unlocked.close("one")
        unlocked.dock("two", Dock.Floating(Rect(5.0, 8.0, 180.0, 260.0)))
        val snapshot = unlocked.layout.move(DockTabs(listOf("three")), DockDrop.Free(fixedFloat, true)).encode()
        val expected = locked.save()
        assertFalse(locked.restore(snapshot))
        assertFalse(locked.restorePreset("last session"))
        locked.savePreset("last session")
        frame()
        assertFalse(controls.perform(serial, Act.PRESS))
        assertEquals(expected, locked.save())
        assertTrue(locked.isSelected("one"))
        assertFalse(locked.isDetached("three"))
    }

    @Test fun overflowInAFixedStripExposesSelectionOnlyAndCyclesThroughEveryTab() {
        val many = Workspace("tiny", {}) {
            repeat(8) { i -> panel("t$i", "Tab $i", if (i == 0) Dock.left(140.0) else Dock.Tab("t0")) { _, _ -> } }
        }
        repeat(8) { i ->
            frame(many)
            val current = "t$i"
            assertTrue(many.isSelected(current))
            val next = hit("tiny/dock/select/1/$current")
            controls.press(next)
            controls.release(next)
            assertTrue(controls.hits.none { it.track != null })
            assertFalse(many.key(Key("f2")))
        }
        assertTrue(many.isSelected("t0"))
    }
}
