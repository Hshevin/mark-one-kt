@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlinx.cinterop.toKString
import kotlin.math.ceil
import kotlin.test.*
import platform.posix.getenv

/** A one-field-high clip can share physical pixels with both adjacent fields. */
class FractionalViewportTest {
    private val theme = Theme(false)
    private val area = Rect(0.0, 0.0, 176.0, 96.0)
    private val fields = List(4) { TextField("field-$it", "编辑 $it", "Field $it") }
    private val peer = object : SurfacePeer {
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? = null
        override fun copy(text: String) = false
    }

    // AppKit can rasterize the same glyph run differently across calls. Normally share each
    // native run between renders, checking its arguments as well as every output byte. The
    // opt-in replay uses the original direct text calls, with the same strict assertions.
    private data class Label(
        val words: String, val box: Rect, val size: Double, val color: Rgba, val strong: Boolean, val center: Boolean,
    ) {
        fun paint(canvas: Canvas, scale: Double, samples: MutableMap<Label, RasterImage>?) {
            if (samples == null) return canvas.text(words, box, size, color, strong, center)
            val source = Rect(0.0, 0.0, box.w * scale, box.h * scale)
            val run = samples.getOrPut(this) {
                offscreen(ceil(source.w).toInt(), ceil(source.h).toInt(), scale) {
                    it.text(words, box.copy(x = 0.0, y = 0.0), size, color, strong, center)
                }
            }
            canvas.image(run, box, source)
        }
    }

    private class Shot {
        lateinit var pixels: ByteArray
        lateinit var hits: List<Pair<String, Rect>>
        lateinit var controls: List<ControlInfo>
        var fills = 0
        var circles = 0
        val labels = mutableListOf<Label>()

        fun count(canvas: DrawingCanvas, scale: Double, samples: MutableMap<Label, RasterImage>?) =
            object : DrawingCanvas by canvas {
                override fun fill(box: Rect, color: Rgba) { fills++; canvas.fill(box, color) }
                override fun circle(center: Pt, radius: Double, color: Rgba) {
                    circles++
                    canvas.circle(center, radius, color)
                }
                override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {
                    val line = Label(words, box, size, color, strong, center)
                    labels += line
                    line.paint(canvas, scale, samples)
                }
            }
    }

    private fun render(
        scale: Double, top: Double, delta: Double, observer: LayoutObserver?, samples: MutableMap<Label, RasterImage>?,
    ): Shot {
        val result = Shot()
        val host = Surface(peer, object : SurfaceContent {})
        host.enableSemantics()
        val ui = UiState(host, animate = false)
        val h = theme.sizes.control
        val clip = Rect(3.5, top, 160.0, h)
        val page = Rect(0.0, -h - delta, clip.w, h * fields.size)
        try {
            result.pixels = offscreen((area.w * scale).toInt(), (area.h * scale).toInt(), scale) { native ->
                host.frame(scale) { hits, hover, pressed ->
                    val canvas = result.count(native as DrawingCanvas, scale, samples)
                    val scene = Scene(canvas, theme.palette.colors(), scale, hits, hover, pressed)
                    host.describe(scene, area) {
                        scene.inside(clip) {
                            ui.paint(scene, page, theme, observer) {
                                column("fields", gap = Space.NONE) { for (field in fields) textField(field) }
                            }
                        }
                    }
                }
            }.use { it.copyRgba() }
            result.hits = host.targets.map { it.id to it.at }
            result.controls = host.semantics.nodes.map { it.info }
            return result
        } finally {
            ui.clear()
            host.close()
        }
    }

    @Test fun oneHundredClippedFieldFramesMatchTheirFullRender() {
        val direct = getenv("MARKI_VIEWPORT_NATIVE_TEXT")?.toKString() == "1"
        var fills = 0
        var circles = 0
        var labels = 0
        for (scale in listOf(1.0, 1.25, 1.5, 2.0)) {
            val samples = if (direct) null else mutableMapOf<Label, RasterImage>()
            try {
                for (top in listOf(8.0, 8.125, 8.25, 8.5, 8.75)) for (delta in listOf(-.2, -.1, 0.0, .1, .2)) {
                    val actual = render(scale, top, delta, null, samples)
                    val full = render(scale, top, delta, Trace(), samples)
                    val case = "scale=$scale top=$top delta=$delta directText=$direct"
                    assertEquals(full.controls, actual.controls, case)
                    assertEquals(full.hits, actual.hits, case)
                    assertEquals(4, full.labels.size, case)
                    // Keep the adjacent glyph runs. Only the central field may be interactive.
                    assertEquals(full.labels.take(3), actual.labels, case)
                    assertEquals("field-1", actual.controls.single().id, case)
                    assertEquals(listOf("field-1.focus", "field-1"), actual.hits.map { it.first }, case)
                    assertTrue(actual.fills < full.fills && actual.circles < full.circles, case)
                    if (!full.pixels.contentEquals(actual.pixels)) {
                        val first = actual.pixels.indices.first { actual.pixels[it] != full.pixels[it] } / 4
                        val width = (scale * area.w).toInt()
                        fail("$case first differing pixel (${first % width}, ${first / width})")
                    }
                    fills += actual.fills
                    circles += actual.circles
                    labels += actual.labels.size
                }
            } finally { samples?.values?.forEach { it.close() } }
        }
        println("fractional viewport frames=100 directText=$direct text=$labels fill=$fills circle=$circles")
    }
}
