package io.github.hshevin.marki.pdf

/** Dimensions in PDF points, before any additional viewer rotation. */
data class PdfPageSize(val width: Double, val height: Double)

/**
 * Paint a full page of [pageWidth] x [pageHeight] physical pixels at ([x], [y])
 * into a [width] x [height] tile. Offsets can be negative. [quarterTurns] rotates
 * clockwise; page dimensions are the dimensions *after* that rotation.
 */
data class PdfTile(
    val width: Int, val height: Int,
    val pageWidth: Int = width, val pageHeight: Int = height,
    val x: Int = 0, val y: Int = 0,
    val quarterTurns: Int = 0, val flags: Int = ANNOTATIONS,
) {
    init {
        require(width > 0 && height > 0 && width.toLong() * height <= Int.MAX_VALUE / 4)
        require(pageWidth > 0 && pageHeight > 0 && quarterTurns in 0..3)
        require(x != Int.MIN_VALUE && y != Int.MIN_VALUE)
        require(x <= Int.MAX_VALUE - pageWidth && y <= Int.MAX_VALUE - pageHeight)
        require(flags and 0x10 == 0) { "FPDF_REVERSE_BYTE_ORDER is incompatible with BGRx" }
    }

    /** Minimum accessible bytes from the first pixel. A tile can end midway through a row. */
    fun byteCount(rowBytes: Int = width * 4): Int {
        require(rowBytes >= width * 4 && rowBytes % 4 == 0)
        require(rowBytes.toLong() * height <= Int.MAX_VALUE)
        return rowBytes * (height - 1) + width * 4
    }

    companion object {
        const val ANNOTATIONS = 0x01
    }
}

/** A failure from the native library. Neither the password nor the file path is included. */
class PdfException(val code: Int, operation: String) :
    Exception("PDFium could not $operation (error $code)")
