@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.mac.marki_mac_decode
import io.github.hshevin.marki.mac.marki_mac_decode_limited
import io.github.hshevin.marki.mac.marki_mac_png_data
import io.github.hshevin.marki.mac.marki_mac_opaque
import io.github.hshevin.marki.mac.marki_mac_png
import io.github.hshevin.marki.mac.marki_mac_pop_context
import io.github.hshevin.marki.mac.marki_mac_push_context
import kotlinx.cinterop.*
import platform.CoreGraphics.*

// The bitmap never changes after initialization. Reuse the same CGImage across frames.
private class MacStorage(val context: CGContextRef) {
    private var snapshot: CGImageRef? = null

    fun image() = snapshot ?: CGBitmapContextCreateImage(context)?.also { snapshot = it }

    fun close() {
        snapshot?.let { CGImageRelease(it) }
        snapshot = null
        CGContextRelease(context)
    }
}

private class MacPixels(
    context: CGContextRef, private val normalizeAlpha: Boolean, private val storage: MacStorage = MacStorage(context),
) : NativePixels(
    CGBitmapContextGetWidth(context).toInt(), CGBitmapContextGetHeight(context).toInt(),
    checkNotNull(CGBitmapContextGetData(context)).reinterpret(), CGBitmapContextGetBytesPerRow(context).toInt() / 4,
    false, storage::close,
) {
    val context get() = storage.context
    override fun commit() {
        if (normalizeAlpha) marki_mac_opaque(context)
    }
    fun image() = storage.image()
    override fun writePng(path: String) = autoreleasepool {
        image()?.let { marki_mac_png(it, path) != 0 } ?: false
    }
}

internal actual fun newPixels(width: Int, height: Int, rowBytes: Int, opaque: Boolean): ImagePixels =
    checkNotNull(tryPixels(width, height, rowBytes, opaque)) { "Cannot allocate a bitmap" }

private fun tryPixels(width: Int, height: Int, rowBytes: Int, opaque: Boolean): MacPixels? {
    val space = CGColorSpaceCreateWithName(kCGColorSpaceSRGB) ?: return null
    val ctx = try {
        CGBitmapContextCreate(null, width.toULong(), height.toULong(), 8u, rowBytes.toULong(), space,
            kCGBitmapByteOrder32Little or CGImageAlphaInfo.kCGImageAlphaPremultipliedFirst.value) ?: return null
    } finally { CGColorSpaceRelease(space) }
    CGContextClearRect(ctx, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()))
    return MacPixels(ctx, opaque)
}

internal fun RasterImage.pasteboardPng() = withPixels { pixels ->
    (pixels as MacPixels).image()?.let { marki_mac_png_data(it) }
}

internal actual fun decodePixels(
    path: String?, bytes: ByteArray?, maxPixels: Int, maxSide: Int, onLimit: (() -> Unit)?,
): ImagePixels? = autoreleasepool {
    val source = if (bytes == null) marki_mac_decode(path, null, 0, maxSide, maxPixels)
    else bytes.usePinned { data ->
        if (onLimit == null) marki_mac_decode(null, data.addressOf(0), bytes.size, maxSide, maxPixels)
        else memScoped {
            val over = alloc<IntVar>()
            val source = marki_mac_decode_limited(null, data.addressOf(0), bytes.size, maxSide, maxPixels, over.ptr)
            if (over.value != 0) onLimit()
            source
        }
    }
    if (source == null) return@autoreleasepool null
    try {
        val width = CGImageGetWidth(source).toInt()
        val height = CGImageGetHeight(source).toInt()
        if (width > maxSide || height > maxSide || !validImageSize(width, height, maxPixels)) {
            onLimit?.invoke()
            return@autoreleasepool null
        }
        val result = tryPixels(width, height, width * 4, false) ?: return@autoreleasepool null
        // Quartz's default bottom-left coordinates put the first decoded row at the buffer start.
        CGContextDrawImage(result.context, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()), source)
        result
    } finally { CGImageRelease(source) }
}

internal actual fun paintPixels(
    target: ImagePixels, scale: Double, update: PixelUpdate, paint: (DrawingCanvas) -> Unit,
) = autoreleasepool {
    val ctx = (target as MacPixels).context
    CGContextSaveGState(ctx)
    try {
        CGContextTranslateCTM(ctx, 0.0, target.height.toDouble())
        CGContextScaleCTM(ctx, 1.0, -1.0)
        CGContextClipToRect(ctx, CGRectMake(update.x.toDouble(), update.y.toDouble(),
            update.width.toDouble(), update.height.toDouble()))
        CGContextScaleCTM(ctx, scale, scale)
        marki_mac_push_context(ctx)
        try { paint(MacCanvas(ctx)) } finally { marki_mac_pop_context() }
    } finally { CGContextRestoreGState(ctx) }
    CGContextFlush(ctx)
}

internal fun CGContextRef.image(image: RasterImage, region: ImageRegion) = image.withPixels { pixels ->
    val source = region.source
    val box = region.destination
    val full = checkNotNull((pixels as MacPixels).image())
    // Quartz rounds the crop out to whole pixels. Keep the fractional part in the mapping.
    val sub = if (source == image.bounds) full else checkNotNull(CGImageCreateWithImageInRect(full, source.native()))
    try {
        CGContextClipToRect(this, box.native())
        CGContextSetAlpha(this, region.opacity)
        CGContextSetInterpolationQuality(this, if (region.sampling == ImageSampling.NEAREST)
            kCGInterpolationNone else kCGInterpolationLow)
        CGContextTranslateCTM(this, box.x, box.y)
        CGContextScaleCTM(this, box.w / source.w, box.h / source.h)
        val w = CGImageGetWidth(sub).toDouble()
        val h = CGImageGetHeight(sub).toDouble()
        CGContextTranslateCTM(this, kotlin.math.floor(source.x) - source.x,
            kotlin.math.floor(source.y) - source.y + h)
        CGContextScaleCTM(this, 1.0, -1.0)
        CGContextDrawImage(this, CGRectMake(0.0, 0.0, w, h), sub)
    } finally { if (source != image.bounds) CGImageRelease(sub) }
}
