@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*

private class SystemPixels(ptr: CPointer<KitImage>) : NativePixels(
    ptr.pointed.width, ptr.pointed.height, checkNotNull(ptr.pointed.pixels), ptr.pointed.stride, ptr.pointed.opaque != 0,
    { marki_image_release(ptr) },
) {
    val handle = ptr
    override fun commit() = marki_image_commit(handle)
    override fun writePng(path: String) = marki_image_png(handle, path) != 0
}

internal actual fun newPixels(width: Int, height: Int, rowBytes: Int, opaque: Boolean): ImagePixels =
    SystemPixels(checkNotNull(marki_image_new(width, height, rowBytes, if (opaque) 1 else 0)) { "Cannot allocate a bitmap" })

internal actual fun decodePixels(path: String?, bytes: ByteArray?, maxPixels: Int): ImagePixels? {
    val data = if (bytes == null) marki_image_decode(path, null, 0, MAX_IMAGE_SIDE, maxPixels)
        else bytes.usePinned { marki_image_decode(null, it.addressOf(0), bytes.size, MAX_IMAGE_SIDE, maxPixels) }
    return data?.let(::SystemPixels)
}

internal actual fun paintPixels(
    target: ImagePixels, scale: Double, update: PixelUpdate, paint: (DrawingCanvas) -> Unit,
) {
    val image = (target as SystemPixels).handle
    val context = checkNotNull(marki_bitmap_begin(image, scale, update.x, update.y, update.width, update.height,
        if (update.preserve) 1 else 0)) { "Cannot create an offscreen drawing context" }
    var painted = false
    try {
        paint(systemCanvas(context) as DrawingCanvas)
        painted = true
    } finally {
        val ok = marki_bitmap_end(context, image, if (painted) 1 else 0)
        if (painted) check(ok != 0) { "Cannot complete offscreen drawing" }
    }
}

internal fun COpaquePointer.image(image: RasterImage, region: ImageRegion) = image.withPixels { data ->
    val src = region.source
    val dst = region.destination
    check(marki_draw_image(this, (data as SystemPixels).handle, src.x, src.y, src.w, src.h,
        dst.x, dst.y, dst.w, dst.h, region.opacity, if (region.sampling == ImageSampling.NEAREST) 1 else 0) != 0) {
        "Cannot draw image"
    }
}

internal fun COpaquePointer.path(path: VectorPath, mode: Int, argb: Int = 0, width: Double = 0.0) {
    val rule = if (path.fillRule == FillRule.EVEN_ODD) 1 else 0
    val commands = path.commands
    commands.usePinned {
        val data = if (commands.isEmpty()) null else it.addressOf(0)
        check(marki_path(this, data, commands.size, rule, mode, argb, width) != 0) { "Cannot render path" }
    }
}
