@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.mac.marki_present
import io.github.hshevin.marki.mac.marki_mac_pop_context
import io.github.hshevin.marki.mac.marki_mac_push_context
import kotlinx.cinterop.*
import platform.CoreFoundation.CFRelease
import platform.CoreGraphics.*
import platform.IOSurface.IOSurfaceGetBaseAddress
import platform.IOSurface.IOSurfaceGetBytesPerRow
import platform.IOSurface.IOSurfaceGetHeight
import platform.IOSurface.IOSurfaceGetWidth
import platform.IOSurface.IOSurfaceLock
import platform.IOSurface.IOSurfaceRef
import platform.IOSurface.IOSurfaceUnlock
import platform.QuartzCore.CALayer
import platform.QuartzCore.CATransaction
import kotlin.math.ceil

/**
 * An optional opaque BGRA backing. Supply one retained surface per frame.
 * The color space must remain valid for the lifetime of this backing. During the
 * callback both Core Graphics and AppKit text draw into the supplied surface.
 */
class MacBacking(
    private val colorSpace: CGColorSpaceRef,
    private val allocate: (width: Int, height: Int) -> IOSurfaceRef?,
) {
    internal fun render(layer: CALayer, box: Rect, density: Double, draw: MacPaint): Boolean {
        val width = ceil(box.w * density).toInt()
        val height = ceil(box.h * density).toInt()
        if (width < 1 || height < 1) return true
        val bitmap = allocate(width, height) ?: return false
        try {
            if (IOSurfaceLock(bitmap, 0u, null) != 0) return false
            try {
                if (IOSurfaceGetWidth(bitmap) != width.toULong() || IOSurfaceGetHeight(bitmap) != height.toULong()) return false
                val pixels = IOSurfaceGetBaseAddress(bitmap) ?: return false
                val context = CGBitmapContextCreate(pixels, width.toULong(), height.toULong(),
                    8u, IOSurfaceGetBytesPerRow(bitmap), colorSpace,
                    kCGBitmapByteOrder32Little or CGImageAlphaInfo.kCGImageAlphaNoneSkipFirst.value) ?: return false
                try {
                    CGContextTranslateCTM(context, 0.0, height.toDouble())
                    CGContextScaleCTM(context, density, -density)
                    marki_mac_push_context(context)
                    try { draw(context, box, density) } finally { marki_mac_pop_context() }
                } finally { CGContextRelease(context) }
            } finally { IOSurfaceUnlock(bitmap, 0u, null) }
            CATransaction.begin()
            try {
                CATransaction.setDisableActions(true)
                marki_present(interpretCPointer<CPointed>(layer.objcPtr()), bitmap)
            } finally { CATransaction.commit() }
            return true
        } finally { CFRelease(bitmap) }
    }
}
