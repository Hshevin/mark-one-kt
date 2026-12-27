package io.github.hshevin.marki

import kotlin.test.*

class WorkspaceTest {
    private val controls = Controls {}.apply { enableSemantics() }
    private val bounds = Rect(30.0, 40.0, 920.0, 620.0)
    private val outer = Rect(0.0, 0.0, 1000.0, 700.0)
    private var density = 2.0
    private var centerClicks = 0
    private var paints = mutableListOf<String>()
    private var invalidations = 0
    private val store = MemoryWorkspaceStore()
    private val workspace = Workspace("studio", { invalidations++ }, docking = DockOptions(), store = store) {
        center(220.0, 130.0) { scene, box ->
            assertEquals(Pt.ZERO, box.topLeft)
            scene.hit("canvas", box, "Canvas") { centerClicks++ }
        }
        panel("tools", "工具", Dock.left(180.0)) { _, _ -> paints += "tools" }
        panel("layers", "图层", Dock.right(260.0)) { _, _ -> paints += "layers" }
        panel("history", "历史", Dock.Tab("layers")) { _, _ -> paints += "history" }
        panel("props", "属性", Dock.bottom(200.0, "layers")) { _, _ -> paints += "props" }
    }

    private fun frame(at: Rect = bounds): TestCanvas {
        val canvas = TestCanvas()
        paints = mutableListOf()
        val scene = controls.scene(canvas, palette, density)
        controls.describe(scene, outer) {
            scene.inside(Rect(10.0, 10.0, 980.0, 680.0)) {
                workspace.paint(scene, at.translate(-10.0, -10.0))
            }
        }
        assertEquals(0, canvas.depth)
        return canvas
    }

    private fun hit(part: String) = controls.hits.single { it.id == "studio/dock/$part" }.at.center
    private fun press(id: String) = hit(id).also { assertTrue(controls.press(it)) }
    private fun at(x: Double, y: Double) = bounds.topLeft + Pt(x, y)
    private fun click(id: String) { controls.release(press(id)); frame() }

    @Test fun theThresholdIsLogicalAndSelectionAndReorderingHappenOnlyOnRelease() {
        frame()
        val saved = workspace.save()
        val start = press("drag/history")
        controls.move(start + Pt(4.0, 0.0))
        assertFalse(workspace.dragging)
        frame()
        assertEquals(saved, workspace.save())
        controls.release(start + Pt(4.0, 0.0))
        frame()
        assertTrue(workspace.isSelected("history"))
        assertEquals(listOf("tools", "history", "props"), paints)
        val next = workspace.save()
        val from = press("drag/history")
        controls.move(from + Pt(-4.1, 0.0))
        assertTrue(workspace.dragging)
        val over = hit("drag/layers") - Pt(10.0, 0.0)
        controls.move(over)
        assertTrue("调整标签顺序" in frame().labels)
        assertEquals(next, workspace.save())
        controls.release(over)
        assertEquals(listOf("history", "layers"), workspace.layout.tabs("layers")?.ids)
    }

    @Test fun movingToCenterFloatsWithoutStealingHitsAndCancelNeverCommits() {
        frame()
        val saved = workspace.save()
        val target = at(420.0, 180.0)
        val initial = controls.hits.map { it.id }
        press("drag/history")
        controls.move(target)
        val canvas = frame()
        assertTrue("窗口内浮动" in canvas.labels)
        assertEquals(initial, controls.hits.map { it.id })
        assertEquals("canvas", controls.hits.hitAt(target)?.id)
        assertEquals(saved, workspace.save())
        controls.cancel()
        controls.release(target)
        assertEquals(saved, workspace.save())
        assertFalse(workspace.dragging)
        frame()
        press("drag/history")
        controls.move(target)
        frame()
        val preview = workspace.drag!!.preview!!
        controls.release(target)
        frame()
        assertTrue(workspace.isFloating("history"))
        assertEquals(preview.layout, workspace.layout)
        val box = workspace.layout.floating.single().bounds
        assertEquals(preview.bounds, box)
        val blank = bounds.topLeft + box.center
        controls.press(blank)
        controls.release(blank)
        assertEquals(0, centerClicks)
        val originalSize = workspace.save()
        val grip = press("size/1")
        controls.move(grip + Pt(30.0, 20.0))
        frame()
        assertEquals(originalSize, workspace.save())
        controls.cancel()
        frame()
        assertEquals(originalSize, workspace.save())
        press("size/1")
        controls.release(grip + Pt(30.0, 20.0))
        assertEquals(box.w + 30, workspace.layout.floating.single().bounds.w)
    }

