@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package verification

import io.github.hshevin.marki.*
import io.github.hshevin.marki.pdf.*
import kotlinx.cinterop.*

/** Only this integration check opts into both builds. Use the bundled two-page test fixture. */
fun main(args: Array<String>) {
    require(args.size == 2) { "PdfDrawing <absolute PDFium library path> <sample.pdf>" }
    val worker = SerialQueue("pdf-test")
    val scales = listOf(1.0, 1.25, 2.0)
    var cases = 0
    for (turn in 0..3) for (flags in listOf(0, PdfTile.ANNOTATIONS)) {
        val tile = PdfTile(139, 102, 160, 120, -11, -7, turn, flags)
        val (reference, image) = worker.run {
            checkNotNull(Pdfium.load(args[0])).use { lib ->
                lib.open(args[1]).use { document ->
                    val bytes = document.render(0, tile)
                    bytes to document.paddedImage(tile)
                }
            }
        }
        // Neither the document nor the native library is alive when the UI draws the result.
        image.use {
            verify(tile, it, reference, scales[cases % scales.size])
        }
        cases++
    }
    println("PDF drawing passed $cases crops and ${cases * 139 * 102} pixel comparisons")
}

private const val SENTINEL = 0x123456 // X = 0 is still opaque in BGRX.

private fun PdfDocument.paddedImage(tile: PdfTile): RasterImage {
    val width = tile.width + 6
    val height = tile.height + 4
    return RasterImage.fromNative(width, height, RasterFormat.BGRX, width * 4 + 28) { pixels, stride ->
        val words = pixels.reinterpret<IntVar>()
        val pitch = stride / 4
        for (i in 0 until height * pitch) words[i] = SENTINEL
        val first = checkNotNull(pixels + (2L * stride + 12))
        renderInto(0, tile, first, stride, tile.byteCount(stride))
        for (y in 0 until height) for (x in 0 until pitch) {
            if (x !in 3 until width - 3 || y !in 2 until height - 2)
                check(words[y * pitch + x] == SENTINEL) { "Modified padding at ($x, $y)" }
        }
    }
}

private fun verify(tile: PdfTile, image: RasterImage, reference: ByteArray, scale: Double) {
    val width = tile.width
    val height = tile.height
    val patch = Rgba(1, 2, 3)
    OffscreenBuffer(width, height, scale).use { buffer ->
        check(image.pixel(0, 0) == Rgba(0x12, 0x34, 0x56))
        buffer.paint {
            val crop = Rect(3.0, 2.0, width.toDouble(), height.toDouble())
            it.image(image, buffer.bounds, crop, sampling = ImageSampling.NEAREST)
        }
        image.close()
        buffer.paint(Rect(0.0, 0.0, 4.0 / scale, 4.0 / scale)) { it.fill(buffer.bounds, patch) }
        buffer.finish().use { result ->
            for (y in 0 until height) for (x in 0 until width) {
                val i = (y * width + x) * 4
                val expected = if (x < 4 && y < 4) patch else Rgba(
                    reference[i + 2].toInt() and 255,
                    reference[i + 1].toInt() and 255,
                    reference[i].toInt() and 255,
                )
                val actual = result.pixel(x, y)
                check(actual == expected) { "$tile at ($x, $y) expected $expected, got $actual" }
            }
        }
    }
}
