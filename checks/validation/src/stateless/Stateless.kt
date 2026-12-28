package validation

import io.github.hshevin.marki.*

// An image-capable revision without OffscreenBuffer has no partial update measurement.
internal fun TileSample.repaint(tile: RasterImage) {
    offscreen(128, 64) { canvas ->
        val area = Rect(0.0, 0.0, 128.0, 64.0)
        canvas.image(tile, area, area)
        canvas.clip(Rect(31.0, 9.0, 11.0, 15.0))
        canvas.fill(area, Rgba(20, 60, 210))
    }.use { result ->
        verify(result, 31, 9, Rgba(20, 60, 210))
        verify(result, 90, 33, expected(90, 33))
    }
}
