package consumer

import io.github.hshevin.marki.pdf.PdfDocument
import io.github.hshevin.marki.pdf.PdfTile
import io.github.hshevin.marki.pdf.Pdfium

// This consumer only sees the public API. No PDFium headers or link arguments.
internal fun runCheck(args: Array<String>) {
    if (args.isEmpty()) {
        println("PDF support disabled")
        return
    }
    require(args.size == 2) { "PdfConsumer <absolute library path> <sample.pdf>" }
    val runtime = Pdfium.load(args[0])
    if (runtime == null) {
        println("PDF support unavailable")
        return
    }
    runtime.use {
        it.open(args[1]).use(::checkSample)
    }
}

private fun checkSample(document: PdfDocument) {
    check(document.pageCount == 2)
    val size = document.pageSize(0)
    check(size.width == 160.0 && size.height == 120.0)
    val crop = PdfTile(10, 10, pageWidth = 160, pageHeight = 120, x = -81, y = -40)
    val pixels = document.render(0, crop)
    val offset = (5 * crop.width + 5) * 4
    check(pixels[offset] == 0.toByte() && pixels[offset + 1] == 255.toByte() && pixels[offset + 2] == 0.toByte())
    println("PDF consumer: 2 pages, clipped annotation OK")
}
