@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package validation

import io.github.hshevin.marki.*
import kotlin.math.abs

private val view = Rect(0.0, 0.0, 768.0, 512.0)
private val patch = Rgba(113, 27, 202)

private fun TileSample.create(): RasterImage {
    imports++
    return measure("generate") {
        if (path == "rgba") {
            val bytes = straightRgba()
            measure("import_rgba") { RasterImage.fromRgba(SIDE, SIDE, bytes) }
        } else {
            RasterImage.fromNative(SIDE, SIDE, RasterFormat.valueOf(format), PITCH) { data, pitch ->
                measure("produce") { fill(data, pitch) }
            }
        }
    }
}

internal fun TileSample.verify(image: RasterImage, x: Int, y: Int, want: Rgba) {
    val actual = image.pixel(x, y)
    check(actual.toList().zip(want.toList()).all { (a, b) -> abs(a - b) <= 2 }) {
        "$path/$format pixel $x,$y was $actual, expected $want"
    }
    checks++
}

// Each display creates a fresh destination and reuses the same immutable source.
// Validate only the last frame, after the timer, away from bilinear filter boundaries.
private fun TileSample.display(tile: RasterImage, phase: String, factor: Double, runs: Int) {
    var last: RasterImage? = null
    try {
        measure(phase, runs) {
            repeat(runs) { i ->
                val crop = Rect((i * 64 % 512).toDouble(), (i * 96 % 1024).toDouble(), view.w * factor, view.h * factor)
                last?.close()
                last = offscreen(768, 512) { it.image(tile, view, crop) }
            }
        }
        val x = (runs - 1) * 64 % 512
        val y = (runs - 1) * 96 % 1024
        val frame = checkNotNull(last)
        verify(frame, 22, 14, expected(x + (22 * factor).toInt(), y + (14 * factor).toInt()))
        verify(frame, 726, 494, expected(x + (726 * factor).toInt(), y + (494 * factor).toInt()))
    } finally { last?.close() }
}

private fun TileSample.retire(tile: RasterImage) {
    check(!tile.isClosed)
    tile.close()
    check(tile.isClosed)
    closed++
}

internal fun TileSample.draw() {
    val tile = create()
    try {
        display(tile, "first_draw", 1.0, 1)
        for (y in listOf(0, 1, 55, 1024, 2047)) for (x in listOf(0, 60, 159, 2047))
            verify(tile, x, y, expected(x, y))
        display(tile, "pan", 1.0, 24)
        display(tile, "zoom_out", 2.0, 24)
        display(tile, "zoom_in", 0.5, 24)
        repaint(tile)
        check(imports == 1 && closed == 0)

        // Close the old tile once its replacement is ready. Both the surviving image and
        // its unmodified neighbour must outlive that release, including translucent pixels.
        offscreen(768, 512) { canvas ->
            canvas.image(tile, view, view)
            canvas.fill(Rect(31.0, 5.0, 12.0, 12.0), Rgba(255, 0, 0, 128))
        }.use { saved ->
            val overlay = saved.pixel(35, 9)
            if (format == "BGRA_PREMULTIPLIED") verify(saved, 35, 9, Rgba(255, 0, 0, 128))
            else check(overlay.a == 255 && overlay.r > expected(35, 9).r)
            ordinal++
            val next = create()
            try {
                retire(tile)
                verify(next, 66, 5, expected(66, 5))
                offscreen(768, 512) { canvas ->
                    canvas.image(saved, view)
                    canvas.clip(Rect(0.0, 0.0, 8.0, 8.0))
                    canvas.fill(view, patch)
                }.use { updated ->
                    verify(updated, 2, 2, patch)
                    verify(updated, 35, 9, overlay)
                    verify(updated, 66, 5, expected(66, 5, 0))
                    verify(updated, 767, 511, expected(767, 511, 0))
                }
            } finally { retire(next) }
        }
    } finally { if (!tile.isClosed) retire(tile) }
    check(imports == 2 && closed == 2)
}