    @Test fun allFourEdgesNestedSplitsTabGroupingAndGroupGripsAreReachable() {
        val positions = listOf(at(2.0, 250.0), at(918.0, 250.0), at(400.0, 1.0), at(400.0, 619.0))
        for ((i, side) in DockSide.entries.withIndex()) {
            workspace.reset()
            frame()
            press("drag/history")
            controls.move(positions[i])
            val expected = assertNotNull(workspace.drag?.preview)
            frame()
            controls.release(positions[i])
            val split = assertIs<DockSplit>(workspace.layout.root)
            assertEquals(side, split.side)
            assertEquals(expected.layout, workspace.layout)
            assertEquals(listOf("history"), split.pane.panels())
        }
        workspace.reset()
        frame()
        press("group/layers")
        controls.release(at(80.0, 260.0))
        assertEquals(listOf("tools", "layers", "history"), workspace.layout.tabs("history")?.ids)
        frame()
        press("drag/layers")
        controls.release(at(100.0, 595.0))
        frame()
        assertEquals(listOf("tools", "history"), workspace.layout.tabs("tools")?.ids)
        assertEquals(listOf("layers"), workspace.layout.tabs("layers")?.ids)
        workspace.show("tools")
        frame()
        assertTrue(hit("drag/layers").y > hit("drag/tools").y)
    }

    @Test fun splitterDragAndAccessibleRangeRespectMinimaAndCaptureLifetime() {
        frame()
        val id = "split/LEFT/1/tools"
        val start = press(id)
        val saved = workspace.save()
        controls.move(start + Pt(-200.0, 0.0))
        frame()
        assertEquals(bounds.x + 140, hit(id).x)
        assertEquals(saved, workspace.save())
        controls.cancel()
        frame()
        assertEquals(start, hit(id))
        press(id)
        controls.release(start + Pt(50.0, 0.0))
        frame()
        assertEquals(bounds.x + 230, hit(id).x)
        val splitter = controls.semantics.nodes.single { it.info.id.endsWith(id) }
        assertTrue(controls.perform(splitter.serial, Act.INCREMENT))
        assertTrue(controls.perform(splitter.serial, Act.INCREMENT))
        frame()
        assertEquals(bounds.x + 250, hit(id).x)
        workspace.collapse("tools")
        frame()
        assertFalse(controls.perform(splitter.serial, Act.INCREMENT))
        click("expand/tools")
        assertEquals(bounds.x + 250, hit(id).x)
    }

    @Test fun presetsKeepContentAndCommandsAndStaleReleasesCannotResurrectPanels() {
        frame()
        workspace.savePreset("painting")
        val saved = workspace.save()
        press("drag/layers")
        controls.move(at(400.0, 300.0))
        assertTrue(workspace.close("layers"))
        frame()
        controls.release(at(400.0, 300.0))
        assertFalse(workspace.isOpen("layers"))
        assertFalse(workspace.dragging)
        assertTrue(workspace.dock("props", Dock.Floating(Rect(840.0, 550.0, 230.0, 170.0))))
        workspace.savePreset("inspect")
        val second = workspace.save()
        assertFalse(workspace.restore("broken"))
        assertFalse(workspace.restorePreset("missing"))
        assertEquals(second, workspace.save())
        assertTrue(workspace.restorePreset("painting"))
        assertEquals(saved, workspace.save())
        assertTrue(workspace.restorePreset("inspect"))
        density = 1.25
        val small = bounds.copy(w = 340.0, h = 220.0)
        frame(small)
        assertTrue(small.contains(hit("drag/props")))
        assertEquals(second, workspace.save())
        workspace.reset()
        assertEquals(saved, workspace.save())
        assertFalse(workspace.show("not found"))
        assertFalse(workspace.dock("tools", Dock.Tab("missing")))
        assertTrue(invalidations > 0)
    }

