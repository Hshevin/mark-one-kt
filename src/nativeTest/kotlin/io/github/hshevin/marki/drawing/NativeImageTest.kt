@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.native.concurrent.ObsoleteWorkersApi::class)

package io.github.hshevin.marki.drawing

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import kotlin.native.concurrent.*
import kotlin.test.*

class NativeImageTest {
    private val red = Rgba(255, 0, 0)
    private val blue = Rgba(0, 0, 255)
    private val clear = Rgba(0, 0, 0, 0)

    @Test fun nativeLimitIncludesPaddingAndNeverOverflows() {
        for ((w, h, pitch) in listOf(
            Triple(16384, 8192, 65540), Triple(16384, 8193, 65536), Triple(32768, 1, 131072),
            Triple(1, 3, Int.MAX_VALUE - 3), Triple(Int.MAX_VALUE, 1, 4), Triple(1, 1, Int.MIN_VALUE),
        )) assertFailsWith<IllegalArgumentException> {
            RasterImage.fromNative(w, h, RasterFormat.BGRX, pitch, RasterImage.LARGE_IMAGE_PIXELS) { _, _ -> fail() }
        }
        assertFailsWith<IllegalArgumentException> {
            RasterImage.fromNative(16384, 8192, RasterFormat.BGRX) { _, _ -> fail() }
        }
        assertFailsWith<IllegalArgumentException> {
            RasterImage.fromNative(2, 2, RasterFormat.BGRX, 12, 5) { _, _ -> fail() }
        }
        RasterImage.fromNative(2, 2, RasterFormat.BGRX, 12, 6) { data, pitch ->
            data[pitch + 6] = 255u
        }.use { assertEquals(red, it.pixel(1, 1)) }
    }

    @Test fun wideImportsMeetAtTileBoundariesWithFilteringReflectionAndOpacity() {
        val width = 8193
        RasterImage.fromNative(width, 5, RasterFormat.BGRX, width * 4 + 12,
            RasterImage.LARGE_IMAGE_PIXELS) { data, pitch ->
            for (y in 0..4) for (x in 0 until width)
                data[y * pitch + 4 * x + if (x % 2 == 0) 2 else 0] = 255u
        }.use { image ->
            for (mirror in listOf(false, true)) for (sample in ImageSampling.entries) {
                offscreen(36, 6) { canvas ->
                    val matrix = if (mirror) Affine(a = -1.0, tx = 36.0) else Affine()
                    canvas.transformed(matrix) {
                        canvas.image(image, Rect(18.0 - 4096.0 * 1.25, 0.0, width * 1.25, 6.0),
                            opacity = .5, sampling = sample)
                    }
                }.use { draw ->
                    for (i in 0 until 36) {
                        val pixel = draw.pixel(if (mirror) 35 - i else i, 3)
                        assertTrue(pixel.a in 126..129, "gap or overlap at $i: $pixel")
                        assertTrue(pixel.r + pixel.b in 249..260, "lost interpolation at $i: $pixel")
                    }
                }
            }
        }
    }

