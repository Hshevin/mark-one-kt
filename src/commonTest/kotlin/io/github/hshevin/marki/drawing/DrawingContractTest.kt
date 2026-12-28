package io.github.hshevin.marki.drawing

import io.github.hshevin.marki.*
import kotlin.math.PI
import kotlin.test.*

class DrawingContractTest {
    private val ink = Rgba(10, 30, 40)
    private val area = Rect(0.0, 0.0, 20.0, 12.0)
    private val line = VectorPath { moveTo(Pt.ZERO); lineTo(Pt(4.0, 2.0)) }

    @Test fun legacyCanvasAndSceneSubclassDoNotAccidentallyPaintUnclippedOrTransformedContent() {
        val old = TestCanvas()
        class Host : Scene(old, palette, 1.5, mutableListOf(), null, null) {
            fun position(area: Rect) = absolute(area)
        }
        val scene = Host()
        assertFalse(scene.supportsDrawing)
        scene.inside(area.translate(2.0, 4.0)) {
            scene.fill(line, ink)
            scene.stroke(line, ink)
            scene.clipped(line) { fail("No path clip on this host") }
            scene.transformed(Affine.scale(2.0)) { fail("No transform on this host") }
            scene.label("Legacy", area)
            assertEquals(Pt(2.0, 4.0), scene.position(area).topLeft)
        }
        assertEquals(listOf("Legacy"), old.labels)
        assertEquals(0, old.depth)
        assertEquals(area, scene.position(area))
        val layout = Scene(LayoutCanvas, palette, 2.0, mutableListOf(), null, null)
        assertFalse(layout.supportsDrawing)
        layout.clipped(line) { fail() }
        layout.transformed(Affine()) { fail() }
    }

    @Test fun customBackendReceivesClampedSourceAndAlwaysRestoresState() {
        val old = TestCanvas()
        val calls = mutableListOf<String>()
        val host = object : Canvas by old, DrawingCanvas {
            override fun drawImage(image: RasterImage, region: ImageRegion) {
                assertEquals(Rect(0.0, 1.0, 5.0, 4.0), region.source)
                assertEquals(Rect(8.0, 0.0, 10.0, 6.0), region.destination)
                assertEquals(0.25, region.opacity)
                assertEquals(ImageSampling.NEAREST, region.sampling)
                calls += "image"
            }
            override fun fillPath(path: VectorPath, color: Rgba) { calls += "fill" }
            override fun strokePath(path: VectorPath, color: Rgba, width: Double) { calls += "stroke" }
            override fun clipPath(path: VectorPath) { calls += "clip" }
            override fun concat(transform: Affine) { calls += "transform" }
        }
        val scene = Scene(host, palette, 1.0, mutableListOf(), null, null)
        assertTrue(scene.supportsDrawing)
        RasterImage.fromRgba(5, 5, ByteArray(100)).use { src ->
            assertFailsWith<IllegalStateException> {
                scene.inside(area) {
                    scene.clipped(line) {
                        scene.transformed(Affine.scale(3.0)) {
                            scene.fill(line, ink)
                            scene.stroke(line, ink)
                            scene.stroke(line, ink, 0.0)
                            scene.clipped(VectorPath {}) { fail() }
                            scene.image(src, area, Rect(-4.0, 1.0, 10.0, 8.0), 0.25, ImageSampling.NEAREST)
                            error("failed child")
                        }
                    }
                }
            }
        }
        assertEquals(listOf("clip", "transform", "fill", "stroke", "image"), calls)
        assertEquals(0, old.depth)
        assertEquals(Pt.ZERO, old.origin)
    }

