@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.marki_win_borrow_canvas
import io.github.hshevin.marki.system.marki_win_return_canvas
import kotlinx.cinterop.*

/**
 * Borrow a live ID2D1RenderTarget* synchronously on its owner thread, between the host's
 * BeginDraw and EndDraw. The host retains the target and checks EndDraw for device loss.
 * Its transform, DPI and existing clip stack apply to the block. Only clips added here
 * are removed on return or failure. Do not mutate the target through an alias during [draw].
 * The canvas and any Scene built on it expire when the block exits.
 */
@ExperimentalForeignApi
fun withWinCanvas(renderTarget: COpaquePointer, draw: (Canvas) -> Unit) {
    val context = checkNotNull(marki_win_borrow_canvas(renderTarget)) { "Cannot borrow a Direct2D target" }
    var drawn = false
    try {
        val frame = OffscreenCanvas(systemCanvas(context) as DrawingCanvas)
        try { draw(frame) } finally { frame.finish() }
        drawn = true
    } finally {
        val ok = marki_win_return_canvas(context)
        if (drawn) check(ok != 0) { "Cannot finish the borrowed Direct2D canvas" }
    }
}
