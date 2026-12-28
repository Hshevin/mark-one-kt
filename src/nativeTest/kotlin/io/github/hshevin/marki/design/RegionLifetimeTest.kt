@file:OptIn(kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*

class RegionLifetimeTest {
    private class Item {
        val title = stateOf("Title")
        val editor = TextField("editor", "Edit")
        var clicks = 0
    }

    private val host = Surface(object : SurfacePeer {
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit() = null
        override fun copy(text: String) = false
    }, object : SurfaceContent {})
    private val ui = UiState(host, animate = false)
    private val fonts = Any()

    private fun draw(item: Item?): Pair<WeakReference<Scene>, WeakReference<Canvas>> {
        val bounds = Rect(0.0, 0.0, 340.0, 200.0)
        val theme = Theme(false)
        val context = object : Canvas by MeasuredCanvas(), TextMeasurementCanvas {
            override val textMeasurementKey = fonts
        }
        lateinit var scene: Scene
        host.frame(1.0) { hits, hover, down ->
            scene = Scene(context, theme.palette.colors(), 1.0, hits, hover, down)
            host.describe(scene, bounds) {
                ui.paint(scene, bounds, theme) {
                    region("kept", Unit) { button("ok", "OK") {} }
                    if (item != null) region("removed", item) {
                        textField(item.editor)
                        button("run", item.title.value) { item.clicks++ }
                    }
                }
            }
        }
        return WeakReference(scene) to WeakReference(context)
    }

    private fun mount(): WeakReference<Item> {
        val item = Item()
        val (scene, canvas) = draw(item)
        GC.collect()
        assertNull(scene.get())
        assertNull(canvas.get())
        host.targets.single { it.id == "removed/run" }.run()
        assertEquals(1, item.clicks)
        assertEquals(1, item.title.observerCount)
        return WeakReference(item)
    }

    // Do not leave a temporary strong reference from get() on the stack being checked by GC.
    private fun closeLive(ref: WeakReference<Item>) {
        GC.collect()
        val item = assertNotNull(ref.get())
        host.close()
        assertEquals(0, item.title.observerCount)
    }

    @Test fun reusingASiblingDoesNotPinAnOldEditorOrActionAndCloseDropsLiveCaptures() {
        host.enableSemantics()
        val removed = mount()
        draw(null)
        GC.collect()
        assertNull(removed.get())
        val live = mount()
        closeLive(live)
        GC.collect()
        assertNull(live.get())
    }
}