    @Test fun pathIsImmutableAndReplayElevatesQuadraticsWithoutChangingEndpoints() {
        lateinit var builder: VectorPath.Builder
        val path = VectorPath {
            builder = this
            moveTo(Pt.ZERO)
            quadTo(Pt(3.0, 6.0), Pt(6.0, 0.0))
            close()
        }
        builder.moveTo(Pt(100.0, 80.0))
        val actions = mutableListOf<String>()
        val points = mutableListOf<Pt>()
        path.replay(object : VectorPath.Sink {
            override fun moveTo(point: Pt) { actions += "move"; points += point }
            override fun lineTo(point: Pt) { fail() }
            override fun cubicTo(first: Pt, second: Pt, end: Pt) {
                actions += "cubic"
                points += listOf(first, second, end)
            }
            override fun close() { actions += "close" }
        })
        assertEquals(listOf("move", "cubic", "close"), actions)
        assertEquals(listOf(Pt.ZERO, Pt(2.0, 4.0), Pt(4.0, 4.0), Pt(6.0, 0.0)), points)
        assertFailsWith<IllegalArgumentException> { VectorPath { lineTo(Pt.ZERO) } }
        assertFailsWith<IllegalArgumentException> { VectorPath { moveTo(Pt.ZERO); close(); close() } }
        assertFailsWith<IllegalArgumentException> { VectorPath { moveTo(Pt(Double.NaN, 4.0)) } }
    }

    @Test fun transformCompositionAndInverseMatchTheTopLeftConvention() {
        val m = Affine.translation(10.0, 20.0) * Affine.rotation(PI / 2) * Affine.scale(2.0, -3.0)
        val mapped = m.map(Pt(5.0, 4.0))
        assertEquals(22.0, mapped.x, 1e-9)
        assertEquals(30.0, mapped.y, 1e-9)
        assertEquals(0.0, m.inverted().map(mapped).distanceTo(Pt(5.0, 4.0)), 1e-9)
        assertFailsWith<IllegalArgumentException> { Affine.scale(0.0) }
        assertFailsWith<IllegalArgumentException> { Affine(1.0, 2.0, 2.0, 4.0) }
        assertFailsWith<IllegalArgumentException> { Affine(b = Double.NaN) }
        assertFailsWith<IllegalArgumentException> { Affine(tx = Double.POSITIVE_INFINITY) }
    }

    @Test fun anEscapedCanvasExpiresAfterSuccessAndFailureWithoutMaskingTheOriginalError() {
        lateinit var saved: Canvas
        lateinit var scene: Scene
        val failure = IllegalStateException("draw failed")
        assertSame(failure, assertFailsWith<IllegalStateException> {
            offscreen(100, 80) { canvas ->
                saved = canvas
                scene = Scene(canvas, palette, 1.0, mutableListOf(), null, null)
                canvas.save()
                canvas.clip(area)
                throw failure
            }
        })
        assertFailsWith<IllegalStateException> { saved.labelWidth("A", 12.0, false) }
        assertFailsWith<IllegalStateException> { scene.fill(area, ink) }
        assertFailsWith<IllegalStateException> { scene.clipped(line) { fail() } }
        offscreen(12, 12) {
            saved = it
            assertFailsWith<IllegalStateException> { it.restore() }
            it.save()
            it.fill(area, ink)
        }.use { image ->
            assertEquals(ink, image.pixel(4, 4))
            assertFailsWith<IllegalStateException> { saved.fill(area, ink) }
        }
    }

    @Test fun closeWhileReadingDefersReleaseUntilTheLastPointerIsReturned() {
        var released = 0
        val source = object : ImagePixels {
            override val width = 1
            override val height = 1
            override fun get(x: Int, y: Int) = 0
            override fun set(x: Int, y: Int, argb: Int) {}
            override fun writePng(path: String) = false
            override fun close() { released++ }
        }
        val image = RasterImage(source)
        image.withPixels {
            assertFailsWith<IllegalStateException> { image.pixel(0, 0) }
            image.close()
            assertTrue(image.isClosed)
            assertEquals(0, released)
        }
        assertEquals(1, released)
        image.close()
        assertEquals(1, released)
        assertFailsWith<IllegalStateException> { image.pixel(0, 0) }
        assertFailsWith<IllegalStateException> { image.copyRgba() }
        assertFailsWith<IllegalStateException> { image.writePng("should-not-write.png") }
        assertFailsWith<IllegalStateException> { TestCanvas().image(image, area) }
    }
}
