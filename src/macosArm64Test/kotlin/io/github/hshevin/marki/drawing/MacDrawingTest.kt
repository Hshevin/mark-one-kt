@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki.drawing

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import platform.AppKit.NSGraphicsContext
import platform.CoreGraphics.*
import kotlin.test.*

class MacDrawingTest {
    @Test fun borrowedQuartzPathAndTransformSurviveAnInterleavedMarkIDraw() {
        val space = assertNotNull(CGColorSpaceCreateWithName(kCGColorSpaceSRGB))
        val ctx = try {
            assertNotNull(CGBitmapContextCreate(null, 64u, 64u, 8u, 0u, space,
                CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value))
        } finally { CGColorSpaceRelease(space) }
        try {
            CGContextTranslateCTM(ctx, 0.0, 64.0)
            CGContextScaleCTM(ctx, 2.0, -2.0)
            CGContextMoveToPoint(ctx, 3.0, 24.0)
            CGContextAddLineToPoint(ctx, 14.0, 24.0)
            val before = CGContextGetCTM(ctx)
            val triangle = VectorPath {
                moveTo(Pt.ZERO)
                lineTo(Pt(12.0, 0.0))
                lineTo(Pt(0.0, 12.0))
                close()
            }
            val canvas = macCanvas(ctx)
            val red = Rgba(255, 0, 0)
            offscreen(10, 10) { it.fill(Rect(0.0, 0.0, 10.0, 10.0), red) }.use { src ->
                canvas.transformed(Affine.translation(5.0, 5.0)) {
                    canvas.fill(triangle, red)
                    canvas.clipped(triangle) {
                        canvas.image(src, Rect(2.0, 2.0, 8.0, 8.0), opacity = 0.3)
                    }
                    canvas.stroke(triangle, red, 2.0)
                }
            }
            assertTrue(CGAffineTransformEqualToTransform(before, CGContextGetCTM(ctx)))
            CGContextGetPathCurrentPoint(ctx).useContents {
                assertEquals(14.0, x)
                assertEquals(24.0, y)
            }
            CGContextAddLineToPoint(ctx, 26.0, 24.0)
            CGContextSetRGBStrokeColor(ctx, 0.0, 0.0, 1.0, 1.0)
            CGContextSetLineWidth(ctx, 2.0)
            CGContextStrokePath(ctx)
            val bytes = assertNotNull(CGBitmapContextGetData(ctx)).reinterpret<UByteVar>()
            val stride = CGBitmapContextGetBytesPerRow(ctx).toInt()
            for (x in listOf(10, 44)) {
                assertEquals(255u.toUByte(), bytes[48 * stride + x * 4 + 2])
                assertEquals(255u.toUByte(), bytes[48 * stride + x * 4 + 3])
            }
        } finally { CGContextRelease(ctx) }
    }

    @Test fun nestedBitmapFailureRestoresTheAppKitTextTarget() {
        val before = NSGraphicsContext.currentContext
        offscreen(160, 96, 2.0) { outer ->
            val active = assertNotNull(NSGraphicsContext.currentContext)
            assertFailsWith<IllegalStateException> {
                offscreen(17, 19) {
                    assertNotEquals(active, NSGraphicsContext.currentContext)
                    error("cancel inner draw")
                }
            }
            assertEquals(active, NSGraphicsContext.currentContext)
            outer.text("Text", Rect(0.0, 0.0, 80.0, 20.0), 14.0, Rgba(255, 255, 255), true, false)
        }.use { result ->
            assertTrue((0 until 40).any { y -> (0 until 160).any { x -> result.pixel(x, y).a > 128 } })
            assertEquals(0, result.pixel(0, 95).a)
        }
        assertEquals(before, NSGraphicsContext.currentContext)
    }
}
