package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class ReaderRowsTest {
    @Test fun artworkUsesWholeRowButActivationAndRevealUseInsetHit() = ReaderHost().use { h ->
        val scroll = ScrollState()
        val rows = { i: Int -> Rect(7.0, i * 50.0, 210.0, 50.0) }
        var opened = -1
        var secondary = -1
        val drawn = mutableMapOf<Int, Rect>()
        h.area = h.area.copy(h = 100.0)
        h.body = {
            scrollArea("s", "Comments", scroll) { view ->
                val nav = CollectionNavigation(50.0, rowBounds = rows) { CollectionTarget("row$it", "$it") }
                navigableCollection("list", "Comments", 1000, nav) {
                    collectionRows("layout", 50000.0, view.rows(1000, 1, rows), rows) { i ->
                        collectionItem("row$i", "Item $i", i, subject = "$i", hit = Rect(5.0, 6.0, 157.0, 32.0),
                            onPress = { opened = i }, custom = { box ->
                                drawn[i] = box
                                item("extra$i", Rect(175.0, 0.0, 32.0, 32.0), "Extra", role = Role.BUTTON) {
                                    secondary = i
                                }
                            })
                    }
                }
            }
        }
        h.paint()
        assertEquals(Rect(0.0, 0.0, 210.0, 50.0), drawn[0])
        assertEquals(Rect(29.0, 16.0, 157.0, 32.0), h.node("row0").info.at)
        assertEquals(49900.0, scroll.maximum)
        assertTrue(drawn.size <= 3)
        val extra = h.node("extra0").info.at.center
        h.surface.press(extra)
        h.surface.release(extra)
        assertEquals(0, secondary)
        assertEquals(-1, opened)
        h.paint()
        assertTrue(h.surface.perform(h.node("row0").serial, Act.PRESS))
        assertEquals(0, opened)
        h.paint()
        assertTrue(h.node("row2").info.offscreen)
        assertEquals(32.0, h.node("row2").info.at.h)
        assertTrue(h.surface.perform(h.node("row2").serial, Act.REVEAL))
        assertEquals(38.0, scroll.offset)
        h.paint()
        assertTrue(h.key("f6"))
        h.paint()
        assertEquals(h.node("row1").serial, h.surface.semantics.focus)
        assertTrue(h.key("down"))
        h.paint()
        assertTrue(h.key("space"))
        assertEquals(2, opened)
    }

    @Test fun variableColumnsUseNearestCenterWithoutScanningTheCollection() {
        var reads = 0
        val geometry = { index: Int ->
            reads++
            val line = index / 5
            val cell = index % 5
            val left = listOf(0, 160, 0, 90, 180)[cell]
            Rect(left.toDouble(), line * 100.0 + if (cell < 2) 0.0 else 50.0,
                if (cell < 2) 150.0 else 80.0, 42.0)
        }
        val nav = CollectionNavigation(42.0, rowBounds = geometry) { CollectionTarget("$it", enabled = it != 9) }
        assertEquals(4, nav.next("down", 1, 1000000, 200.0))
        assertEquals(1, nav.next("up", 4, 1000000, 200.0))
        assertEquals(8, nav.next("down", 6, 1000000, 200.0))
        assertEquals(999996, nav.next("up", 999999, 1000000, 200.0))
        assertTrue(reads < 250, "Read $reads bounds")
    }

    @Test fun standaloneReaderScrollRequestsRepaintAndModalPagingWorks() {
        var redraws = 0
        val controls = Controls {}.apply { enableSemantics() }
        val ui = UiState(onRedraw = { redraws++ })
        val area = Rect(0.0, 0.0, 320.0, 200.0)
        fun draw() {
            val scene = controls.scene(MeasuredCanvas(), Scheme.light.colors(), 1.0)
            controls.describe(scene, area) {
                ui.paintOverlay(scene, area, area, Theme(false)) {
                    anchoredPopup("note", true, "Note", area, onDismiss = {}) {
                        text("words", "Words ".repeat(500))
                    }
                }
            }
        }
        fun bar() = controls.semantics.nodes.single { it.info.id == "note.scroll" }
        draw()
        assertEquals(0, redraws)
        assertTrue(controls.perform(bar().serial, Act.INCREMENT))
        assertTrue(redraws > 0)
        draw()
        val before = bar().info.range!!.current
        assertTrue(ui.key(Key("pageDown")))
        draw()
        assertTrue(bar().info.range!!.current > before)
        assertTrue(ui.key(Key("end")))
        draw()
        assertEquals(bar().info.range!!.maximum, bar().info.range!!.current)
    }
}
