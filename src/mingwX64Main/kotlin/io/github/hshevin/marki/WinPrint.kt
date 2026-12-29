@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*
import kotlin.math.ceil
import kotlin.math.sqrt

/** GDI receives one white-backed, top-down DIB at a time. Limit memory for large paper. */
internal fun PrintSession.drawNative(index: Int, context: COpaquePointer): Boolean {
    val box = layout.printable
    val scale = minOf(300.0 / 72, sqrt(24_000_000.0 / (box.w * box.h)), 32000.0 / maxOf(box.w, box.h))
    val width = ceil(box.w * scale).toInt()
    val height = ceil(box.h * scale).toInt()
    var drawn = false
    return offscreen(width, height, scale) { canvas ->
        canvas.fill(Rect(0.0, 0.0, width / scale, height / scale), Rgba(255, 255, 255))
        canvas.translate(-box.x, -box.y)
        drawn = draw(index, canvas as DrawingCanvas) { marki_win_print_continue(context) != 0 }
    }.use { image ->
        drawn && image.withPixels {
            val result = marki_win_print_bitmap(context, it.clipboardHandle)
            check(result >= 0) { "Cannot transfer page to GDI" }
            result > 0
        }
    }
}
