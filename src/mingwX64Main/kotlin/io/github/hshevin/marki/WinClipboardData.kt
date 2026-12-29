package io.github.hshevin.marki

import io.github.hshevin.marki.ClipboardResult.Failure
import io.github.hshevin.marki.ClipboardResult.Success

// CF_HTML offsets are byte positions from the beginning of the entire UTF-8 representation.
internal fun winHtml(html: String): ByteArray {
    val fragment = html.encodeToByteArray()
    val before = "<html><body><!--StartFragment-->"
    val after = "<!--EndFragment--></body></html>"
    fun offset(n: Int) = n.toString().padStart(10, '0')
    fun header(start: Int): String {
        val from = start + before.length
        val end = from + fragment.size
        return "Version:1.0\r\nStartHTML:${offset(start)}\r\nEndHTML:${offset(end + after.length)}\r\n" +
            "StartFragment:${offset(from)}\r\nEndFragment:${offset(end)}\r\n"
    }
    val prefix = (header(header(0).length) + before).encodeToByteArray()
    val suffix = after.encodeToByteArray()
    return ByteArray(prefix.size + fragment.size + suffix.size + 1).also {
        prefix.copyInto(it)
        fragment.copyInto(it, prefix.size)
        suffix.copyInto(it, prefix.size + fragment.size)
    }
}

internal fun ByteArray.htmlFragment(limits: ClipboardLimits): ClipboardResult<ClipboardContent> {
    val header = decodeToString(0, minOf(size, 4096)).lineSequence()
        .takeWhile { it.contains(':') && !it.startsWith('<') }
        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
    fun number(key: String) = header[key]?.toIntOrNull()
    val first = number("startfragment")
    val last = number("endfragment")
    val fragment = "startfragment" in header || "endfragment" in header
    val start = (if (fragment) first else number("starthtml")) ?: return Failure.FAILED
    val end = (if (fragment) last else number("endhtml")) ?: return Failure.FAILED
    if (start < 0 || end < start || end > size || start == 0) return Failure.FAILED
    if (end - start > limits.maxTextBytes) return Failure.TOO_LARGE
    val text = clipboardText(start, end) ?: return Failure.FAILED
    return Success(ClipboardContent(html = text))
}

internal fun String.wideBytes(): ByteArray = ByteArray((length + 1) * 2).also { data ->
    for (i in indices) {
        data[i * 2] = this[i].code.toByte()
        data[i * 2 + 1] = (this[i].code ushr 8).toByte()
    }
}

private fun ByteArray.word(i: Int) = (this[i].toInt() and 255) or ((this[i + 1].toInt() and 255) shl 8)

private fun ByteArray.wideString(start: Int): String? {
    var end = start
    while (end < size - 1 && word(end) != 0) end += 2
    if (end >= size - 1) return null
    return CharArray((end - start) / 2) { word(start + 2 * it).toChar() }.concatToString()
}

internal fun ByteArray.winText(limits: ClipboardLimits): ClipboardResult<ClipboardContent> {
    val text = wideString(0)?.replace("\r\n", "\n") ?: return Failure.FAILED
    text.checkClipboardText(limits.maxTextBytes)?.let { return it }
    return Success(ClipboardContent(text = text))
}

// DROPFILES is 20 bytes on both Win32 and Win64. CF_HDROP uses two final NULs.
internal fun winFileDrop(files: List<String>): ByteArray {
    val paths = files.joinToString("\u0000", postfix = "\u0000").wideBytes()
    return ByteArray(paths.size + 20).also {
        it[0] = 20
        it[16] = 1
        paths.copyInto(it, 20)
    }
}

internal fun ByteArray.droppedFiles(limits: ClipboardLimits): ClipboardResult<ClipboardContent> {
    if (size < 22 || word(16) == 0) return Failure.FAILED
    var offset = word(0) or (word(2) shl 16)
    if (offset !in 20..size - 2 || offset % 2 != 0) return Failure.FAILED
    val local = mutableListOf<String>()
    var count = 0
    var left = limits.maxTextBytes
    while (true) {
        val path = wideString(offset) ?: return Failure.FAILED
        if (path.isEmpty()) break
        if (++count > limits.maxFiles) return Failure.TOO_LARGE
        path.checkClipboardText(left)?.let { return it }
        left -= path.encodeToByteArray().size
        if (path.isLocalPath(windows = true)) local += path
        offset += (path.length + 1) * 2
    }
    return if (local.isEmpty()) Failure.EMPTY else Success(ClipboardContent(files = local))
}
