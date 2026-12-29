@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.ClipboardResult.Failure
import io.github.hshevin.marki.ClipboardResult.Success
import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*
import platform.posix.memcpy
import platform.windows.*

/** Borrow a live controller HWND owned by the calling UI thread. Do not reuse after destruction. */
fun winClipboard(owner: HWND, limits: ClipboardLimits = ClipboardLimits()) = Clipboard(WinClipboard(owner), limits)

internal actual fun systemClipboardBackend(): ClipboardBackend = WinClipboard(null)

private class WinClipboard(private val owner: HWND?) : ClipboardBackend {
    private val png by lazy { RegisterClipboardFormatW("PNG") }
    private val html by lazy { RegisterClipboardFormatW("HTML Format") }

    private inline fun <T> opened(write: Boolean = false, block: () -> ClipboardResult<T>): ClipboardResult<T> {
        if (owner != null && GetWindowThreadProcessId(owner, null) != GetCurrentThreadId()) return Failure.UNAVAILABLE
        // EmptyClipboard needs an owner. A temporary hidden window can go away immediately
        // because all representations are eager, transferable blocks, never delayed handles.
        val temporary = if (write && owner == null)
            CreateWindowExW(0u, "STATIC", "", WS_POPUP.toUInt(), 0, 0, 0, 0, null, null, GetModuleHandleW(null), null)
                ?: return Failure.UNAVAILABLE else null
        try {
            if (OpenClipboard(owner ?: temporary) == 0) return Failure.UNAVAILABLE
            try { return block() } finally { CloseClipboard() }
        } finally { if (temporary != null) DestroyWindow(temporary) }
    }

    private fun available(kind: UInt) = kind != 0u && IsClipboardFormatAvailable(kind) != 0

    private fun type(format: ClipboardFormat): UInt = when (format) {
        ClipboardFormat.TEXT -> CF_UNICODETEXT.toUInt()
        ClipboardFormat.HTML -> html
        ClipboardFormat.FILES -> CF_HDROP.toUInt()
        ClipboardFormat.IMAGE -> when {
            available(png) -> png
            available(CF_DIBV5.toUInt()) -> CF_DIBV5.toUInt()
            else -> CF_DIB.toUInt()
        }
    }

    override fun formats() = opened {
        ClipboardFormat.entries.filterTo(mutableSetOf()) { available(type(it)) }.offered()
    }

    override fun read(
        format: ClipboardFormat, limits: ClipboardLimits, active: () -> Boolean,
    ): ClipboardResult<ClipboardContent> {
        var copy: ByteArray? = null
        val result = opened<ClipboardContent> {
            val kind = type(format)
            if (!available(kind)) return@opened Failure.EMPTY
            if (!active()) return@opened Failure.CHANGED
            val block = GetClipboardData(kind) ?: return@opened Failure.FAILED
            val length = GlobalSize(block)
            if (!active()) return@opened Failure.CHANGED
            val pointer = GlobalLock(block) ?: return@opened Failure.FAILED
            try {
                if (format == ClipboardFormat.IMAGE && kind != png) {
                    return@opened readDib(pointer, length, limits)
                }
                // Bound native padding, line ending expansion, CF_HTML headers and UTF-16
                // before copying. Each decoded text item is checked in UTF-8 as well.
                val cap = when (format) {
                    ClipboardFormat.IMAGE -> limits.maxEncodedBytes.toLong()
                    ClipboardFormat.TEXT, ClipboardFormat.FILES -> limits.maxTextBytes * 4L + 64
                    ClipboardFormat.HTML -> limits.maxTextBytes + 4096L
                }
                if (length > minOf(cap, Int.MAX_VALUE.toLong()).toULong()) return@opened Failure.TOO_LARGE
                copy = pointer.readBytes(length.toInt())
                Success(ClipboardContent())
            } finally { GlobalUnlock(block) }
        }
        val bytes = copy ?: return result
        if (!active()) return Failure.CHANGED
        return when (format) {
            ClipboardFormat.TEXT -> bytes.winText(limits)
            ClipboardFormat.HTML -> bytes.htmlFragment(limits)
            ClipboardFormat.FILES -> bytes.droppedFiles(limits)
            ClipboardFormat.IMAGE -> decodeClipboardImage(bytes, limits)
        }
    }

    override fun write(content: ClipboardContent, limits: ClipboardLimits): ClipboardResult<Unit> {
        val items = linkedMapOf<UInt, HGLOBAL>()
        fun add(kind: UInt, data: ByteArray): Boolean {
            if (kind == 0u) return false
            val transfer = GlobalAlloc((GMEM_MOVEABLE or GMEM_ZEROINIT).toUInt(), data.size.toULong()) ?: return false
            items[kind] = transfer
            val pointer = GlobalLock(transfer) ?: return false
            try { data.usePinned { memcpy(pointer, it.addressOf(0), data.size.toULong()) } }
            finally { GlobalUnlock(transfer) }
            return true
        }
        try {
            content.text?.let {
                if (it.length > (Int.MAX_VALUE - 2) / 4) return Failure.TOO_LARGE
                val text = it.replace("\r\n", "\n").replace("\n", "\r\n")
                if (!add(CF_UNICODETEXT.toUInt(), text.wideBytes())) return Failure.FAILED
            }
            content.html?.let {
                if (it.length > (Int.MAX_VALUE - 256) / 3) return Failure.TOO_LARGE
                if (!add(html, winHtml(it))) return Failure.FAILED
            }
            content.files?.let { files ->
                if (!files.all { it.isLocalPath(windows = true) }) return Failure.FAILED
                if (files.sumOf { it.length * 2L + 2 } > Int.MAX_VALUE - 22) return Failure.TOO_LARGE
                if (!add(CF_HDROP.toUInt(), winFileDrop(files))) return Failure.FAILED
            }
            content.image?.withPixels { pixels ->
                if (png == 0u) return Failure.FAILED
                memScoped {
                    val over = alloc<IntVar>()
                    val data = marki_win_clip_png(pixels.clipboardHandle, limits.maxEncodedBytes, over.ptr)
                        ?: return if (over.value != 0) Failure.TOO_LARGE else Failure.FAILED
                    items[png] = data.reinterpret()
                }
                val dib = marki_win_clip_dib(pixels.clipboardHandle) ?: return Failure.FAILED
                items[CF_DIBV5.toUInt()] = dib.reinterpret()
            }
            return opened(write = true) {
                if (EmptyClipboard() == 0) return@opened Failure.FAILED
                val entries = items.iterator()
                while (entries.hasNext()) {
                    val (kind, handle) = entries.next()
                    if (SetClipboardData(kind, handle) == null) return@opened Failure.FAILED
                    entries.remove() // the OS now owns this block, even if another format fails
                }
                Success(Unit)
            }
        } finally {
            for (block in items.values) GlobalFree(block)
        }
    }
}

internal fun readDib(
    pointer: COpaquePointer, size: ULong, limits: ClipboardLimits,
): ClipboardResult<ClipboardContent> = memScoped {
    val over = alloc<IntVar>()
    val image = marki_win_read_dib(pointer, size, limits.maxSide, limits.maxPixels, over.ptr)
        ?: return@memScoped if (over.value != 0) Failure.TOO_LARGE else Failure.FAILED
    Success(ClipboardContent(image = clipboardImage(image)))
}
