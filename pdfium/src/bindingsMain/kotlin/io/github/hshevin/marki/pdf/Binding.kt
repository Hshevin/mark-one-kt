@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki.pdf

import cnames.structs.MarkiPdf
import io.github.hshevin.marki.pdf.bindings.*
import kotlinx.cinterop.*

internal actual fun bindPdfApi(path: String?, module: COpaquePointer?): PdfApi? {
    val api = if (path != null) marki_pdf_load(path) else marki_pdf_attach(module)
    return api?.let(::Binding)
}

private class Binding(private val api: CPointer<MarkiPdf>) : PdfApi {
    override fun release() = marki_pdf_release(api)
    override fun error() = marki_pdf_error(api)
    override fun open(path: String, password: String?) = marki_pdf_open(api, path, password)
    override fun close(document: COpaquePointer) = marki_pdf_close(api, document)
    override fun count(document: COpaquePointer) = marki_pdf_count(api, document)
    override fun page(document: COpaquePointer, index: Int) = marki_pdf_page(api, document, index)
    override fun drop(page: COpaquePointer) = marki_pdf_close_page(api, page)
    override fun size(page: COpaquePointer) = PdfPageSize(
        marki_pdf_width(api, page).toDouble(), marki_pdf_height(api, page).toDouble(),
    )

    override fun render(page: COpaquePointer, tile: PdfTile, base: CPointer<UByteVar>, rowBytes: Int) {
        val ok = marki_pdf_paint(api, page, base, rowBytes, tile.width, tile.height,
            tile.x, tile.y, tile.pageWidth, tile.pageHeight, tile.quarterTurns, tile.flags)
        if (ok == 0) throw PdfException(error(), "prepare bitmap")
    }
}
