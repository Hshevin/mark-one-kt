@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package drawing

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import kotlin.random.Random
import kotlin.test.*
import platform.posix.*

/** Explicit stress check. Never allocated by the ordinary drawing consumer or core test suite. */
class LargeRasterCheck {
    private val width = 16384
    private val height = 8192
    private val limit = RasterImage.LARGE_IMAGE_PIXELS
    private val red = Rgba(255, 0, 0)
    private val green = Rgba(0, 255, 0)
    private val blue = Rgba(0, 0, 255)
    private val white = Rgba(255, 255, 255)

    private fun checkImage(image: RasterImage) {
        assertEquals(width, image.width)
        assertEquals(height, image.height)
        assertEquals(red, image.pixel(0, 0))
        assertEquals(green, image.pixel(width - 1, 0))
        assertEquals(blue, image.pixel(0, height - 1))
        assertEquals(white, image.pixel(width - 1, height - 1))
        // The renderer must sample the full source and then a 1:1 crop at its far edge.
        offscreen(256, 128) {
            it.image(image, Rect(0.0, 0.0, 256.0, 128.0))
        }.use { fit ->
            assertEquals(red, fit.pixel(0, 0))
            assertEquals(green, fit.pixel(255, 0))
            assertEquals(blue, fit.pixel(0, 127))
            assertEquals(white, fit.pixel(255, 127))
            for (x in 0 until 256) {
                assertEquals(if (x < 128) red else green, fit.pixel(x, 46))
                assertEquals(if (x < 128) blue else white, fit.pixel(x, 119))
            }
        }
        offscreen(23, 19) {
            it.image(image, Rect(0.0, 0.0, 23.0, 19.0),
                Rect(width - 23.0, height - 19.0, 23.0, 19.0), sampling = ImageSampling.NEAREST)
        }.use { edge -> assertEquals(white, edge.pixel(22, 18)) }
        offscreen(128, 256) { canvas ->
            canvas.transformed(Affine(a = 0.0, b = 1.0, c = -1.0, d = 0.0, tx = 128.0)) {
                canvas.image(image, Rect(0.0, 0.0, 256.0, 128.0))
            }
        }.use { turn ->
            assertEquals(blue, turn.pixel(0, 0))
            assertEquals(red, turn.pixel(127, 0))
            assertEquals(green, turn.pixel(127, 255))
        }
    }

    private fun read(path: String): ByteArray {
        val file = checkNotNull(fopen(path, "rb"))
        try {
            check(fseek(file, 0.convert(), SEEK_END) == 0)
            val size = ftell(file).toLong()
            check(size in 1..16_777_216)
            rewind(file)
            return ByteArray(size.toInt()).also { bytes ->
                bytes.usePinned { check(fread(it.addressOf(0), 1.convert(), size.convert(), file).toLong() == size) }
            }
        } finally { fclose(file) }
    }

    @Test fun fullNativeFileAndEncodedImports() {
        val path = "marki-large-" + Random.nextLong() + ".png"
        try {
            RasterImage.fromNative(width, height, RasterFormat.BGRX, maxPixels = limit) { pixels, stride ->
                assertEquals(536_870_912L, stride.toLong() * height)
                for (half in 0..1) {
                    val first = checkNotNull(pixels + half.toLong() * height / 2 * stride)
                    val row = first.reinterpret<UIntVar>()
                    for (x in 0 until width) {
                        row[x] = if (half == 0) {
                            if (x < width / 2) 0x00ff0000u else 0x0000ff00u
                        } else {
                            if (x < width / 2) 0x000000ffu else 0x00ffffffu
                        }
                    }
                    for (y in 1 until height / 2) memcpy(first + y.toLong() * stride, first, stride.convert())
                }
            }.use {
                checkImage(it)
                assertTrue(it.writePng(path))
            }
            println("Large import passed: native BGRX")
            assertNull(RasterImage.load(path))
            assertNull(RasterImage.load(path, limit - 1))
            assertNotNull(RasterImage.load(path, maxPixels = limit)).use(::checkImage)
            println("Large import passed: file")
            val encoded = read(path)
            assertNull(RasterImage.decode(encoded))
            assertNull(RasterImage.decode(encoded, limit - 1))
            assertNotNull(RasterImage.decode(encoded, maxPixels = limit)).use(::checkImage)
            println("Large import passed: encoded PNG")
        } finally { remove(path) }
    }
}
