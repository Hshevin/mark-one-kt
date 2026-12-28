package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class ViewportInkTest {
    private val theme = Theme(false)

    @Test fun shortButtonsAndSingleLineTitlesDrawOnlyTheViewportAndItsNeighbours() {
        val count = 2048
        for (titles in listOf(false, true)) {
            val height = if (titles) theme.type.title.lineHeight else 24.0
            val area = Rect(0.0, 0.0, 240.0, 4 * height)
            val ui = UiState()
            val canvas = MeasuredCanvas()
            val hits = mutableListOf<Hit>()
            val scene = Scene(canvas, theme.palette.colors(), 1.25, hits, null, null)
            fun draw(observer: LayoutObserver?) = scene.describeControls {
                hits.clear()
                canvas.recording.labels.clear()
                ui.paint(scene, area, theme, observer) {
                    repeat(count) { i ->
                        if (titles) title("row.$i", "Entry $i")
                        else button("row.$i", "Entry $i", size = Size(height = height)) {}
                    }
                }
            }
            for (first in listOf(0, 1024, count - 4)) {
                ui.scroll.scrollTo(first * height)
                val controls = draw(null)
                val visible = (first..first + 3).map { "row.$it" }
                assertEquals(visible, controls.filter { it.id.startsWith("row.") }.map { it.id })
                assertEquals(if (titles) emptyList() else visible, hits.filter { it.role == Role.BUTTON }.map { it.id })
                val adjacent = maxOf(0, first - 1)..minOf(count - 1, first + 4)
                assertEquals(adjacent.map { "Entry $it" }, canvas.recording.labels)
                val fast = canvas.recording.labels.size
                val trace = Trace()
                assertEquals(controls, draw(trace))
                assertEquals(count, canvas.recording.labels.size)
                assertEquals(count, trace.labels.size)
                println("bounded text titles=$titles first=$first visible=4 text=$fast diagnostics=${trace.labels.size}")
            }
        }
    }

    @Test fun systemFontsAndCombiningMarksCanCrossEitherEdgeOfTheLineBox() {
        val viewport = Rect(4.0, 8.0, 140.0, 22.0)
        val page = Rect(0.0, -22.0, 280.0, 220.0)
        val words = listOf("j", "î", "កម្ពុជា", "ရောက်", "བོད་སྐད།", "A\u0302\u0304\u0305\u0306", "\u2066Hello\u2069")
        var cases = 0
        for (scale in listOf(1.0, 1.25, 1.5, 2.0)) for (word in words) {
            fun compare(body: Ui.() -> Unit) {
                val ui = UiState()
                fun draw(observer: LayoutObserver?) = offscreen((160 * scale).toInt(), (40 * scale).toInt(), scale) { sink ->
                    // Require submission even on systems where this font clips the glyph to its box.
                    val labels = mutableListOf<String>()
                    val canvas = object : DrawingCanvas by (sink as DrawingCanvas) {
                        override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {
                            labels += words
                            sink.text(words, box, size, color, strong, center)
                        }
                    }
                    val scene = Scene(canvas, theme.palette.colors(), scale, mutableListOf(), null, null)
                    scene.inside(viewport) { ui.paint(scene, page, theme, observer, body) }
                    assertEquals(listOf(word), labels, "case=$cases scale=$scale")
                }.use { it.copyRgba() }
                assertTrue(draw(null).contentEquals(draw(Trace())), "case=$cases scale=$scale word=$word")
                cases++
            }
            compare { text("above", word) }
            compare { text("first", "$word\n\n") }
            compare { text("last", "\n\n$word") }
            for (shift in listOf(0.0, .125)) compare {
                custom("gap", Size(height = 22.0 - shift)) {}
                row("row", gap = Space.NONE, wrap = false) {
                    custom("pad", Size(width = 140.0 + shift, height = 22.0)) {}
                    text("right", word, size = Size(width = 140.0 - shift))
                }
            }
        }
        assertEquals(140, cases)
    }
}
