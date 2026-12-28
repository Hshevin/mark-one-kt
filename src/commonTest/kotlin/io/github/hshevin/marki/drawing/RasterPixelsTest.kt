package io.github.hshevin.marki.drawing

import io.github.hshevin.marki.*
import kotlin.io.encoding.Base64
import kotlin.test.*

class RasterPixelsTest {
    private val red = Rgba(255, 0, 0)
    private val green = Rgba(0, 255, 0)
    private val blue = Rgba(0, 0, 255)
    private val clear = Rgba(0, 0, 0, 0)

    // 2x2 RGBA8. Red and half-green over blue and a transparent pixel.
    private val png = "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAYAAABytg0kAAAAFklEQVR4nGP4z8DwHwgbGIA0kM3AAAA63AV8f9cjHAAAAABJRU5ErkJggg=="

    @Test fun explicitLimitIsPerImportAndNeverAppliesToOffscreenBuffers() {
        assertTrue(validImageSize(16384, 8192, RasterImage.LARGE_IMAGE_PIXELS))
        assertTrue(validImageSize(32767, 4096, RasterImage.LARGE_IMAGE_PIXELS))
        assertFalse(validImageSize(32768, 1, RasterImage.LARGE_IMAGE_PIXELS))
        assertFalse(validImageSize(16384, 8193, RasterImage.LARGE_IMAGE_PIXELS))
        assertFalse(validImageSize(16384, 8192))
        assertFalse(validImageSize(Int.MAX_VALUE, Int.MAX_VALUE, RasterImage.LARGE_IMAGE_PIXELS))
        val bytes = Base64.decode(png)
        assertNull(RasterImage.decode(bytes, maxPixels = 3))
        assertNotNull(RasterImage.decode(bytes, maxPixels = 4)).close()
        assertNotNull(RasterImage.decode(bytes)).close()
        for (limit in listOf(0, -1, RasterImage.LARGE_IMAGE_PIXELS + 1, Int.MAX_VALUE)) {
            assertFailsWith<IllegalArgumentException> { RasterImage.decode(bytes, limit) }
            assertFailsWith<IllegalArgumentException> { RasterImage.load("missing.png", limit) }
        }
        assertFailsWith<IllegalArgumentException> { RasterImage.fromRgba(2, 2, ByteArray(16), maxPixels = 3) }
        RasterImage.fromRgba(2, 2, ByteArray(16), maxPixels = 4).close()
        assertFailsWith<IllegalArgumentException> { OffscreenBuffer(8000, 4001) }
    }

    @Test fun decodeCopiesBytesAndDrawsPhysicalSourcePixelsAtLogicalCoordinates() {
        val bytes = Base64.decode(png)
        assertNotNull(RasterImage.decode(bytes)).use { src ->
            bytes.fill(0)
            assertEquals(Rect(0.0, 0.0, 2.0, 2.0), src.bounds)
            assertEquals(red, src.pixel(0, 0))
            assertEquals(green.withAlpha(128), src.pixel(1, 0))
            assertEquals(blue, src.pixel(0, 1))
            assertEquals(clear, src.pixel(1, 1))
            offscreen(96, 64, 2.0) { canvas ->
                val scene = Scene(canvas, palette, 2.0, mutableListOf(), null, null)
                scene.inside(Rect(2.0, 4.0, 44.0, 26.0)) {
                    scene.image(src, Rect(0.0, 0.0, 20.0, 20.0), sampling = ImageSampling.NEAREST)
                    scene.image(src, Rect(20.0, 0.0, 20.0, 10.0), Rect(-1.0, 1.0, 2.0, 1.0))
                    scene.image(src, Rect(20.0, 10.0, 20.0, 10.0), Rect(1.0, 0.0, 2.0, 1.0), opacity = 0.5)
                    scene.image(src, Rect(0.0, 20.0, 30.0, 6.0), opacity = 0.0)
                }
                scene.fill(Rect(46.0, 0.0, 2.0, 2.0), red)
            }.use {
                assertEquals(red, it.pixel(10, 14))
                assertEquals(green.withAlpha(128), it.pixel(30, 14))
                assertEquals(blue, it.pixel(10, 34))
                assertEquals(clear, it.pixel(30, 34))
                assertEquals(clear, it.pixel(52, 16), "source clipped on the left")
                assertEquals(blue, it.pixel(64, 8), "linear filtering must stay within the cropped pixel")
                assertEquals(blue, it.pixel(78, 20))
                assertEquals(green.withAlpha(64), it.pixel(52, 40))
                assertEquals(clear, it.pixel(72, 40), "source clipped on the right")
                assertEquals(clear, it.pixel(10, 54))
                assertEquals(red, it.pixel(94, 2), "image alpha or transform leaked")
            }
        }
    }

    @Test fun grayscaleJpegUsesTheEncodedDimensionsAndKeepsRowOrder() {
        // A single-channel 8 x 16 JPEG with a dark top half and a light bottom half.
        val jpeg = "/9j/4AAQSkZJRgABAgAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwc" +
            "KDcpLDAxNDQ0Hyc5PTgyPC4zNDL/wAALCAAQAAgBAREA/8QAFQABAQAAAAAAAAAAAAAAAAAABwj/xAAUEAEAAAAAAAAA" +
            "AAAAAAAAAAAA/9oACAEBAAA/AB9WD//Z"
        assertNotNull(RasterImage.decode(Base64.decode(jpeg))).use { image ->
            assertEquals(8, image.width)
            assertEquals(16, image.height)
            val dark = image.pixel(0, 0)
            val light = image.pixel(7, 15)
            assertEquals(255, dark.a)
            assertEquals(255, light.a)
            assertTrue(dark.r < 90 && light.r > 165, "$dark to $light")
        }
    }

