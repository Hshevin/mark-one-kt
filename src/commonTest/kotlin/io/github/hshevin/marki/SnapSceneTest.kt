package io.github.hshevin.marki

import kotlin.test.*

class SnapSceneTest {
    private val controls = Controls {}
    private val transform = SnapTransform(2.0, Pt(12.0, 4.0))
    private val original = Rect(20.0, 30.0, 20.0, 30.0)
    private val target = SnapTarget("reference", Rect(80.0, 110.0, 20.0, 20.0))
    private val commits = mutableListOf<Rect>()
    private var started = 0
    private var bypass = false
    private var preview: SnapResult? = null

    private fun draw(): TestCanvas {
        val canvas = TestCanvas()
        val scene = controls.scene(canvas, palette, 2.0)
        scene.inside(Rect(30.0, 50.0, 480.0, 400.0)) {
            scene.snapDrag("item", original, listOf(target), transform,
                bypass = { bypass }, start = { started++ }, preview = { preview = it }) { commits += it }
            preview?.let { scene.snapGuides(it, transform) }
        }
        assertEquals(1, controls.hits.size)
        return canvas
    }

    @Test fun stagedMovesUseThePressTransformAndKeepTheOriginalTargetForRelease() {
        draw()
        val start = controls.hits.single().at.center
        val end = start + Pt(116.0, 40.0)
        assertTrue(controls.press(start))
        assertNull(preview)
        controls.move(end)
        val snapped = original.translate(60.0, 20.0)
        assertEquals(snapped, preview?.bounds)
        assertEquals(listOf("30"), draw().labels)
        assertTrue(commits.isEmpty())
        controls.cancel()
        controls.release(end)
        assertNull(preview)
        assertTrue(commits.isEmpty())
        draw()
        controls.press(start)
        controls.release(end)
        assertEquals(listOf(snapped), commits)
        assertNull(preview)
        assertEquals(2, started)
    }

    @Test fun bypassIsSampledAtReleaseAndStationaryClicksNeverEditTheModel() {
        draw()
        val start = controls.hits.single().at.center
        controls.press(start)
        controls.release(start)
        assertTrue(commits.isEmpty())
        controls.press(start)
        val end = start + Pt(116.0, 40.0)
        controls.move(end)
        assertNotNull(preview?.x)
        bypass = true
        controls.release(end)
        assertEquals(listOf(original.translate(58.0, 20.0)), commits)
        assertNull(preview)
    }
}
