@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package drawing

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import kotlin.test.*

// Compile a host written against the earlier Canvas contract and a Scene with its own extension.
private class OldCanvas : Canvas {
    override fun save() = Unit
    override fun restore() = Unit
    override fun translate(x: Double, y: Double) = Unit
    override fun clip(box: Rect) = Unit
    override fun fill(box: Rect, color: Rgba) = Unit
    override fun circle(center: Pt, radius: Double, color: Rgba) = Unit
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) = Unit
}

private class OldScene(canvas: Canvas, hits: MutableList<Hit>) :
    Scene(canvas, palette(false), 1.0, hits, null, null) {
    fun bounds(rect: Rect) = absolute(rect)
}

class ConsumerTest {
    @Test fun originalHostStillRegistersControlsWithoutDrawingExtras() {
        val hits = mutableListOf<Hit>()
        val scene = OldScene(OldCanvas(), hits)
        val area = Rect(5.0, 6.0, 340.0, 300.0)
        assertFalse(scene.supportsDrawing)
        RasterImage.fromRgba(1, 1, byteArrayOf(0, 0, 0, -1)).use { source ->
            val viewer = Viewer(source) {}
            scene.inside(area) {
                val local = area.copy(x = 0.0, y = 0.0)
                assertEquals(area, scene.bounds(local))
                viewer.paint(scene, local)
            }
        }
        assertEquals(listOf("lens", "mirror", "focus"), hits.map(Hit::id))
    }

    @Test fun narrowDarkFrameSupportsRealDragCancelKeysAndMirrorWithAStridedNativeImage() {
        RasterImage.fromNative(160, 120, RasterFormat.BGRX, 672) { base, stride ->
            for (y in 0 until 120) for (x in 0 until 160) {
                base[y.toLong() * stride + x * 4 + if (x < 80) 2 else 0] = 255u
            }
        }.use { source ->
            val controls = Controls {}
            controls.enableSemantics()
            val viewer = Viewer(source) {}
            fun draw() = offscreen(425, 375, 1.25) { canvas ->
                val scene = controls.scene(canvas, palette(true), 1.25)
                val area = Rect(0.0, 0.0, 340.0, 300.0)
                controls.describe(scene, area) { viewer.paint(scene, area) }
            }
            draw().use {
                assertEquals(Rgba(255, 0, 0), it.pixel(35, 160))
                assertEquals(Rgba(0, 0, 255), it.pixel(395, 160))
            }
            assertEquals(listOf("Lens", "Mirror", "Move the lens"), controls.semantics.nodes.map { it.info.name })
            val initial = viewer.focus
            assertTrue(controls.press(Pt(208.0, 128.0)))
            controls.move(Pt(318.0, 230.0))
            assertTrue(viewer.focus.x > 0.9)
            controls.cancel()
            assertEquals(initial, viewer.focus)
            assertTrue(viewer.key(Key("left")))
            assertTrue(viewer.focus.x < initial.x)
            val previous = viewer.focus
            val button = controls.hits.single { it.id == "mirror" }.at.center
            assertTrue(controls.press(button))
            controls.release(button)
            assertTrue(viewer.mirror)
            assertEquals(Pt(1.0 - previous.x, previous.y), viewer.focus)
            assertTrue(viewer.key(Key("l")))
            draw().use {
                assertEquals(Rgba(0, 0, 255), it.pixel(35, 160))
                assertEquals(Rgba(255, 0, 0), it.pixel(395, 160))
            }
            assertEquals(listOf("lens", "mirror"), controls.hits.map(Hit::id))
            controls.clear()
        }
    }
}
