package starter

import io.github.hshevin.marki.*

/** Call only from the host's copy/paste commands. This example does not subscribe to changes. */
class ClipboardActions(private val board: Clipboard) {
    fun offered() = board.formats()

    fun copy(text: String, html: String, files: List<String>?, preview: RasterImage?) =
        board.write(ClipboardContent(text, html, files, preview))

    fun pasteImage(stillWanted: () -> Boolean, paintOnce: (RasterImage) -> Unit): ClipboardResult<Unit> =
        when (val result = board.readImage(stillWanted)) {
            is ClipboardResult.Success -> {
                result.value.use(paintOnce)
                ClipboardResult.Success(Unit)
            }
            is ClipboardResult.Failure -> result
        }
}