    @Test fun straightRgbaStrideEndsAtTheLastActivePixelAndIsCopiedOnce() {
        val bytes = byteArrayOf(-1, 0, 0, -1, 0, -1, 0, -128, 52, 53, 54,
            0, 0, -1, -1, 80, 20, 40, 0)
        RasterImage.fromRgba(2, 2, bytes, 11).use { image ->
            bytes.fill(0)
            assertEquals(red, image.pixel(0, 0))
            assertEquals(green.withAlpha(128), image.pixel(1, 0))
            assertEquals(blue, image.pixel(0, 1))
            assertEquals(clear, image.pixel(1, 1))
            val copy = image.copyRgba()
            assertContentEquals(byteArrayOf(-1,0,0,-1, 0,-1,0,-128, 0,0,-1,-1, 0,0,0,0), copy)
            copy.fill(0)
            assertEquals(red, image.pixel(0, 0))
            assertFailsWith<IllegalArgumentException> { image.pixel(2, 0) }
            assertFailsWith<IllegalArgumentException> { image.pixel(0, -1) }
        }
        assertFailsWith<IllegalArgumentException> { RasterImage.fromRgba(2, 2, bytes.copyOf(18), 11) }
        assertFailsWith<IllegalArgumentException> { RasterImage.fromRgba(2, 2, bytes, 7) }
        assertFailsWith<IllegalArgumentException> { RasterImage.fromRgba(2, 2, bytes, Int.MAX_VALUE) }
    }

    @Test fun panningAMagnifiedImageMatchesTheSamePixelsInTheFullRenderIncludingFilterEdges() {
        // Alternating colours expose a missing filter neighbour on any side of the upload.
        val grid = ByteArray(64 * 48 * 4) { index ->
            when (index % 4) {
                0 -> if ((index / 4) % 2 == 0) 0 else -1
                1 -> if ((index / 256) % 2 == 0) 0 else -1
                2 -> 17
                else -> -1
            }
        }
        RasterImage.fromRgba(64, 48, grid).use { source ->
            for (mirror in listOf(false, true)) {
                val flip = if (mirror) Affine(a = -1.0, tx = 64.0) else Affine()
                fun render(w: Int, h: Int, dx: Int, dy: Int) = offscreen(w, h, 1.25) { canvas ->
                    canvas.transformed(Affine.translation(-dx / 1.25, -dy / 1.25) * flip) {
                        canvas.image(source, source.bounds)
                    }
                }
                render(80, 60, 0, 0).use { all ->
                    render(21, 19, 27, 13).use { crop ->
                        for (y in 0 until crop.height) for (x in 0 until crop.width) {
                            val a = all.pixel(x + 27, y + 13)
                            val b = crop.pixel(x, y)
                            assertTrue(kotlin.math.abs(a.r - b.r) <= 2 && kotlin.math.abs(a.g - b.g) <= 2 &&
                                a.b == b.b && a.a == b.a, "at $x,$y (mirror=$mirror): $a vs $b")
                        }
                    }
                }
            }
        }
    }

    @Test fun invalidInputAndEmptyRegionsDoNotReachNativeDrawing() {
        assertNull(RasterImage.load(""))
        assertNull(RasterImage.load("a\u0000b"))
        assertNull(RasterImage.load("missing-marki-folder/empty.png"))
        assertNull(RasterImage.decode(byteArrayOf()))
        assertNull(RasterImage.decode(byteArrayOf(1, 2, 3, 4)))
        assertNull(RasterImage.decode(Base64.decode("iVBORw0KGgoAAAANSUhEUgAB1MAAAP3oCAYAAACYqWcTAAAACElEQVR4nAMAAAAAAUgGidIAAAAASUVORK5CYII=")))
        for ((w, h) in listOf(0 to 2, 8 to -1, 65536 to 65536, Int.MAX_VALUE to 1, 8000 to 8000)) {
            assertFailsWith<IllegalArgumentException> { offscreen(w, h) { fail() } }
        }
        for (bad in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.MAX_VALUE)) {
            assertFailsWith<IllegalArgumentException> { offscreen(8, 8, bad) { fail() } }
        }
        offscreen(8, 8) { canvas ->
            canvas.fill(Rect(0.0, 0.0, 8.0, 8.0), red)
        }.use { src ->
            assertFalse(src.writePng("missing-marki-folder/empty.png"))
            assertFalse(src.writePng("abc\u0000.png"))
            offscreen(8, 8) { canvas ->
                canvas.image(src, src.bounds, Rect(8.0, 0.0, 1.0, 1.0))
                canvas.image(src, src.bounds, Rect(4.0, 4.0, -2.0, 4.0))
                canvas.image(src, src.bounds.copy(w = 0.0))
                assertFailsWith<IllegalArgumentException> {
                    canvas.image(src, src.bounds, src.bounds.copy(w = Double.MIN_VALUE))
                }
                assertFailsWith<IllegalArgumentException> { canvas.image(src, src.bounds, opacity = Double.NaN) }
                assertFailsWith<IllegalArgumentException> { canvas.image(src, src.bounds, opacity = 1.01) }
                assertFailsWith<IllegalArgumentException> { canvas.image(src, src.bounds.copy(y = Double.NaN)) }
                assertFailsWith<IllegalArgumentException> { canvas.image(src, src.bounds, src.bounds.copy(w = Double.POSITIVE_INFINITY)) }
            }.use { assertTrue(it.copyRgba().all { byte -> byte == 0.toByte() }) }
        }
    }
}
