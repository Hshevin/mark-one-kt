@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package io.github.hshevin.marki.pdf

import kotlin.concurrent.atomics.AtomicInt
import kotlinx.cinterop.*

/**
 * A read-only document. Use [render] for a tightly packed BGRx copy or [renderInto]
 * to fill an existing pixel buffer. Indices start at zero. Close before the runtime.
 */
interface PdfDocument : AutoCloseable {
    val pageCount: Int
    fun pageSize(index: Int): PdfPageSize

    /** Each row starts [rowBytes] bytes after the previous one. Byte 3 is unused. */
    fun render(index: Int, tile: PdfTile): ByteArray {
        val bytes = ByteArray(tile.byteCount())
        bytes.usePinned {
            renderInto(index, tile, it.addressOf(0).reinterpret(), tile.width * 4, bytes.size)
        }
        return bytes
    }

    /** [base] must be writable for at least [capacity] bytes for this synchronous call. */
    @ExperimentalForeignApi
    fun renderInto(index: Int, tile: PdfTile, base: CPointer<UByteVar>, rowBytes: Int, capacity: Int)
}

/**
 * One active binding per process. Keep calls, including close, on the same serial
 * PDF queue as the host. Concurrent or reentrant calls fail instead of blocking it.
 */
class Pdfium private constructor(private val api: PdfApi) : AutoCloseable {
    private var opened = 0
    private var closed = false

    companion object {
        private val busy = AtomicInt(0)
        private var active = false

        private inline fun <T> exclusive(block: () -> T): T {
            check(busy.compareAndSet(0, 1)) { "Serialize all PDFium operations on the PDF queue" }
            return try { block() } finally { busy.store(0) }
        }

        private fun bind(path: String?, module: COpaquePointer?): Pdfium? = exclusive {
            check(!active) { "Use the existing PDFium binding" }
            val backend = bindPdfApi(path, module) ?: return@exclusive null
            active = true
            Pdfium(backend)
        }

        /**
         * Load and initialize an app-supplied library. Never use in a process that
         * already owns PDFium. Missing libraries and missing symbols return null.
         * Loading a library cannot determine whether a host has initialized it.
         */
        fun load(absolutePath: String): Pdfium? {
            require('\u0000' !in absolutePath)
            return bind(absolutePath, null)
        }

        /**
         * Borrow PDFium from a host that has initialized and globally linked it.
         * No library is loaded, initialized, destroyed or unloaded in this mode.
         */
        fun attach(): Pdfium? = bind(null, null)

        /** Borrow a host's dlopen handle / HMODULE until this binding is closed. */
        @ExperimentalForeignApi
        fun attach(module: COpaquePointer): Pdfium? = bind(null, module)
    }

    /** The path and optional password are passed to PDFium as UTF-8. */
    fun open(path: String, password: String? = null): PdfDocument = exclusive {
        check(!closed) { "PDFium binding is closed" }
        require(path.isNotEmpty() && '\u0000' !in path && password?.contains('\u0000') != true)
        val handle = api.open(path, password) ?: throw PdfException(api.error(), "open document")
        try {
            val count = api.count(handle)
            if (count < 0) throw PdfException(api.error(), "read page count")
            val document = Document(handle, count)
            opened++
            document
        } catch (t: Throwable) {
            api.close(handle)
            throw t
        }
    }

    /**
     * Borrow an FPDF_PAGE from this exact library for one call. Keep the page and
     * buffer alive on the host queue, including any host annotation visibility scope.
     * Only the temporary bitmap wrapper is destroyed. No pointer is retained.
     */
    @ExperimentalForeignApi
    fun renderBorrowed(
        page: COpaquePointer, tile: PdfTile, base: CPointer<UByteVar>, rowBytes: Int, capacity: Int,
    ) = exclusive {
        check(!closed) { "PDFium binding is closed" }
        validateBuffer(tile, base, rowBytes, capacity)
        api.render(page, tile, base, rowBytes)
    }

    private fun validateBuffer(tile: PdfTile, base: CPointer<UByteVar>, rowBytes: Int, capacity: Int) {
        require(base.rawValue.toLong() % 4 == 0L) { "Unaligned BGRx buffer" }
        require(capacity >= tile.byteCount(rowBytes)) { "Incomplete BGRx buffer" }
    }

    override fun close() = exclusive {
        if (!closed) {
            check(opened == 0) { "Close all PDF documents before the library" }
            api.release()
            closed = true
            active = false
        }
    }

    private inner class Document(val handle: COpaquePointer, override val pageCount: Int) : PdfDocument {
        private var released = false

        private inline fun <T> withPage(index: Int, block: (COpaquePointer) -> T): T = exclusive {
            check(!released) { "PDF document is closed" }
            require(index in 0 until pageCount) { "Invalid PDF page $index" }
            val page = api.page(handle, index) ?: throw PdfException(api.error(), "load page $index")
            try { block(page) } finally { api.drop(page) }
        }

        override fun pageSize(index: Int) = withPage(index) { page -> api.size(page) }

        override fun renderInto(index: Int, tile: PdfTile, base: CPointer<UByteVar>, rowBytes: Int, capacity: Int) {
            validateBuffer(tile, base, rowBytes, capacity)
            withPage(index) { api.render(it, tile, base, rowBytes) }
        }

        override fun close() = exclusive {
            if (!released) {
                api.close(handle)
                released = true
                opened--
            }
        }
    }
}

internal expect fun bindPdfApi(path: String?, module: COpaquePointer?): PdfApi?

internal interface PdfApi {
    fun release()
    fun error(): Int
    fun open(path: String, password: String?): COpaquePointer?
    fun close(document: COpaquePointer)
    fun count(document: COpaquePointer): Int
    fun page(document: COpaquePointer, index: Int): COpaquePointer?
    fun drop(page: COpaquePointer)
    fun size(page: COpaquePointer): PdfPageSize
    fun render(page: COpaquePointer, tile: PdfTile, base: CPointer<UByteVar>, rowBytes: Int)
}
