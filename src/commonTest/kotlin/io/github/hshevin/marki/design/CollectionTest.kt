package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class CollectionTest {
    private class Grid : SurfacePeer, AutoCloseable {
        val surface = Surface(this, object : SurfaceContent {})
        val ui = UiState(surface, "grid", animate = false)
        val outer = Rect(18.125, 22.25, 412.0, 310.0)
        val area = Rect(7.25, 13.75, 310.0, 80.0)
        var count = 1_000_000
        var start = 0
        var scope = "shelf"
        var swapped = false
        var show = true
        var selected = 2
        var focused: Int? = null
        var pressed = -1
        var more = -1
        var disabled = -1
        var drawn = mutableListOf<Int>()
        var captions = 0
        var declared = 0
        var redraws = 0
        val theme = Theme(false)
        init { surface.refreshForInput = ::draw }

        override fun redraw() { redraws++ }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
        override fun endEdit(): String? = null
        override fun place(box: Rect, style: FieldStyle) {}
        override fun copy(text: String) = false
        override fun close() = surface.close()
        fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }
        fun items() = surface.semantics.nodes.filter { it.info.parent == "records" }

        fun draw() {
            declared = 0
            drawn.clear()
            focused = null
            captions = 0
            surface.frame(1.25) { hits, hover, down ->
                val scene = Scene(MeasuredCanvas(), theme.palette.colors(), 1.25, hits, hover, down)
                surface.describe(scene, outer) {
                    scene.inside(outer) {
                        scene.scope(scope) {
                            if (show) ui.paintOverlay(scene, area, Rect(0.0, 0.0, outer.w, outer.h), theme) {
                                collection("records", "Records", count) {
                                    val first = start
                                    val height = ((count + 1) / 2) * 40.0
                                    layout("layout", LayoutPolicy { s ->
                                        for (i in s.indices) s.measure(i, s.width / 2)
                                        LayoutResult(height) {
                                            for (i in indices) place(i, i % 2 * width / 2, (i + first) / 2 * 40.0)
                                        }
                                    }) {
                                        for (i in first until minOf(count, first + 12)) {
                                            declared++
                                            val key = if (swapped && i < 2) 1 - i else i
                                            layout("cell-$key", LayoutPolicy { cell ->
                                                cell.measure(0, cell.width - 30)
                                                cell.measure(1, 30.0)
                                                cell.measure(2, 10.0)
                                                LayoutResult(40.0) {
                                                    place(0, 0.0, 0.0)
                                                    place(1, width - 30, 0.0)
                                                    place(2, 0.0, 0.0)
                                                }
                                            }) {
                                                collectionItem("file-$key", "File $key", i, enabled = key != disabled,
                                                    selected = key == selected, hint = "Open $key", subject = "key$key",
                                                    measure = { ControlSize(90.0, 40.0) }, onPress = { pressed = key }) {
                                                    drawn += key
                                                    if (state.focused) focused = key
                                                }
                                                button("more-$key", "…", size = Size(height = 36.0)) { more = key }
                                                custom("art-$key", Size(height = 10.0)) { captions++ }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test fun rootIdsAndNestedLayoutExposeOnlyVisibleControlsAndBothNeighborRows() = Grid().use { g ->
        g.draw()
        assertEquals(12, g.declared)
        assertTrue(g.surface.semantics.nodes.isEmpty())
        assertEquals(listOf(0, 1, 2, 3), g.drawn)
        g.surface.enableSemantics()
        g.ui.scroll.scrollTo(120.0)
        g.start = 2
        g.draw()
        val parent = g.node("records")
        assertEquals(Role.LIST, parent.info.role)
        assertEquals(g.count, parent.info.count)
        val viewport = g.area.translate(g.outer.x, g.outer.y)
        val bar = g.node("grid.scroll").info.at
        assertEquals(10.0, bar.w)
        assertEquals(viewport.copy(w = viewport.w - bar.w), parent.info.at)
        assertEquals(bar.left, parent.info.at.right)
        assertEquals(12, g.declared)
        assertEquals(listOf(6, 7, 8, 9), g.drawn)
        assertEquals(4, g.captions)
        assertEquals((4..11).toList(), g.items().map { it.info.index })
        for (node in g.items()) {
            val info = node.info
            val i = info.index
            assertEquals(parent.serial, node.parent)
            assertEquals("file-$i", info.id)
            assertEquals("Open $i", info.hint)
            assertEquals(Role.ITEM, info.role)
            assertEquals(g.count, info.count)
            assertEquals(i !in 6..9, info.offscreen)
            if (info.offscreen) {
                assertEquals(setOf(Act.REVEAL), info.acts)
                assertFalse(g.surface.perform(node.serial, Act.PRESS))
                assertFalse(g.surface.perform(node.serial, Act.FOCUS))
                assertFalse(g.surface.targets.any { it.id == info.id || it.id == "more-$i" })
            } else {
                assertEquals(info.at, g.surface.targets.single { it.id == info.id }.at)
                assertNull(g.node("more-$i").info.parent)
            }
        }
        assertEquals(-1, g.pressed)
    }

    @Test fun revealMovesOnlyThePageAndKeepsTheItemIdentityAndSelection() = Grid().use { g ->
        g.surface.enableSemantics()
        g.draw()
        val before = g.node("file-5")
        val redraws = g.redraws
        assertTrue(g.surface.perform(before.serial, Act.REVEAL))
        assertEquals(40.0, g.ui.scroll.offset)
        assertTrue(g.redraws > redraws)
        g.draw()
        val after = g.node("file-5")
        assertEquals(before.serial, after.serial)
        assertFalse(after.info.offscreen)
        assertFalse(g.surface.perform(after.serial, Act.REVEAL))
        assertTrue(g.surface.perform(after.serial, Act.FOCUS))
        g.draw()
        assertEquals(5, g.focused)
        assertTrue(g.node("file-2").info.selected)
        assertEquals(-1, g.pressed)
        assertTrue(g.surface.perform(after.serial, Act.PRESS))
        assertEquals(5, g.pressed)
        g.draw()
        val more = g.node("more-5").info.at.center
        g.surface.press(more)
        g.surface.release(more)
        assertEquals(5, g.more)
        g.draw()
        assertTrue(g.surface.perform(g.node("file-0").serial, Act.REVEAL))
        assertEquals(0.0, g.ui.scroll.offset)
    }

    @Test fun disabledItemsHaveNoActionsAndStaleRevealsCannotAffectAReplacement() = Grid().use { g ->
        g.surface.enableSemantics()
        g.disabled = 5
        g.draw()
        val stale = g.node("file-4").serial
        val disabled = g.node("file-5")
        assertTrue(disabled.info.acts.isEmpty())
        assertFalse(g.surface.perform(disabled.serial, Act.REVEAL))
        g.scope = "changed"
        g.surface.invalidate()
        assertFalse(g.surface.perform(stale, Act.REVEAL))
        assertEquals(0.0, g.ui.scroll.offset)
        val current = g.node("file-4").serial
        g.ui.clear()
        assertFalse(g.surface.perform(current, Act.REVEAL))
        assertEquals(0.0, g.ui.scroll.offset)
    }

    @Test fun focusFollowsKeysAfterReorderAndPartialRowsStayInteractive() = Grid().use { g ->
        g.surface.keyboardNavigation = true
        g.draw()
        val first = g.node("file-0").serial
        assertTrue(g.surface.perform(first, Act.FOCUS))
        g.swapped = true
        g.ui.scroll.scrollTo(16.5)
        g.draw()
        assertEquals(first, g.node("file-0").serial)
        assertEquals(0, g.focused)
        assertEquals(1, g.node("file-0").info.index)
        assertEquals(23.5, g.node("file-0").info.at.h)
        assertEquals(16.5, g.node("file-5").info.at.h)
        assertTrue(g.node("file-6").info.offscreen)
        assertTrue(g.surface.perform(first, Act.PRESS))
        assertEquals(0, g.pressed)
    }

    @Test fun nearTheEndTheProviderDeclaresOnlyTheLastPageAndItsPredecessor() = Grid().use { g ->
        g.surface.enableSemantics()
        g.draw()
        g.start = g.count - 6
        g.ui.scroll.scrollTo(g.ui.scroll.maximum)
        g.draw()
        assertEquals(6, g.declared)
        assertEquals((g.count - 4 until g.count).toList(), g.drawn)
        val previous = g.node("file-999995")
        assertTrue(previous.info.offscreen)
        assertTrue(g.surface.perform(previous.serial, Act.REVEAL))
        assertEquals(g.ui.scroll.maximum - 40.0, g.ui.scroll.offset)
        g.draw()
        assertFalse(g.node("file-999995").info.offscreen)
        assertEquals(previous.serial, g.node("file-999995").serial)
    }

    @Test fun onlyAnActualNeighborInTheNestedClipCanRequestReveal() = Grid().use { g ->
        g.surface.enableSemantics()
        g.surface.frame(1.0) { hits, hover, down ->
            val scene = Scene(MeasuredCanvas(), g.theme.palette.colors(), 1.0, hits, hover, down)
            g.surface.describe(scene, g.outer) {
                g.ui.paint(scene, g.outer.copy(h = 80.0), g.theme) {
                    collection("records", "Rows", 4) {
                        layout("crop", LayoutPolicy { s ->
                            for (i in s.indices) s.measure(i, s.width)
                            LayoutResult(120.0) {
                                place(0, 0.0, 0.0)
                                place(1, 0.0, 80.0)
                                place(2, width + 1.0, 80.0)
                                place(3, 0.0, 120.0)
                            }
                        }) {
                            for (i in 0..3) collectionItem("file-$i", "File $i", i,
                                measure = { ControlSize(48.0, 40.0) }, onPress = {}) {}
                        }
                        spacer()
                        text("after", "Footer", size = Size(height = 120.0))
                    }
                }
            }
        }
        assertEquals(listOf(0, 1), g.items().map { it.info.index })
        assertTrue(g.node("file-1").info.offscreen)
        assertFalse(g.surface.targets.any { it.id == "file-1" })
    }

    @Test fun rejectMissingParentsDuplicatePositionsAndInvalidIndices() {
        fun Ui.entry(i: Int, id: String) = collectionItem(id, id, i, measure = { ControlSize(100.0, 36.0) },
            onPress = {}) {}
        fun checkPage(body: Ui.() -> Unit) = UiState().paint(
            Scene(MeasuredCanvas(), Theme(false).palette.colors(), 1.0, mutableListOf(), null, null),
            Rect(0.0, 0.0, 210.0, 160.0), Theme(false), body = body)
        assertFailsWith<IllegalArgumentException> { checkPage { entry(0, "x") } }
        assertFailsWith<IllegalArgumentException> { checkPage { collection("c", "C", 1) { entry(1, "x") } } }
        assertFailsWith<IllegalArgumentException> {
            checkPage { collection("c", "C", 3) { entry(0, "x"); entry(0, "y") } }
        }
    }
}
