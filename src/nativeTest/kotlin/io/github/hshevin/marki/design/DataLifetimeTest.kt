@file:OptIn(kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*

class DataLifetimeTest {
    private val ui = UiState()
    private val controls = Controls {}

    private fun draw(model: DataModel<Int>): WeakReference<Scene> {
        val theme = Theme(false)
        val scene = controls.scene(MeasuredCanvas(), theme.palette.colors(), 1.0)
        val bounds = Rect(0.0, 0.0, 320.0, 480.0)
        controls.describe(scene, bounds) {
            ui.paint(scene, bounds, theme) {
                table("table", "Table", model, Size(height = 192.0))
                tree("tree", "Tree", model, Size(height = 192.0))
            }
        }
        return WeakReference(scene)
    }

    private fun exercise(): WeakReference<DataModel<Int>> {
        val columns = List(4) { i -> DataColumn<Int>("c$i", "Column $i", comparator = compareBy { it }) { "$it" } }
        val model = DataModel(List(100) { it }, columns, Int::toString, parent = { if (it % 2 == 0) null else "${it - 1}" })
        val scene = draw(model)
        GC.collect()
        assertNull(scene.get())
        controls.hits.single { it.id == "tree.row.0.toggle" }.run()
        controls.hits.single { it.id == "table.header.c0" }.run()
        controls.hits.single { it.id == "table.row.2.cell.c0" }.run()
        assertEquals("2", model.selectedKey)
        assertEquals(51, model.count)
        return WeakReference(model)
    }

    @Test fun neitherDataBindingsNorReaderActionsRetainTheDrawingContext() {
        controls.enableSemantics()
        val ref = exercise()
        ui.clear()
        controls.clear()
        GC.collect()
        assertNull(ref.get())
    }
}
