package io.github.hshevin.marki

import io.github.hshevin.marki.design.ListViewport

import kotlin.test.*

class VirtualListTest {
    private val controls = Controls {}
    private val bounds = Rect(0.0, 0.0, 480.0, 360.0)
    private val panel = Rect(40.0, 70.0, 210.0, 60.0)
    private val list = ListViewport(ScrollState(100_000.0))
    private var count = 10_000
    private var selected = 5_000
    private var actions = 0
    private var invalidations = 0
    private val read = mutableListOf<Int>()
    private val drawn = mutableListOf<Int>()

    private fun row(index: Int): ListRow {
        assertTrue(index in 0 until count)
        read += index
        return ListRow("item-$index", "第 ${index + 1} 行", enabled = index != 5_001, subject = "subject-$index") {
            selected = index
            actions++
        }
    }

    private fun frame(): List<SemanticNode> {
        read.clear()
        drawn.clear()
        val scene = controls.scene(TestCanvas(), palette, 1.5)
        controls.describe(scene, bounds) {
            list.layout(scene, "items", "列表", panel, count, 20.0, selected, ::row, { invalidations++ }) { i, at, entry ->
                assertEquals("item-$i", entry.id)
                assertTrue(at.bottom > 0 && at.top < panel.h)
                drawn += i
            }
        }
        return controls.semantics.nodes
    }

    private fun node(index: Int) = controls.semantics.nodes.single { it.info.index == index }

    @Test fun tenThousandRowsReadOnlyTheViewportAndTwoAccessibleNeighbors() {
        assertTrue(frame().isEmpty())
        assertEquals(listOf(5_000, 5_001, 5_002), drawn)
        assertEquals(drawn, read)
        assertEquals(listOf("item-5000", "item-5002", "items-scroll"), controls.hits.map { it.id })

        controls.enableSemantics()
        val nodes = frame()
        val parent = nodes.single { it.info.role == Role.LIST }
        assertEquals(count, parent.info.count)
        assertEquals((4_999..5_003).toList(), read)
        assertEquals(listOf(5_000, 5_001, 5_002), drawn)
        assertEquals(7, nodes.size)
        assertTrue(nodes.filterNot { it == parent }.all { it.parent == parent.serial })
        assertEquals(listOf(4_999, 5_003), nodes.filter { it.info.offscreen }.map { it.info.index })
        assertTrue(node(5_000).info.selected)
        assertFalse(node(5_001).info.enabled)
        assertTrue(node(5_001).info.acts.isEmpty())
        assertFalse(controls.perform(node(5_001).serial, Act.PRESS))
        assertFalse(controls.press(Pt(50.0, 98.0)))
        assertEquals(0, actions)
        val revision = controls.semantics.revision
        frame()
        assertEquals(revision, controls.semantics.revision)
        assertEquals(0, invalidations)
    }

    @Test fun revealKeepsTheRowIdentityAndDoesNotSelectItOrExposeAnOffscreenClick() {
        controls.enableSemantics()
        frame()
        val old = node(4_999)
        val edge = node(5_003)
        assertEquals(setOf(Act.REVEAL), edge.info.acts)
        assertFalse(controls.perform(edge.serial, Act.PRESS))
        assertFalse(controls.perform(edge.serial, Act.FOCUS))
        assertTrue(controls.perform(edge.serial, Act.REVEAL))
        assertEquals(1, invalidations)
        assertEquals(100_020.0, list.scroll.offset)
        assertEquals(0, actions)
        frame()
        assertEquals(edge.serial, node(5_003).serial)
        assertEquals(edge.info.subject, node(5_003).info.subject)
        assertFalse(node(5_003).info.offscreen)
        assertEquals(Rect(40.0, 110.0, 200.0, 20.0), node(5_003).info.at)
        assertFalse(controls.perform(old.serial, Act.REVEAL))
        assertTrue(controls.perform(edge.serial, Act.PRESS))
        assertEquals(5_003, selected)
        assertEquals(1, actions)
        frame()
        assertTrue(controls.perform(node(5_000).serial, Act.REVEAL))
        assertEquals(100_000.0, list.scroll.offset)
        assertEquals(1, actions)
    }

    @Test fun partialRowsClipToTheListAndFocusRevealsWithoutActivation() {
        list.scroll.layout(200_000.0, panel.h)
        list.scroll.scroll(4.5)
        controls.enableSemantics()
        frame()
        assertEquals((5_000..5_003).toList(), drawn)
        assertEquals((4_999..5_004).toList(), read)
        assertEquals(15.5, node(5_000).info.at.h)
        assertEquals(4.5, node(5_003).info.at.h)
        assertEquals(panel.bottom, node(5_003).info.at.bottom)
        assertFalse(controls.press(Pt(50.0, panel.bottom + 1)))
        val target = node(5_003)
        assertTrue(controls.perform(target.serial, Act.FOCUS))
        frame()
        assertEquals(target.serial, controls.semantics.focus)
        assertEquals(20.0, node(5_003).info.at.h)
        assertEquals(0, actions)
        count = 0
        val empty = frame().single()
        assertEquals(Role.LIST, empty.info.role)
        assertEquals(0, empty.info.count)
        assertTrue(drawn.isEmpty() && read.isEmpty() && controls.hits.isEmpty())
        assertEquals(0.0, list.scroll.offset)
        assertFalse(controls.perform(target.serial, Act.PRESS))
    }

