@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.ClipboardResult.Failure
import kotlinx.cinterop.*
import kotlin.test.*
import platform.posix.getenv

/** Optional memory-intensive round trip, using the same isolated board as the calling test. */
internal fun largeClipboardTransfer(create: (ClipboardLimits) -> Clipboard) {
    if (getenv("MARKI_CLIPBOARD_STRESS")?.toKString() != "1") return
    val width = 8192
    val height = 4096
    val defaults = create(ClipboardLimits())
    val large = create(ClipboardLimits(maxPixels = width * height))
    RasterImage.fromNative(width, height, RasterFormat.BGRX, maxPixels = width * height) { base, rowBytes ->
        val last = (height - 1) * rowBytes + (width - 1) * 4
        base[last] = 123u
        base[last + 1] = 98u
        base[last + 2] = 255u
    }.use { image ->
        val content = ClipboardContent(image = image)
        assertEquals(Failure.TOO_LARGE, defaults.write(content))
        large.write(content).success()
    }
    assertEquals(Failure.TOO_LARGE, defaults.readImage())
    large.readImage().success().use {
        assertEquals(width, it.width)
        assertEquals(height, it.height)
        assertEquals(Rgba(0, 0, 0), it.pixel(0, 0))
        assertEquals(Rgba(255, 98, 123), it.pixel(width - 1, height - 1))
    }
    large.write(ClipboardContent(text = "done")).success()
    println("isolated clipboard accepted 33554432 pixels with explicit budget only")
}
