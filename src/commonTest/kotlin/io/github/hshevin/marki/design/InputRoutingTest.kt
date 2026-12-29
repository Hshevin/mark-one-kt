package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class InputRoutingTest {
    private class Page : AutoCloseable {
        val area = Rect(10.25, 14.5, 494.0, 275.0)
        val point = area.topLeft + Pt(70.0, 79.0)
        val ui = UiState(animate = false)
        val controls = Controls {}.also { it.enableSemantics() }
        val model = DataModel(List(53) { "R$it" },
            listOf(DataColumn<String>("value", "Value", width = 124.0) { it }), { it })
        private val theme = Theme(false)

        fun draw(content: Ui.() -> Unit): Map<String, Double> {
            val scene = controls.scene(MeasuredCanvas(), theme.palette.colors(), 1.25)
            controls.describe(scene, area) { ui.paint(scene, area, theme, body = content) }
            return controls.semantics.nodes.map { it.info }.filter { it.range != null }.associate {
                it.id to it.range!!.current
            }
        }

        fun stack(order: String, overlap: Boolean = true, cropped: Boolean = false): Map<String, Double> {
            val policy = LayoutPolicy { m ->
                for (i in m.indices) m.measure(i, 242.0)
                LayoutResult(if (cropped) 54.0 else 164.0) {
                    // Placement order must not become the stacking order.
                    for (i in indices.reversed()) place(i, if (overlap) 0.0 else 242.0 * i, 0.0)
                }
            }
            return draw {
                layout("stack", policy) {
                    val size = Size(height = 164.0)
                    for (kind in order) when (kind) {
                        'T' -> table("table", "Catalog", model, size)
                        'L', 'B' -> list("list$kind", "Values", 53, size = size) { i ->
                            ListRow("$kind$i", "Value $i") {}
                        }
                        'X' -> button("top", "Top", size = size) {}
                    }
                }
                text("tail", "Tail", size = Size(height = 600.0))
            }
        }

        fun wheel(delta: Double, at: Pt = point) = ui.wheel(at, 0.0, delta, false)
        override fun close() { ui.clear() }
    }

    private fun bar(kind: Char) = if (kind == 'T') "table.vertical" else "list$kind-scroll"

    @Test fun topmostUnderThePointerWinsRegardlessOfControlType() {
        for (order in listOf("TL", "LT", "BL", "LB")) for (overlap in listOf(true, false)) Page().use { p ->
            val winner = if (overlap) order[1] else order[0]
            val other = order.first { it != winner }
            fun frame() = p.stack(order, overlap)
            frame()
            val top = assertNotNull(p.controls.hits.hitAt(p.point))
            assertTrue(top.id.startsWith(if (winner == 'T') "table." else winner.toString()), top.id)
            p.wheel(61.5)
            val first = frame()
            assertEquals(61.5, first.getValue(bar(winner)), "$order overlap=$overlap")
            assertEquals(0.0, first.getValue(bar(other)))
            p.wheel(6500.0)
            val end = frame()
            assertEquals(0.0, p.ui.scroll.offset)
            p.wheel(63.5)
            val exhausted = frame()
            assertEquals(end[bar(winner)], exhausted[bar(winner)])
            assertEquals(0.0, exhausted.getValue(bar(other)))
            assertEquals(63.5, p.ui.scroll.offset)
        }
    }

    @Test fun aPlainContainerClipExcludesTheInvisiblePartOfBothKinds() {
        for (order in listOf("TL", "LT")) Page().use { p ->
            p.stack(order, overlap = false, cropped = true)
            assertNull(p.controls.hits.hitAt(p.point))
            p.wheel(61.5)
            assertEquals(61.5, p.ui.scroll.offset)
            p.ui.scroll.scrollTo(0.0)
            val again = p.stack(order, overlap = false, cropped = true)
            assertEquals(0.0, again.getValue(bar(order[0])))
            assertEquals(0.0, again.getValue(bar(order[1])))
            p.wheel(31.5, p.point - Pt(0.0, 41.0))
            assertEquals(31.5, p.stack(order, false, true).getValue(bar(order[0])))
        }
    }

    @Test fun rotatedAndNestedWheelAreasUseTheSameInverseAndClipAsPointerHits() {
        val theme = Theme(false)
        val controls = Controls {}.also { it.enableSemantics() }
        val ui = UiState(animate = false)
        val area = Rect(10.25, 14.5, 310.0, 255.0)
        val corner = area.topLeft + Pt(61.0, 59.0)
        val center = area.topLeft + Pt(130.0, 120.0)
        fun draw(): Double {
            offscreen(430, 360, 1.25) { canvas ->
                val scene = controls.scene(canvas, theme.palette.colors(), 1.25)
                controls.describe(scene, area) {
                    ui.paint(scene, area, theme) {
                        val size = Size(width = 180.0, height = 160.0)
                        motionLayer("outer", MotionPose(x = 40.0, y = 40.0, scale = .8), size) {
                            motionLayer("inner", MotionPose(rotationDegrees = 45.0), size) {
                                list("items", "Values", 53, size = size) { i -> ListRow("row$i", "Row $i") {} }
                            }
                        }
                        text("end", "End", size = Size(height = 580.0))
                    }
                }
            }.close()
            return controls.semantics.nodes.single { it.info.id == "items-scroll" }.info.range!!.current
        }
        try {
            assertEquals(0.0, draw())
            assertNotNull(controls.hits.hitAt(center))
            assertNull(controls.hits.hitAt(corner))
            ui.wheel(corner, 0.0, 21.5, false)
            assertEquals(21.5, ui.scroll.offset)
            ui.scroll.scrollTo(0.0)
            assertEquals(0.0, draw())
            ui.wheel(center, 0.0, 41.5, false)
            assertEquals(41.5, draw())
            assertEquals(0.0, ui.scroll.offset)
        } finally { ui.clear() }
    }

    @Test fun anUnrelatedForegroundActionDoesNotLetWheelLeakToTheSiblingBelowIt() {
        for (order in listOf("LX", "TX")) Page().use { p ->
            p.stack(order)
            assertEquals("top", p.controls.hits.hitAt(p.point)?.id)
            p.wheel(61.5)
            assertEquals(61.5, p.ui.scroll.offset)
            assertEquals(0.0, p.stack(order).getValue(bar(order[0])))
        }
    }
}