    @Test fun aDisabledNeighborCanBeScrolledIntoViewWithoutEnablingIt() {
        controls.enableSemantics()
        frame()
        list.scroll.scroll(40.0)
        val bar = frame().single { it.info.role == Role.SCROLL_BAR }
        val before = node(5_001)
        assertTrue(before.info.offscreen)
        assertFalse(before.info.enabled)
        assertFalse(controls.perform(before.serial, Act.PRESS))
        assertTrue(controls.perform(bar.serial, Act.DECREMENT))
        frame()
        val visible = node(5_001)
        assertEquals(before.serial, visible.serial)
        assertFalse(visible.info.offscreen)
        assertFalse(visible.info.enabled)
        assertFalse(controls.perform(visible.serial, Act.PRESS))
        assertEquals(0, actions)
    }

    @Test fun keyboardSkipsDisabledRowsAndRevealsBothEndsWithoutScanningTheList() {
        fun key(name: String) = list.key(Key(name), count, 20.0, selected, ::row)
        frame()
        assertFalse(key("tab"))
        assertFalse(list.key(Key("up", command = true), count, 20.0, selected, ::row))
        assertTrue(key("down"))
        assertEquals(5_002, selected)
        assertTrue(key("up"))
        assertEquals(5_000, selected)
        assertTrue(key("pageDown"))
        assertEquals(5_003, selected)
        assertEquals(100_020.0, list.scroll.offset)
        assertTrue(key("pageUp"))
        assertEquals(5_000, selected)
        read.clear()
        assertTrue(key("end"))
        assertEquals(listOf(9_999), read)
        assertEquals(9_999, selected)
        assertEquals(list.scroll.maximum, list.scroll.offset)
        val before = actions
        assertTrue(key("down"))
        assertEquals(before, actions)
        assertTrue(key("home"))
        assertEquals(0, selected)
        assertEquals(0.0, list.scroll.offset)
        assertTrue(key("space"))
        assertTrue(key("enter"))
        assertEquals(before + 3, actions)
        assertFalse(list.key(Key("end"), 0, 20.0, -1, ::row))
    }

    @Test fun aWheelOrReplacementBetweenPressAndReleaseCannotSelectAnotherObject() {
        var objectId = "first"
        var fired: String? = null
        fun paint() {
            val scene = controls.scene(TestCanvas(), palette, 1.0)
            list.layout(scene, "list", "列表", panel, 20, 20.0, -1, { i ->
                val subject = "$objectId-$i"
                ListRow("row-$i", subject, subject = subject) { fired = subject }
            }, {}) { _, _, _ -> }
        }
        val point = Pt(55.0, 80.0)
        paint()
        assertTrue(controls.press(point))
        objectId = "second"
        paint()
        controls.release(point)
        assertNull(fired)
        assertTrue(controls.press(point))
        list.scroll.scroll(-20.0)
        paint()
        controls.release(point)
        assertNull(fired)
        assertTrue(controls.press(point))
        controls.release(point)
        assertEquals("second-16", fired)
    }

    @Test fun pageKeysReachTheLastAvailableRowEvenWhenTheBoundaryIsDisabled() {
        val view = ListViewport()
        var current = 1
        fun option(i: Int) = ListRow("row-$i", "选项 $i", enabled = i in 1..3) { current = i }
        view.layout(controls.scene(TestCanvas(), palette, 1.0), "list", "列表", panel,
            5, 20.0, current, ::option, {}) { _, _, _ -> }
        assertTrue(view.key(Key("pageDown"), 5, 20.0, current, ::option))
        assertEquals(3, current)
        assertTrue(view.key(Key("pageUp"), 5, 20.0, current, ::option))
        assertEquals(1, current)
    }

    @Test fun endBeforeTheFirstFrameRevealsOnlyTheSelectionThatWasKept() {
        fun checkSelection(keep: Boolean) {
            val view = ListViewport()
            selected = -1
            assertTrue(view.key(Key("end"), count, 20.0, selected, ::row))
            assertEquals(count - 1, selected)
            if (!keep) selected = 0
            val visible = mutableListOf<Int>()
            view.layout(controls.scene(TestCanvas(), palette, 1.0), "list", "列表", panel,
                count, 20.0, selected, ::row, {}) { i, _, _ -> visible += i }
            assertTrue(selected in visible)
        }
        checkSelection(false)
        checkSelection(true)
    }
}
