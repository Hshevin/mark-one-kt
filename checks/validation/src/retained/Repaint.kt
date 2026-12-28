package validation

import io.github.hshevin.marki.*

private val band = Rect(0.0, 640.0, SIDE.toDouble(), 64.0)
private val paper = Rgba(241, 243, 248)

// Both runs own the same size backing store. Only a strip changes on each turn.
// Deliberately fill beyond the update rectangle to catch a missing destination clip.
private fun pass(buffer: OffscreenBuffer, tile: RasterImage, area: Rect, step: Int) {
    buffer.paint(area) { canvas ->
        canvas.fill(buffer.bounds, paper)
        canvas.image(tile, area, area, sampling = ImageSampling.NEAREST)
        canvas.fill(Rect(4.0, 48.0, 88.0, 24.0), Rgba(240, 80, 20, 128))
        canvas.fill(Rect(16.0 + step * 32, band.y + 4.0, 28.0, 40.0), Rgba(96, 0, 205))
    }
}

private fun TileSample.repeated(tile: RasterImage, strip: Boolean): RasterImage =
    OffscreenBuffer(SIDE, SIDE).use { buffer ->
        pass(buffer, tile, buffer.bounds, 0)
        val area = if (strip) band else buffer.bounds
        measure(if (strip) "strip" else "full", 8) {
            repeat(8) { pass(buffer, tile, area, it + 1) }
        }
        buffer.finish().also { check(buffer.isClosed) }
    }

internal fun TileSample.repaint(tile: RasterImage) {
    // The two readbacks, byte comparison and correctness probes are outside all timed draws.
    repeated(tile, true).use { partial ->
        repeated(tile, false).use { full ->
            val a = partial.copyRgba()
            val b = full.copyRgba()
            check(a.size == PIXELS && a.contentEquals(b)) {
                "partial/full mismatch at RGBA byte ${a.indices.firstOrNull { a[it] != b[it] }}"
            }
            comparedBytes = a.size
            verify(partial, 275, 669, Rgba(96, 0, 205))
            verify(partial, 195, 5, expected(195, 5))
        }
    }
    // Preserve the premultiplied source over actual transparent backing, without a matte.
    OffscreenBuffer(256, 128).use { buffer ->
        buffer.paint { canvas ->
            canvas.image(tile, buffer.bounds, buffer.bounds)
            canvas.fill(Rect(8.0, 8.0, 16.0, 16.0), Rgba(255, 0, 0, 128))
        }
        buffer.paint(Rect(0.0, 0.0, 2.0, 2.0)) { it.fill(buffer.bounds, paper) }
        buffer.finish().use { result ->
            verify(result, 0, 0, paper)
            verify(result, 2, 1, expected(2, 1))
            verify(result, 80, 2, expected(80, 2))
            if (format == "BGRA_PREMULTIPLIED") verify(result, 11, 11, Rgba(255, 0, 0, 128))
        }
    }
}
