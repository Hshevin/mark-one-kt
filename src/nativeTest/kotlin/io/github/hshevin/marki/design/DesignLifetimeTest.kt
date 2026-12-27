@file:OptIn(kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*

class DesignLifetimeTest {
    private class Model { var count = 0 }

    private val controls = Controls {}
    private val state = UiState()

    private fun draw(model: Model): WeakReference<Scene> {
        val theme = Theme(false)
        val scene = controls.scene(MeasuredCanvas(), theme.palette.colors(), 1.0)
        val bounds = Rect(0.0, 0.0, 580.0, 360.0)
        controls.describe(scene, bounds) {
            state.paint(scene, bounds, theme) {
                toolbar {
                    iconButton("add", Icon.ADD, "Add") { model.count++ }
                    spacer()
                    menuButton("menu", "More") {
                        listOf(MenuEntry("reset", "Reset") { model.count = 0 })
                    }
                }
                list("items", "List", 500) { index ->
                    ListRow("row.$index", "Item $index") { model.count = index }
                }
            }
        }
        return WeakReference(scene)
    }

    private fun exercise(): WeakReference<Model> {
        val model = Model()
        val scene = draw(model)
        GC.collect()
        assertNull(scene.get())
        controls.hits.single { it.id == "add" }.run()
        assertEquals(1, model.count)
        controls.hits.single { it.id == "row.2" }.run()
        assertEquals(2, model.count)
        controls.hits.single { it.id == "menu" }.run()
        val overlay = draw(model)
        GC.collect()
        assertNull(overlay.get())
        controls.hits.single { it.id == "reset" }.run()
        assertEquals(0, model.count)
        return WeakReference(model)
    }

    @Test fun regionActionsKeepModelsButNeverTheNativeDrawingContext() {
        controls.enableSemantics()
        val model = exercise()
        state.clear()
        controls.clear()
        GC.collect()
        assertNull(model.get())
    }
}
