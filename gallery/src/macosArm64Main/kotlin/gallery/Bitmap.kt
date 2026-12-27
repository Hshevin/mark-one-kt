@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package gallery

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.CoreGraphics.*
import platform.Foundation.*

internal actual fun bitmap(width: Int, height: Int, scale: Double, path: String?, paint: (Canvas) -> Unit) =
    autoreleasepool {
        val colorSpace = checkNotNull(CGColorSpaceCreateWithName(kCGColorSpaceSRGB))
        val ctx = try {
            checkNotNull(CGBitmapContextCreate(null, width.toULong(), height.toULong(), 8u, 0u, colorSpace,
                CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value))
        } finally { CGColorSpaceRelease(colorSpace) }
        try {
            CGContextTranslateCTM(ctx, 0.0, height.toDouble())
            CGContextScaleCTM(ctx, scale, -scale)
            NSGraphicsContext.saveGraphicsState()
            try {
                NSGraphicsContext.setCurrentContext(NSGraphicsContext.graphicsContextWithCGContext(ctx, flipped = true))
                paint(macCanvas(ctx))
            } finally { NSGraphicsContext.restoreGraphicsState() }
            if (path != null) {
                val image = checkNotNull(CGBitmapContextCreateImage(ctx))
                try {
                    val data = checkNotNull(NSBitmapImageRep(cGImage = image)
                        .representationUsingType(NSBitmapImageFileType.NSBitmapImageFileTypePNG, emptyMap<Any?, Any>()))
                    check(data.writeToFile(path, atomically = true)) { "Cannot write PNG to $path" }
                } finally { CGImageRelease(image) }
            }
        } finally { CGContextRelease(ctx) }
    }
