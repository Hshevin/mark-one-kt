@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package io.github.hshevin.marki.pdf

import kotlinx.cinterop.*
import kotlin.test.*
import platform.posix.getenv

/** Activated explicitly so absence of a real PDFium never counts as a passing render. */
class PdfiumTest {
    private val library = checkNotNull(getenv("MARKI_PDFIUM")?.toKString()) { "Set MARKI_PDFIUM" }
    private val file = checkNotNull(getenv("MARKI_TEST_PDF")?.toKString()) { "Set MARKI_TEST_PDF to sample.pdf" }
    private val page = PdfTile(160, 120)
    private fun load() = assertNotNull(Pdfium.load(library))

    @Test fun ownershipAndErrors() {
        val pdf = load()
        val doc = pdf.open(file)
        assertFailsWith<IllegalStateException> { load() }
        assertFailsWith<IllegalStateException> { pdf.close() }
        assertFailsWith<IllegalArgumentException> { doc.pageSize(-1) }
        assertFailsWith<IllegalArgumentException> { doc.render(doc.pageCount, page) }
        assertFailsWith<IllegalArgumentException> { pdf.open("a\u0000b") }
        assertFailsWith<IllegalArgumentException> { pdf.open(file, "a\u0000b") }
        assertFailsWith<PdfException> { pdf.open(file + ".missing") }
        assertFailsWith<PdfException> { pdf.open(library) }
        assertEquals(2, doc.pageCount)
        assertEquals(PdfPageSize(160.0, 120.0), doc.pageSize(0))
        assertEquals(PdfPageSize(80.0, 90.0), doc.pageSize(1))
        doc.close()
        doc.close()
        assertFailsWith<IllegalStateException> { doc.render(0, page) }
        pdf.close()
        pdf.close()
        assertFailsWith<IllegalStateException> { pdf.open(file) }
        load().use { it.open(file).use { copy -> assertEquals(2, copy.pageCount) } }
    }

    @Test fun textFreeFixtureHasColorAndAnOptionalAnnotation() {
        load().use { engine ->
            engine.open(file).use { doc ->
                val raw = doc.render(0, page.copy(flags = 0))
                val marked = doc.render(0, page)
                fun rgb(data: ByteArray, x: Int, y: Int): Int {
                    val i = (y * page.width + x) * 4
                    return (data[i + 2].toUByte().toInt() shl 16) or
                        (data[i + 1].toUByte().toInt() shl 8) or data[i].toUByte().toInt()
                }
                assertEquals(0xff0000, rgb(raw, 20, 10))
                assertEquals(0x0000ff, rgb(raw, 140, 110))
                assertEquals(0xffffff, rgb(raw, 86, 44))
                assertEquals(0x00ff00, rgb(marked, 86, 44))
                assertContentEquals(raw, doc.render(0, page.copy(flags = 0)))
            }
        }
    }

    @Test fun fourRotationsAndClippedRegionPreserveNeighboringPixels() {
        load().use { engine ->
            engine.open(file).use { doc ->
                for (turn in 0..3) {
                    val full = doc.render(0, page.copy(quarterTurns = turn))
                    val tile = PdfTile(81, 59, 160, 120, -18, -5, turn)
                    verifyPadded(tile, full) { base, stride, capacity ->
                        doc.renderInto(0, tile, base, stride, capacity)
                    }
                }
            }
        }
    }

    @Test fun rejectsInvalidCapacityAndUnalignedStartWithoutWriting() {
        load().use { engine ->
            engine.open(file).use { doc ->
                val bytes = ByteArray(128) { 42 }
                val tile = PdfTile(6, 4)
                bytes.usePinned {
                    assertFailsWith<IllegalArgumentException> {
                        doc.renderInto(0, tile, it.addressOf(0).reinterpret(), 32, tile.byteCount(32) - 1)
                    }
                    assertFailsWith<IllegalArgumentException> {
                        doc.renderInto(0, tile, it.addressOf(1).reinterpret(), 24, 127)
                    }
                }
                assertTrue(bytes.all { it == 42.toByte() })
            }
        }
    }

    @Test fun borrowingDoesNotReopenCloseOrDestroyHostPage() {
        val reference = load().use { engine -> engine.open(file).use { it.render(0, page) } }
        val host = assertNotNull(bindPdfApi(library, null))
        val document = assertNotNull(host.open(file, null))
        val cached = assertNotNull(host.page(document, 0))
        try {
            withGlobalModule(library) { module ->
                for (explicit in listOf(true, false, true)) {
                    val attached = if (explicit) Pdfium.attach(module) else Pdfium.attach()
                    assertNotNull(attached).use { engine ->
                        assertFailsWith<IllegalStateException> { Pdfium.load(library) }
                        val tile = PdfTile(81, 59, 160, 120, -18, -5)
                        verifyPadded(tile, reference) { base, stride, capacity ->
                            engine.renderBorrowed(cached, tile, base, stride, capacity)
                        }
                    }
                    assertEquals(PdfPageSize(160.0, 120.0), host.size(cached))
                    assertEquals(2, host.count(document))
                }
            }
        } finally {
            host.drop(cached)
            host.close(document)
            host.release()
        }
    }

    private fun verifyPadded(
        tile: PdfTile, full: ByteArray, paint: (CPointer<UByteVar>, Int, Int) -> Unit,
    ) {
        val stride = tile.width * 4 + 20
        val offset = 8
        val bytes = ByteArray(stride * (tile.height + 1)) { 42 }
        val expected = bytes.copyOf()
        for (y in 0 until tile.height) {
            val start = ((y - tile.y) * tile.pageWidth - tile.x) * 4
            full.copyInto(expected, offset + y * stride, start, start + tile.width * 4)
        }
        bytes.usePinned { paint(it.addressOf(offset).reinterpret(), stride, tile.byteCount(stride)) }
        assertContentEquals(expected, bytes)
    }
}
