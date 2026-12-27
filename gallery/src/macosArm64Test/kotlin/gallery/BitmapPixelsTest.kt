@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import kotlin.test.*

class BitmapPixelsTest {
    @Test fun appKitRendersTextIntoTheBorrowedContextAndRestoresIt() {
        val before = NSGraphicsContext.currentContext
        val path = NSTemporaryDirectory() + "/MarkI-${NSUUID().UUIDString}.png"
        try {
            bitmap(480, 160, 2.0, path) { canvas ->
                val theme = Theme(false)
                val scene = Scene(canvas, theme.palette.colors(), 2.0, mutableListOf(), null, null)
                scene.fill(Rect(0.0, 0.0, 240.0, 80.0), Rgba(255, 255, 255))
                scene.label("MarkI 系统字体", Rect(4.0, 0.0, 228.0, 32.0), 18.0)
            }
            assertEquals(before, NSGraphicsContext.currentContext)
            val rep = NSBitmapImageRep(data = checkNotNull(NSData.dataWithContentsOfFile(path)))
            assertEquals(480L, rep.pixelsWide)
            assertEquals(160L, rep.pixelsHigh)
            val data = assertNotNull(rep.bitmapData)
            fun dark(top: Int, end: Int) = (top until end).sumOf { y ->
                (0 until 480).count { x -> data[y * rep.bytesPerRow + x * (rep.bitsPerPixel / 8)] < 128u }
            }
            assertTrue(dark(0, 64) > 200, "Missing or inverted AppKit glyphs")
            assertEquals(0, dark(70, 160))
        } finally { NSFileManager.defaultManager.removeItemAtPath(path, null) }
    }
}
