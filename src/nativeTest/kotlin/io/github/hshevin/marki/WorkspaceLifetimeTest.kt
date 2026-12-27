@file:OptIn(kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*

class WorkspaceLifetimeTest {
    private val controls = Controls {}
    private val area = Rect(0.0, 0.0, 840.0, 560.0)
    private var last: SnapResult? = null
    private val workspace = Workspace("desk", {}, docking = DockOptions()) {
        center { scene, _ ->
            scene.snapDrag("sun", Rect(15.0, 15.0, 50.0, 50.0), emptyList(),
                preview = { last = it }, commit = {})
            last?.let { scene.snapGuides(it) }
        }
        panel("a", "Layers", Dock.left()) { _, _ -> }
        panel("b", "Properties", Dock.Floating(Rect(500.0, 50.0, 220.0, 180.0))) { _, _ -> }
    }

    private fun frame(): WeakReference<Scene> {
        val scene = controls.scene(TestCanvas(), palette, 1.0)
        controls.describe(scene, area) { workspace.paint(scene, area) }
        return WeakReference(scene)
    }

    private fun verifyFrame() {
        val previous = frame()
        GC.collect()
        assertNull(previous.get(), "Only retain gesture data, never a borrowed drawing context")
    }

    @Test fun gestureAndMenuCallbacksNeverKeepThePreviousSceneAlive() {
        controls.enableSemantics()
        verifyFrame()
        for (id in listOf("desk/dock/drag/a", "desk/dock/size/1", "sun")) {
            val at = controls.hits.single { it.id == id }.at.center
            assertTrue(controls.press(at))
            controls.move(at + Pt(120.0, 180.0))
            verifyFrame()
            controls.cancel()
            verifyFrame()
        }
        assertNull(last)
        workspace.showPanels()
        verifyFrame()
        assertTrue(workspace.key(Key("escape")))
        workspace.closed()
        controls.clear()
    }
}