    @Test fun paddedBgrxSubrectangleUsesTheOriginalStrideAndIgnoresX() {
        val image = RasterImage.fromNative(13, 9, RasterFormat.BGRX, 64) { base, stride ->
            assertEquals(64, stride)
            for (y in 0..8) {
                val row = checkNotNull(base + y.toLong() * stride)
                for (x in 0..12) row[x * 4 + 2] = 255u
                for (i in 52 until stride) row[i] = 0x55u
            }
            // Pass an interior address plus the full row stride to a native producer.
            val start = checkNotNull(base + 3L * stride + 7L * 4)
            for (y in 0..5) for (x in 0..5) {
                val px = checkNotNull(start + y.toLong() * stride + x * 4L)
                px[0] = 255u
                px[2] = 0u
                px[3] = if (x == 5) 0u else 17u
            }
            for (y in 0..8) for (i in 52 until stride) assertEquals(0x55u.toUByte(), base[y * stride + i])
        }
        image.use {
            assertEquals(red, it.pixel(6, 3))
            assertEquals(red, it.pixel(12, 2))
            assertEquals(blue, it.pixel(7, 3))
            assertEquals(blue, it.pixel(12, 8))
            for (scale in listOf(1.0, 1.25, 2.0)) {
                offscreen(64, 64, scale) { canvas ->
                    canvas.image(it, Rect(0.0, 0.0, 12.0, 12.0), Rect(7.0, 3.0, 6.0, 6.0))
                    canvas.image(it, Rect(12.0, 0.0, 13.0, 9.0), sampling = ImageSampling.NEAREST)
                    canvas.fill(Rect(2.0, 2.0, 4.0, 4.0), red.withAlpha(128))
                    canvas.fill(Rect(29.0, 2.0, 2.0, 2.0), red)
                }.use { out ->
                    fun sample(x: Double, y: Double) = out.pixel((x * scale).toInt(), (y * scale).toInt())
                    assertEquals(blue, sample(0.0, 0.0), "crop at $scale")
                    assertEquals(blue, sample(10.0, 9.0))
                    assertEquals(red, sample(14.0, 5.0))
                    assertEquals(blue, sample(23.0, 6.0))
                    assertEquals(clear, sample(27.0, 2.0))
                    assertEquals(red, sample(30.0, 3.0))
                    val over = sample(4.0, 4.0)
                    assertTrue(over.r in 127..129 && over.b in 126..128 && over.a == 255, "overlay at $scale: $over")
                }
            }
        }
        assertTrue(image.isClosed)
    }

    @Test fun largePaddedSourceCropsTheFinalPhysicalPixelAndLeavesItsNeighboursUntouched() {
        val size = 2048
        RasterImage.fromNative(size, size, RasterFormat.BGRX, size * 4 + 64) { base, stride ->
            val last = checkNotNull(base + (size - 1L) * stride + (size - 1L) * 4)
            last[0] = 255u
            last[3] = 0u
            for (i in 4..67) last[i] = 0x7fu
        }.use { source ->
            val edge = Rect(2047.0, 2047.0, 1.0, 1.0)
            assertEquals(blue, source.pixel(2047, 2047))
            assertEquals(Rgba(0, 0, 0), source.pixel(2046, 2047))
            offscreen(32, 32) { canvas ->
                canvas.image(source, Rect(0.0, 0.0, 32.0, 32.0), edge)
            }.use {
                assertEquals(blue, it.pixel(0, 0))
                assertEquals(blue, it.pixel(31, 31))
            }
        }
    }

    @Test fun workerPublishesPremultipliedPixelsBeforeClosingOnTheConsumerThread() {
        val worker = Worker.start()
        val image = try {
            worker.execute(TransferMode.SAFE, { 3 }) { width ->
                RasterImage.fromNative(width, 2, RasterFormat.BGRA_PREMULTIPLIED, 20) { base, stride ->
                    val bottom = checkNotNull(base + stride.toLong())
                    bottom[0] = 128u
                    bottom[3] = 128u
                }
            }.result
        } finally { worker.requestTermination().result }
        image.use {
            assertEquals(blue.withAlpha(128), it.pixel(0, 1))
            repeat(3) {
                offscreen(12, 8) { canvas -> canvas.image(image, Rect(0.0, 0.0, 12.0, 8.0),
                    sampling = ImageSampling.NEAREST) }.use { frame ->
                    assertEquals(clear, frame.pixel(0, 0))
                    assertEquals(blue.withAlpha(128), frame.pixel(0, 7))
                }
            }
        }
        image.close()
        assertFailsWith<IllegalStateException> { image.pixel(0, 0) }
    }

    @Test fun rejectsInvalidStridesAndPropagatesInitializationFailures() {
        for (stride in listOf(-1, 7, 13, Int.MAX_VALUE - 3)) {
            assertFailsWith<IllegalArgumentException> {
                RasterImage.fromNative(3, 2, RasterFormat.BGRX, stride) { _, _ -> fail("Invalid stride") }
            }
        }
        val failure = IllegalStateException("Failed producer")
        repeat(8) {
            assertSame(failure, assertFailsWith<IllegalStateException> {
                RasterImage.fromNative(128, 128, RasterFormat.BGRX) { _, _ -> throw failure }
            })
        }
    }
}
