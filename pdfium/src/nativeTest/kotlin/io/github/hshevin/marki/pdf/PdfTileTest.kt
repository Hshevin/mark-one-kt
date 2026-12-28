package io.github.hshevin.marki.pdf

import kotlin.test.*

class PdfTileTest {
    @Test fun lastScanlineCanEndAtTheRightEdgeOfAPaddedBuffer() {
        val tile = PdfTile(16, 3, 84000, 91000, -49000, -61000, 3)
        assertEquals(3 * 64, tile.byteCount())
        assertEquals(2 * 112 + 64, tile.byteCount(112))
        assertEquals(1, tile.flags)
    }

    @Test fun invalidGeometryIsRejectedBeforeNativeCode() {
        for (n in listOf(0, -1, Int.MIN_VALUE)) {
            assertFailsWith<IllegalArgumentException> { PdfTile(n, 1) }
            assertFailsWith<IllegalArgumentException> { PdfTile(10, 20, pageHeight = n) }
        }
        assertFailsWith<IllegalArgumentException> { PdfTile(65536, 65536) }
        assertFailsWith<IllegalArgumentException> { PdfTile(20, 10, x = Int.MAX_VALUE) }
        assertFailsWith<IllegalArgumentException> { PdfTile(20, 10, y = Int.MIN_VALUE) }
        assertFailsWith<IllegalArgumentException> { PdfTile(1, 1, quarterTurns = 4) }
        assertFailsWith<IllegalArgumentException> { PdfTile(1, 1, flags = 0x11) }
        for (stride in listOf(-1, 0, 19, 21, Int.MAX_VALUE - 3)) {
            assertFailsWith<IllegalArgumentException> { PdfTile(5, 2).byteCount(stride) }
        }
    }

    @Test fun noLibraryRequiredAndNoSearchThroughWorkingDirectory() {
        assertNull(Pdfium.load("pdfium.dll"))
        assertNull(Pdfium.load("libpdfium.so"))
        assertNull(Pdfium.load("./libpdfium.dylib"))
        assertNull(Pdfium.load("/does/not/exist/libpdfium.dylib"))
        assertFailsWith<IllegalArgumentException> { Pdfium.load("/tmp/fake\u0000.pdf") }
    }
}
