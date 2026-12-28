@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import kotlin.native.ref.createCleaner
import platform.posix.memcpy

/** Only plain pixel storage may survive a paint or cross threads. Device and COM state never do. */
internal abstract class NativePixels(
    final override val width: Int, final override val height: Int,
    val data: CPointer<IntVar>, val stride: Int, private val opaque: Boolean, dispose: () -> Unit,
) : ImagePixels {
    private class Owner(var release: (() -> Unit)?) {
        fun close() {
            release?.invoke()
            release = null
        }
    }

    private val owner = Owner(dispose)
    private val cleaner = createCleaner(owner) { it.close() }

    final override fun close() = owner.close()
    final override fun get(x: Int, y: Int): Int {
        val value = data[y * stride + x]
        return if (opaque) value or 0xff000000.toInt() else value
    }
    final override fun set(x: Int, y: Int, argb: Int) { data[y * stride + x] = argb }
}

internal actual fun copyPixels(source: ImagePixels, destination: ImagePixels) {
    val src = source as NativePixels
    val dst = destination as NativePixels
    val bytes = src.width.toULong() * 4u
    for (y in 0 until src.height) {
        memcpy(dst.data + y.toLong() * dst.stride, src.data + y.toLong() * src.stride, bytes)
    }
}

/** Native byte order, left to right, top row first. BGRX ignores byte 3, even when zero. */
enum class RasterFormat { BGRX, BGRA_PREMULTIPLIED }

/**
 * Synchronously initialize a MarkI-owned image on the calling thread. [rowBytes] is the positive
 * byte distance between row starts, divisible by four. Only the first width * 4 bytes of each row
 * are pixels. Do not store the address or write through it after [fill] returns.
 * The result can be handed to another thread for serialized drawing and final close.
 */
@ExperimentalForeignApi
fun RasterImage.Companion.fromNative(
    width: Int, height: Int, format: RasterFormat, rowBytes: Int = width * 4,
    fill: (base: CPointer<UByteVar>, rowBytes: Int) -> Unit,
): RasterImage {
    checkSize(width, height)
    require(rowBytes % 4 == 0 && rowBytes >= width * 4L &&
        rowBytes.toLong() * height <= MAX_IMAGE_PIXELS * 4L) { "Invalid or oversized native row stride" }
    return allocate(width, height, rowBytes, format == RasterFormat.BGRX) { pixels ->
        val buffer = pixels as NativePixels
        check(buffer.stride.toLong() * 4 == rowBytes.toLong()) { "Unexpected native row stride" }
        fill(buffer.data.reinterpret(), rowBytes)
    }
}
