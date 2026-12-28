package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

/** This probe also runs unchanged on the unculled implementation. Count calls before raster clipping. */
class ViewportProbeTest {
    private class Counter : Canvas by LayoutCanvas {
        var declarations = 0
        var rowDraws = 0
        var customDraws = 0
        var shapes = 0
        val labels = mutableListOf<String>()
        override fun fill(box: Rect, color: Rgba) { shapes++ }
        override fun circle(center: Pt, radius: Double, color: Rgba) { shapes++ }
        override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {
            labels += words
        }
    }

    @Test fun variableHeightRows() {
        val ui = UiState()
        val theme = Theme(false)
        val bounds = Rect(17.0, 19.0, 320.0, 150.0)
        val count = 2048
        for (position in listOf("start", "middle", "end")) {
            when (position) {
                "middle" -> ui.scroll.scrollTo(40971.5)
                "end" -> ui.key(Key("end"))
            }
            val counter = Counter()
            val hits = mutableListOf<Hit>()
            val scene = Scene(counter, theme.palette.colors(), 1.25, hits, null, null)
            val controls = scene.describeControls {
                ui.paint(scene, bounds, theme) {
                    column("rows", gap = Space.NONE) {
                        repeat(count) { i ->
                            counter.declarations++
                            val height = 32.0 + (i % 3) * 8
                            // Instrument the normally empty row callback. Children are the public controls.
                            val row = Node("row.$i", "Row", theme, Size(height = height),
                                Group(Axis.HORIZONTAL, Align.STRETCH, 0.0, 0.0),
                                draw = { _, _, _ -> counter.rowDraws++ })
                            add(row)
                            with(child(row)) {
                                button("open.$i", "Open $i", size = Size.Grow) {}
                                custom("swatch.$i", Size(width = 20.0, height = height)) { box ->
                                    counter.customDraws++
                                    fill(box, colors.strong)
                                }
                            }
                        }
                    }
                }
            }
            val visible = controls.filter { it.role == Role.BUTTON }
            println("viewport $position declarations=${counter.declarations} rowDraws=${counter.rowDraws} " +
                "text=${counter.labels.size} shapes=${counter.shapes} custom=${counter.customDraws} " +
                "hits=${hits.size} descriptions=${controls.size}")
            assertEquals(count, counter.declarations)
            assertEquals(visible.map { it.id }, hits.filter { it.role == Role.BUTTON }.map { it.id })
            assertTrue(visible.size in 4..5)
            assertEquals(visible.size, counter.customDraws)
            assertTrue(counter.labels.containsAll(visible.map { it.name }))
            if (position == "end") assertEquals("open.${count - 1}", visible.last().id)
        }
    }
}
