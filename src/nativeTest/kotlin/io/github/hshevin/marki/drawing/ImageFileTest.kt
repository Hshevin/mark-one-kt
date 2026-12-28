@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki.drawing

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import kotlin.random.Random
import kotlin.test.*
import platform.posix.remove

class ImageFileTest {
    @Test fun topDownRowsAlphaAndPaddedBgrxSurvivePngExport() {
        val path = "marki image ${Random.nextLong()}.png"
        assertNull(RasterImage.load(path))
        try {
            offscreen(18, 12, 1.5) { canvas ->
                canvas.fill(Rect(0.0, 0.0, 6.0, 4.0), Rgba(0, 0, 255, 128))
                canvas.fill(Rect(6.0, 4.0, 6.0, 4.0), Rgba(255, 0, 0))
            }.use { assertTrue(it.writePng(path)) }
            assertNotNull(RasterImage.load(path)).use {
                assertEquals(18, it.width)
                assertEquals(12, it.height)
                assertEquals(Rgba(0, 0, 255, 128), it.pixel(0, 0))
                assertEquals(Rgba(255, 0, 0), it.pixel(17, 11))
                assertEquals(Rgba(0, 0, 0, 0), it.pixel(0, 11))
            }
            RasterImage.fromNative(5, 3, RasterFormat.BGRX, 32) { base, stride ->
                for (y in 0..2) {
                    for (x in 0..4) base[y * stride + 4 * x + y] = 255u
                    for (i in 20 until stride) base[y * stride + i] = 0x77u
                }
            }.use { assertTrue(it.writePng(path)) }
            assertNotNull(RasterImage.load(path)).use {
                assertEquals(Rgba(0, 0, 255), it.pixel(0, 0))
                assertEquals(Rgba(0, 255, 0), it.pixel(4, 1))
                assertEquals(Rgba(255, 0, 0), it.pixel(4, 2))
            }
        } finally { remove(path) }
    }
}
