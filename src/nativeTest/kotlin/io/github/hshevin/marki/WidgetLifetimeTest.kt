@file:OptIn(kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.design.ListViewport

import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*

class WidgetLifetimeTest {
    private val controls = Controls {}
    private val bounds = Rect(0.0, 0.0, 300.0, 240.0)
    private class Command { var fired = -1 }

    private fun draw(menu: Boolean, command: Command): WeakReference<Scene> {
        val scene = controls.scene(TestCanvas(), palette, 1.0)
        controls.describe(scene, bounds) {
            if (menu) {
                val choices = List(30) { i -> MenuEntry("row-$i", "选项 $i") { command.fired = i } }
                MenuSession(choices).paint(scene, "menu", "菜单", bounds, bounds, {}, {})
            } else {
                ListViewport().layout(scene, "items", "列表", bounds, 30, 30.0, 0, { i ->
                    ListRow("row-$i", "选项 $i") { command.fired = i }
                }, {}) { _, _, _ -> }
            }
        }
        return WeakReference(scene)
    }

    private fun exercise(menu: Boolean): WeakReference<Command> {
        val command = Command()
        val previous = draw(menu, command)
        GC.collect()
        assertNull(previous.get())
        val bar = controls.semantics.nodes.single { it.info.role == Role.SCROLL_BAR }
        assertTrue(controls.perform(bar.serial, Act.INCREMENT))
        val row = controls.semantics.nodes.single { it.info.index == 2 }
        assertTrue(controls.perform(row.serial, Act.PRESS))
        assertEquals(2, command.fired)
        return WeakReference(command)
    }

    @Test fun actionsOutliveTheSceneButNotTheirMenuOrList() {
        controls.enableSemantics()
        val menu = exercise(true)
        val list = exercise(false)
        GC.collect()
        assertNull(menu.get())
        controls.clear()
        GC.collect()
        assertNull(list.get())
    }
}
