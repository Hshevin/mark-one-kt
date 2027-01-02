@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*

/** Build all pasteboard writers before AppKit takes the pointer. Never offer a partial batch. */
internal fun macDragItems(paths: List<String>, image: RasterImage?, at: Pt): List<NSDraggingItem>? {
    val limits = ClipboardLimits()
    if (paths.isEmpty() || paths.size > limits.maxFiles || image?.isClosed == true) return null
    var left = limits.maxTextBytes
    val writers = paths.map { path ->
        val url = fileUri(path) ?: return null
        if (url.length > left || !NSFileManager.defaultManager.fileExistsAtPath(path)) return null
        left -= url.length
        NSPasteboardItem().also { if (!it.setString(url, NSPasteboardTypeFileURL)) return null }
    }
    val icon = if (image == null) fileIcon(paths.first(), paths.size)
        else image.pasteboardPng()?.let { NSImage(data = it) } ?: return null
    val frame = icon.size.useContents { NSMakeRect(at.x - width / 2, at.y - height / 2, width, height) }
    return writers.mapIndexed { index, writer ->
        val item = NSDraggingItem(pasteboardWriter = writer)
        item.setDraggingFrame(frame, if (index == 0) icon else null)
        item
    }
}

private fun fileIcon(path: String, count: Int): NSImage {
    val icon = NSWorkspace.sharedWorkspace.iconForFile(path)
    val result = NSImage(size = NSMakeSize(64.0, 52.0))
    result.lockFocus()
    try {
        icon.drawInRect(NSMakeRect(0.0, 0.0, 44.0, 44.0))
        if (count > 1) {
            val label = NSAttributedString.create(string = count.toString(), attributes = mapOf<Any?, Any?>(
                NSFontAttributeName to NSFont.boldSystemFontOfSize(12.0),
                NSForegroundColorAttributeName to NSColor.whiteColor))
            val width = label.size().useContents { width }
            NSColor.systemBlueColor.setFill()
            NSBezierPath.bezierPathWithRoundedRect(NSMakeRect(52 - width, 30.0, width + 12, 20.0), 10.0, 10.0).fill()
            label.drawAtPoint(NSMakePoint(58 - width, 33.0))
        }
    } finally { result.unlockFocus() }
    return result
}
