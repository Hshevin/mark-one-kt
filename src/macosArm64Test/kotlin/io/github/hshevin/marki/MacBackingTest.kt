@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.NSApplication
import platform.AppKit.NSGraphicsContext
import platform.CoreFoundation.*
import platform.CoreGraphics.*
import platform.IOSurface.*
import platform.QuartzCore.CALayer
import kotlin.test.*

class MacBackingTest {
    private fun allocate(width: Int, height: Int): platform.IOSurface.IOSurfaceRef? = memScoped {
        val options = checkNotNull(CFDictionaryCreateMutable(null, 0, null, null))
        fun integer(n: Int) = checkNotNull(CFNumberCreate(null, kCFNumberIntType, alloc<IntVar> { value = n }.ptr))
        val w = integer(width)
        val h = integer(height)
        val bytes = integer(4)
        try {
            CFDictionarySetValue(options, kIOSurfaceWidth, w)
            CFDictionarySetValue(options, kIOSurfaceHeight, h)
            CFDictionarySetValue(options, kIOSurfaceBytesPerElement, bytes)
            IOSurfaceCreate(options)
        } finally {
            CFRelease(options)
            CFRelease(w)
            CFRelease(h)
            CFRelease(bytes)
        }
    }

    @Test fun iosurfaceUsesItsOwnFlippedTextContextAndRestoresTheOuterOne() {
        NSApplication.sharedApplication
        val space = checkNotNull(CGColorSpaceCreateWithName(kCGColorSpaceSRGB))
        try {
            val layer = CALayer()
            val backing = MacBacking(space, ::allocate)
            val box = Rect(0.0, 0.0, 180.0, 44.0)
            offscreen(24, 24) {
                val outer = checkNotNull(NSGraphicsContext.currentContext?.CGContext)
                for (scale in listOf(1.0, 2.0)) {
                    assertTrue(backing.render(layer, box, scale) { ctx, bounds, _ ->
                        val canvas = macCanvas(ctx)
                        canvas.fill(bounds, Rgba(0, 0, 0))
                        canvas.text("MarkI", bounds, 18.0, Rgba(255, 255, 255), false, true)
                        CGContextFlush(ctx)
                        val pixels = checkNotNull(CGBitmapContextGetData(ctx)).reinterpret<UByteVar>()
                        val stride = CGBitmapContextGetBytesPerRow(ctx).toInt()
                        var ink = 0
                        for (y in 0 until (box.h * scale).toInt()) for (x in 0 until (box.w * scale).toInt()) {
                            if (pixels[y * stride + 4 * x].toInt() > 64) ink++
                        }
                        assertTrue(ink > 32, "No AppKit text in the $scale x IOSurface")
                        assertEquals(ctx, NSGraphicsContext.currentContext?.CGContext)
                    })
                    assertEquals(outer, NSGraphicsContext.currentContext?.CGContext)
                }
                assertFailsWith<IllegalStateException> {
                    backing.render(layer, box, 1.0) { _, _, _ -> error("interrupted drawing") }
                }
                assertEquals(outer, NSGraphicsContext.currentContext?.CGContext)
            }.close()
        } finally { CGColorSpaceRelease(space) }
    }
}
