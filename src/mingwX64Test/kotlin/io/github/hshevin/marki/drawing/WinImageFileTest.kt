@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki.drawing

import io.github.hshevin.marki.*
import kotlin.random.Random
import kotlin.test.*
import platform.windows.DeleteFileW

class WinImageFileTest {
    @Test fun nativeFilePathsUseUnicodeIndependentlyOfTheCommandLineCodePage() {
        val path = "测试 图像 ${Random.nextLong()}.png"
        try {
            val color = Rgba(60, 90, 120)
            offscreen(7, 5) { it.fill(Rect(0.0, 0.0, 7.0, 5.0), color) }.use { assertTrue(it.writePng(path)) }
            assertNotNull(RasterImage.load(path)).use { assertEquals(color, it.pixel(3, 2)) }
        } finally { DeleteFileW(path) }
    }
}
