package io.github.hshevin.marki

import io.github.hshevin.marki.ClipboardResult.Failure
import io.github.hshevin.marki.ClipboardResult.Success

// Only interchange path strings. Never ask a URL handler, file manager or filesystem to
// resolve the location. In particular a file://server/share is not a local file.
internal fun String.isLocalPath(windows: Boolean = false): Boolean {
    if ('\u0000' in this) return false
    if (!windows) return startsWith("/") && !startsWith("//")
    return length >= 3 && (this[0] in 'A'..'Z' || this[0] in 'a'..'z') &&
        this[1] == ':' && (this[2] == '\\' || this[2] == '/')
}

private const val DIGITS = "0123456789ABCDEF"

internal fun fileUri(path: String): String? {
    if (!path.isLocalPath()) return null
    return buildString {
        append("file://")
        for (byte in path.encodeToByteArray()) {
            val code = byte.toInt() and 255
            val ch = code.toChar()
            if (ch in '0'..'9' || ch in 'a'..'z' || ch in 'A'..'Z' || ch in "/-._~") append(ch)
            else append('%').append(DIGITS[code shr 4]).append(DIGITS[code and 15])
        }
    }
}

internal fun localFile(uri: String): String? {
    if (!uri.startsWith("file:", ignoreCase = true) || '?' in uri || '#' in uri) return null
    val start = when {
        uri.startsWith("file://localhost/", true) -> 16
        uri.startsWith("file:///", true) -> 7
        uri.startsWith("file://", true) -> return null
        else -> 5
    }
    val bytes = uri.substring(start).encodeToByteArray()
    var i = 0
    var n = 0
    while (i < bytes.size) {
        val b = bytes[i++]
        if (b.toInt() == 37) {
            if (i > bytes.size - 2) return null
            val high = bytes[i++].toInt().toChar().digitToIntOrNull(16) ?: return null
            val low = bytes[i++].toInt().toChar().digitToIntOrNull(16) ?: return null
            bytes[n++] = (high * 16 + low).toByte()
        } else bytes[n++] = b
    }
    return bytes.clipboardText(end = n)?.takeIf { it.isLocalPath() }
}

internal fun clipboardFiles(uris: Sequence<String>, limits: ClipboardLimits): ClipboardResult<ClipboardContent> {
    val files = mutableListOf<String>()
    var left = limits.maxTextBytes
    var count = 0
    for (uri in uris) {
        if (uri.isEmpty() || uri.startsWith('#')) continue
        if (++count > limits.maxFiles || uri.length > left) return Failure.TOO_LARGE
        left -= uri.encodeToByteArray().size
        if (left < 0) return Failure.TOO_LARGE
        localFile(uri)?.let(files::add)
    }
    return if (files.isEmpty()) Failure.EMPTY else Success(ClipboardContent(files = files))
}