    @Test fun aKeyboardOrReaderCanSelectMergeCloseAndReopenWithoutDragging() {
        frame()
        fun invoke(id: String) {
            val item = controls.semantics.nodes.single { it.info.id == "studio/dock/$id" }
            assertTrue(controls.perform(item.serial, Act.FOCUS))
            assertTrue(controls.perform(item.serial, Act.PRESS))
            frame()
        }
        invoke("tab/history")
        assertTrue(workspace.isSelected("history"))
        invoke("actions/history")
        invoke("move/tab/tools")
        assertEquals(listOf("tools", "history"), workspace.layout.tabs("tools")?.ids)
        invoke("close/history")
        assertFalse(workspace.isOpen("history"))
        workspace.panelIds.forEach { workspace.close(it) }
        frame()
        assertTrue(workspace.key(Key("f2")))
        frame()
        assertTrue(workspace.key(Key("down")))
        assertTrue(workspace.key(Key("enter")))
        frame()
        assertTrue(workspace.isOpen("tools"))
        assertTrue(workspace.key(Key("f2")))
        frame()
        invoke("reset")
        assertTrue(workspace.panelIds.all { workspace.isOpen(it) })
    }

    @Test fun nestedSplitsOnTheSameSideKeepSeparateLiveAccessibleHandles() {
        val nested = Workspace("nested", {}, docking = DockOptions()) {
            panel("first", "First", Dock.left(430.0)) { _, _ -> }
            panel("second", "Second", Dock.left(190.0, "first")) { _, _ -> }
        }
        fun draw(): List<SemanticNode> {
            val scene = controls.scene(TestCanvas(), palette, 1.0)
            controls.describe(scene, outer) { nested.paint(scene, bounds) }
            return controls.semantics.nodes.filter { it.info.role == Role.SPLITTER }
        }
        val bars = draw()
        assertEquals(listOf(190.0, 430.0), bars.map { it.info.range?.current })
        assertTrue(controls.perform(bars.first().serial, Act.INCREMENT))
        assertEquals(listOf(200.0, 430.0), draw().map { it.info.range?.current })
        assertTrue(controls.perform(bars.last().serial, Act.DECREMENT))
        assertEquals(listOf(200.0, 420.0), draw().map { it.info.range?.current })
    }

    @Test fun panelMenuCanReorderSplitAndMoveWithoutPointerCapture() {
        frame()
        fun invoke(id: String) {
            val entry = controls.semantics.nodes.single { it.info.id == "studio/dock/$id" }
            assertTrue(controls.perform(entry.serial, Act.PRESS))
            frame()
        }
        fun adjust(id: String) {
            invoke("actions/layers")
            invoke("move/adjust")
            invoke("adjust/$id")
        }
        adjust("tab/1")
        assertEquals(listOf("history", "layers"), workspace.layout.tabs("layers")?.ids)
        adjust("split/BOTTOM")
        assertEquals(listOf("layers"), workspace.layout.tabs("layers")?.ids)
        assertTrue(hit("drag/layers").y > hit("drag/history").y)
        workspace.dock("layers", Dock.Floating(Rect(90.0, 130.0, 260.0, 320.0)))
        workspace.collapse("layers")
        frame()
        adjust("float/1")
        assertEquals(Rect(114.0, 130.0, 260.0, 320.0), workspace.layout.frameOf("layers")?.bounds)
    }

    @Test fun invalidDeclarationsFailBeforeAFrameIsDrawn() {
        assertFailsWith<IllegalArgumentException> {
            Workspace("demo", {}) { repeat(2) { panel("same", "Panel") { _, _ -> } } }
        }
        assertFailsWith<IllegalArgumentException> {
            Workspace("demo", {}) { panel("a", "Panel", Dock.Tab("missing")) { _, _ -> } }
        }
        assertFailsWith<IllegalArgumentException> {
            Workspace("demo", {}) { center(Double.NaN) { _, _ -> } }
        }
    }
}
