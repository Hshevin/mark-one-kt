@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.NSMakeRect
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

    @Test fun aNewPressCanObtainFreshHitsFromBothEmbeddedDrawingPaths() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val space = checkNotNull(CGColorSpaceCreateWithName(kCGColorSpaceSRGB))
        try {
            for (backing in listOf(null, MacBacking(space, ::allocate))) {
                val size = NSMakeRect(0.0, 0.0, 420.0, 300.0)
                val window = NSWindow(size, NSWindowStyleMaskBorderless, NSBackingStoreBuffered, false)
                val view = MacView(size, backing)
                window.releasedWhenClosed = false
                window.alphaValue = 0.0
                window.ignoresMouseEvents = true
                window.animationBehavior = NSWindowAnimationBehaviorNone
                window.contentView = view
                val page = Pt(150.0, 160.0)
                val box = Rect(12.0, 14.0, 68.0, 30.0)
                var commands = 0
                var frames = 0
                var pan = 0.0
                var anchor = Pt.ZERO
                lateinit var surface: Surface
                val content = object : SurfaceContent {
                    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = surface.invalidate()
                    override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) {
                        anchor = at
                        surface.invalidate()
                    }
                    override fun drag(at: Pt) { pan = at.x - anchor.x; surface.invalidate() }
                    override fun cancel() { pan = 0.0; surface.invalidate() }
                }
                surface = view.attach(content) { context, bounds, scale ->
                    val frame = ++frames
                    surface.frame(scale) { hits, over, down ->
                        val scene = Scene(macCanvas(context), palette, scale, hits, over, down)
                        surface.describe(scene, bounds) {
                            scene.fill(bounds, palette.surface)
                            scene.item("tool", box, "Tool", role = Role.BUTTON) {
                                assertEquals(frames, frame)
                                commands++
                                surface.invalidate()
                            }
                        }
                    }
                }
                try {
                    window.orderFront(null)
                    window.displayIfNeeded()
                    view.displayIfNeeded()
                    view.layer?.displayIfNeeded()
                    assertTrue(frames > 0)
                    fun click() {
                        surface.move(box.center)
                        surface.press(box.center)
                        surface.release(box.center)
                        surface.move(Pt(-1.0, -1.0))
                    }
                    click()
                    surface.wheel(page, 0.0, -120.0, zoom = true)
                    val previous = frames
                    surface.press(page)
                    assertTrue(frames > previous, "Fresh frame, direct=" + (backing != null))
                    surface.move(Pt(126.0, 186.0))
                    assertEquals(-24.0, pan)
                    surface.cancelPointer()
                    assertEquals(0.0, pan)
                    repeat(4) { click() }
                    assertEquals(5, commands)
                    surface.press(page)
                    surface.move(Pt(124.0, 180.0))
                    assertEquals(-26.0, pan)
                    surface.cancelPointer()
                } finally {
                    view.detach()
                    window.close()
                }
            }
        } finally { CGColorSpaceRelease(space) }
    }
}
