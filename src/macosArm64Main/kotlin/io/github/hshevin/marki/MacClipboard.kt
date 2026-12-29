@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.ClipboardResult.Failure
import io.github.hshevin.marki.ClipboardResult.Success
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*

/** Borrow a pasteboard, including one created with NSPasteboard.pasteboardWithUniqueName().
 * Its creator retains responsibility for releasing a private board. */
fun macClipboard(board: NSPasteboard, limits: ClipboardLimits = ClipboardLimits()) =
    Clipboard(MacClipboard { board }, limits)

internal actual fun systemClipboardBackend(): ClipboardBackend = MacClipboard { NSPasteboard.generalPasteboard }

private class MacClipboard(private val current: () -> NSPasteboard) : ClipboardBackend {
    private val imageTypes = listOf(NSPasteboardTypePNG, "public.jpeg", NSPasteboardTypeTIFF)

    override fun formats(): ClipboardResult<Set<ClipboardFormat>> = autoreleasepool {
        val board = current()
        val version = board.changeCount
        val types = board.types.orEmpty()
        if (version != board.changeCount) return@autoreleasepool Failure.CHANGED
        buildSet {
            if (NSPasteboardTypeString in types) add(ClipboardFormat.TEXT)
            if (NSPasteboardTypeHTML in types) add(ClipboardFormat.HTML)
            if (NSPasteboardTypeFileURL in types) add(ClipboardFormat.FILES)
            if (imageTypes.any { it in types }) add(ClipboardFormat.IMAGE)
        }.offered()
    }

    override fun read(
        format: ClipboardFormat, limits: ClipboardLimits, active: () -> Boolean,
    ): ClipboardResult<ClipboardContent> = autoreleasepool {
        val board = current()
        val version = board.changeCount
        fun changed() = !active() || board.changeCount != version
        val items = board.pasteboardItems.orEmpty().filterIsInstance<NSPasteboardItem>()
        if (changed()) return@autoreleasepool Failure.CHANGED
        if (format == ClipboardFormat.FILES) {
            val urls = mutableListOf<String>()
            var left = limits.maxTextBytes
            for (item in items) {
                if (NSPasteboardTypeFileURL !in item.types) continue
                if (urls.size >= limits.maxFiles) return@autoreleasepool Failure.TOO_LARGE
                if (changed()) return@autoreleasepool Failure.CHANGED
                val url = item.stringForType(NSPasteboardTypeFileURL)
                if (changed()) return@autoreleasepool Failure.CHANGED
                if (url == null) return@autoreleasepool Failure.FAILED
                url.checkClipboardText(left)?.let { return@autoreleasepool it }
                left -= url.encodeToByteArray().size
                urls += url
            }
            return@autoreleasepool clipboardFiles(urls.asSequence(), limits)
        }
        val requested = when (format) {
            ClipboardFormat.TEXT -> listOf(NSPasteboardTypeString)
            ClipboardFormat.HTML -> listOf(NSPasteboardTypeHTML)
            else -> imageTypes
        }
        for (item in items) {
            val type = requested.firstOrNull { it in item.types } ?: continue
            if (changed()) return@autoreleasepool Failure.CHANGED
            val data = item.dataForType(type)
            if (changed()) return@autoreleasepool Failure.CHANGED
            if (data == null) return@autoreleasepool Failure.FAILED
            val limit = if (format == ClipboardFormat.IMAGE) limits.maxEncodedBytes else limits.maxTextBytes
            if (data.length > limit.toULong()) return@autoreleasepool Failure.TOO_LARGE
            val bytes = if (data.length == 0uL) ByteArray(0) else
                data.bytes?.readBytes(data.length.toInt()) ?: return@autoreleasepool Failure.FAILED
            if (format == ClipboardFormat.IMAGE)
                return@autoreleasepool decodeClipboardImage(bytes, limits, allowTiff = type == NSPasteboardTypeTIFF)
            val text = bytes.clipboardText() ?: return@autoreleasepool Failure.FAILED
            return@autoreleasepool Success(if (format == ClipboardFormat.TEXT) ClipboardContent(text = text)
                else ClipboardContent(html = text))
        }
        Failure.EMPTY
    }

    override fun write(content: ClipboardContent, limits: ClipboardLimits): ClipboardResult<Unit> = autoreleasepool {
        val first = NSPasteboardItem()
        if (content.text != null && !first.setString(content.text, NSPasteboardTypeString))
            return@autoreleasepool Failure.FAILED
        if (content.html != null && !first.setString(content.html, NSPasteboardTypeHTML))
            return@autoreleasepool Failure.FAILED
        val items = mutableListOf(first)
        var left = limits.maxTextBytes
        for ((index, path) in content.files.orEmpty().withIndex()) {
            val url = fileUri(path) ?: return@autoreleasepool Failure.FAILED
            if (url.length > left) return@autoreleasepool Failure.TOO_LARGE
            left -= url.length
            val item = if (index == 0) first else NSPasteboardItem().also { items += it }
            if (!item.setString(url, NSPasteboardTypeFileURL)) return@autoreleasepool Failure.FAILED
        }
        if (content.image != null) {
            val data = content.image.pasteboardPng() ?: return@autoreleasepool Failure.FAILED
            if (data.length > limits.maxEncodedBytes.toULong()) return@autoreleasepool Failure.TOO_LARGE
            if (!first.setData(data, NSPasteboardTypePNG)) return@autoreleasepool Failure.FAILED
        }
        val board = current()
        board.clearContents()
        if (board.writeObjects(items)) Success(Unit) else Failure.FAILED
    }
}
