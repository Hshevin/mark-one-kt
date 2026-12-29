@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.ClipboardResult.Failure
import io.github.hshevin.marki.ClipboardResult.Success
import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*

/** A private, named X11 selection on the current GTK 3 display. On native Wayland use
 * Clipboard.system() from a focused window. No application or main loop is created. */
fun gtkClipboard(selection: String, limits: ClipboardLimits = ClipboardLimits()): Clipboard {
    require(selection.isNotBlank() && '\u0000' !in selection && selection !in setOf("CLIPBOARD", "PRIMARY", "SECONDARY", "NONE"))
    return Clipboard(GtkClipboard(selection), limits)
}

internal actual fun systemClipboardBackend(): ClipboardBackend = GtkClipboard(null)

private class GtkClipboard(private val selection: String?) : ClipboardBackend {
    private inline fun <T> offer(block: (COpaquePointer, Int) -> ClipboardResult<T>): ClipboardResult<T> = memScoped {
        val flags = alloc<IntVar>()
        val offer = marki_gtk_clip_offer(selection, flags.ptr) ?: return@memScoped Failure.UNAVAILABLE
        try {
            if (flags.value < 0) Failure.CHANGED else block(offer, flags.value)
        } finally { marki_gtk_clip_release(offer) }
    }

    private fun Int.containsFormat(format: ClipboardFormat) = this and (1 shl format.ordinal) != 0

    override fun formats() = offer { _, flags ->
        ClipboardFormat.entries.filterTo(mutableSetOf()) { flags.containsFormat(it) }.offered()
    }

    override fun read(
        format: ClipboardFormat, limits: ClipboardLimits, active: () -> Boolean,
    ): ClipboardResult<ClipboardContent> = offer { request, flags ->
        if (!flags.containsFormat(format)) return@offer Failure.EMPTY
        if (!active()) return@offer Failure.CHANGED
        val length = memScoped { alloc<IntVar>().let { size ->
            val pointer = marki_gtk_clip_read(request, format.ordinal, size.ptr)
            pointer to size.value
        } }
        val (pointer, size) = length
        if (size == -2 || !active()) return@offer Failure.CHANGED
        if (size < 0 || pointer == null && size > 0) return@offer Failure.FAILED
        val limit = if (format == ClipboardFormat.IMAGE) limits.maxEncodedBytes else limits.maxTextBytes
        if (size > limit) return@offer Failure.TOO_LARGE
        val bytes = if (size == 0) ByteArray(0) else checkNotNull(pointer).readBytes(size)
        when (format) {
            ClipboardFormat.IMAGE -> decodeClipboardImage(bytes, limits)
            ClipboardFormat.TEXT, ClipboardFormat.HTML, ClipboardFormat.FILES -> {
                val source = bytes.clipboardText() ?: return@offer Failure.FAILED
                when (format) {
                    ClipboardFormat.TEXT -> Success(ClipboardContent(text = source))
                    ClipboardFormat.HTML -> Success(ClipboardContent(html = source))
                    else -> clipboardFiles(source.lineSequence(), limits)
                }
            }
        }
    }

    override fun write(content: ClipboardContent, limits: ClipboardLimits): ClipboardResult<Unit> {
        val uris = content.files?.let { paths ->
            buildString {
                for (path in paths) {
                    val url = fileUri(path) ?: return Failure.FAILED
                    if (url.length + 2L > limits.maxTextBytes - length) return Failure.TOO_LARGE
                    append(url).append("\r\n")
                }
            }
        }
        fun publish(image: CPointer<KitImage>?) = marki_gtk_clip_write(
            selection, content.text, content.html, uris, image, limits.maxEncodedBytes,
        )
        val status = content.image?.withPixels { publish(it.clipboardHandle) } ?: publish(null)
        return when (status) {
            1 -> Success(Unit)
            -1 -> Failure.UNAVAILABLE
            -2 -> Failure.TOO_LARGE
            else -> Failure.FAILED
        }
    }
}
