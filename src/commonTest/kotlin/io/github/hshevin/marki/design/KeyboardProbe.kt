package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

/** Shared input sequence for the native window and mapped embedding probes. */
internal class KeyboardProbe : WindowContent {
    lateinit var state: UiState
    val opened = mutableListOf<Int>()
    private val scroll = ScrollState()
    var marker: Int? = null
    var paints = 0
    val theme = Theme(false)

    fun content(window: Window): WindowContent {
        state = UiState(window, animate = false)
        return this
    }

    override fun paint(scene: Scene, bounds: Rect) {
        marker = null
        paints++
        state.paint(scene, Rect(0.0, 0.0, 300.0, 160.0), theme) {
            scrollArea("pane", "Items", scroll) { viewport ->
                val visible = viewport.rows(64, 40.0, extra = 1)
                navigableCollection("items", "Items", 64, CollectionNavigation(40.0) { CollectionTarget("i$it") }) {
                    layout("rows", LayoutPolicy { m ->
                        for (i in m.indices) m.measure(i, m.width)
                        LayoutResult(64 * 40.0) {
                            for (i in indices) place(i, 0.0, (i + visible.first) * 40.0)
                        }
                    }) {
                        for (i in visible) collectionItem("i$i", "Row $i", i,
                            measure = { ControlSize(60.0, 40.0) }, onPress = { opened += i }) {
                            if (state.focused) marker = i
                            fill(bounds, if (state.focused) Rgba(233, 38, 17) else Rgba(20, 24, 26))
                        }
                    }
                }
            }
        }
    }

    fun checkFocus(surface: Surface, index: Int) {
        assertEquals(index, marker)
        val tree = surface.semantics
        val focus = tree.nodes.single { it.info.focused }
        assertEquals(index, focus.info.index)
        assertEquals("i$index", focus.info.id)
        assertEquals(focus.serial, tree.focus)
        assertEquals(focus.info.at, surface.targets.single { it.id == focus.info.id }.at)
    }
}
