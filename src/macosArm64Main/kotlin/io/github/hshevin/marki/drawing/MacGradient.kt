@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.CoreGraphics.*

internal fun CGContextRef.gradient(paint: Gradient) {
    val space = checkNotNull(CGColorSpaceCreateWithName(kCGColorSpaceSRGB))
    val gradient = try {
        paint.components.usePinned { rgba ->
            paint.offsets.usePinned { offsets ->
                checkNotNull(CGGradientCreateWithColorComponents(space, rgba.addressOf(0), offsets.addressOf(0),
                    paint.offsets.size.toULong()))
            }
        }
    } finally { CGColorSpaceRelease(space) }
    val extend = kCGGradientDrawsBeforeStartLocation or kCGGradientDrawsAfterEndLocation
    try {
        when (paint) {
            is LinearGradient -> CGContextDrawLinearGradient(this, gradient,
                CGPointMake(paint.from.x, paint.from.y), CGPointMake(paint.to.x, paint.to.y), extend)
            is RadialGradient -> {
                val center = CGPointMake(paint.center.x, paint.center.y)
                CGContextDrawRadialGradient(this, gradient, center, 0.0, center, paint.radius, extend)
            }
        }
    } finally { CGGradientRelease(gradient) }
}
