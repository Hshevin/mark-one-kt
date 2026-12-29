package io.github.hshevin.marki

/** Initial paper suggestion. The selected printer supplies the actual dimensions, in points. */
enum class PrintPaper(val width: Double, val height: Double) {
    A4(210 * 72 / 25.4, 297 * 72 / 25.4),
    LETTER(612.0, 792.0),
    LEGAL(612.0, 1008.0),
    A3(297 * 72 / 25.4, 420 * 72 / 25.4),
}

/** Top-left paper coordinates, 72 points per inch. Content is clipped to [printable]. */
data class PrintLayout internal constructor(val paper: Rect, val printable: Rect)

/** Original document page numbers, starting at one, even when printing only a range. */
class PrintPage internal constructor(val number: Int, val count: Int, val layout: PrintLayout) {
    internal var checkpoint: (() -> Boolean)? = null

    /** Call periodically during an expensive render. On Windows this also dispatches UI messages. */
    fun checkCancelled() {
        if (checkpoint?.invoke() == false) cancel()
    }

    /** Stop this job without reporting a rendering error. Previously spooled pages may still print. */
    fun cancel(): Nothing = throw PrintCancelled()
}

private class PrintCancelled : Exception()

/**
 * Render a stable snapshot. Pagination may repeat when paper settings change. Render any page
 * independently, including repeated or out-of-order pages. Never retain the supplied Canvas.
 * [pages] selects a subdocument before the system dialog applies its own page selection.
 */
class PrintDocument(
    val title: String,
    val paper: PrintPaper? = null,
    val landscape: Boolean? = null,
    val pages: IntRange? = null,
    val paginate: (PrintLayout) -> Int,
    val render: (PrintPage, Canvas) -> Unit,
) {
    init {
        require(title.isNotBlank() && '\u0000' !in title)
        require(pages == null || (!pages.isEmpty() && pages.first > 0))
    }
}

sealed interface PrintResult {
    /** The system accepted the job. Physical delivery is handled by the spooler. */
    data object Submitted : PrintResult
    data object Cancelled : PrintResult
    data class Failed(val message: String, val cause: Throwable? = null) : PrintResult
}

/** All native callbacks are synchronous. Never unwind through a native print driver. */
internal class PrintSession(val document: PrintDocument, private val active: () -> Boolean = { true }) {
    private var outcome: PrintResult? = null
    private var total = 0
    private var first = 1
    var count = 0
        private set
    lateinit var layout: PrintLayout
        private set

    fun run(print: () -> PrintResult): PrintResult {
        val result = guarded<PrintResult?>(null, print)
        return outcome ?: checkNotNull(result)
    }

    fun <T> guarded(fallback: T, block: () -> T): T {
        if (outcome != null) return fallback
        return try {
            if (!active()) throw PrintCancelled()
            val value = block()
            if (!active()) throw PrintCancelled()
            if (outcome == null) value else fallback
        } catch (_: PrintCancelled) {
            outcome = PrintResult.Cancelled
            fallback
        } catch (failure: Throwable) {
            outcome = PrintResult.Failed(failure.message ?: "Printing failed", failure)
            fallback
        }
    }

    fun paginate(width: Double, height: Double, printable: Rect): Int = guarded(0) {
        require(width.isFinite() && height.isFinite() && width > 0 && height > 0 &&
            printable.x.isFinite() && printable.y.isFinite() && printable.right.isFinite() && printable.bottom.isFinite()) {
            "Invalid paper dimensions"
        }
        val paper = Rect(0.0, 0.0, width, height)
        val area = requireNotNull(paper.intersection(printable)) { "No printable area" }
        layout = PrintLayout(paper, area)
        total = document.paginate(layout)
        require(total > 0) { "The document has no pages" }
        first = document.pages?.first ?: 1
        val last = minOf(document.pages?.last ?: total, total)
        require(first <= last) { "The selected range is outside the document" }
        count = last - first + 1
        count
    }

    fun draw(index: Int, target: DrawingCanvas, canContinue: () -> Boolean = { true }): Boolean = guarded(false) {
        require(index in 1..count) { "Invalid print page $index" }
        val borrowed = OffscreenCanvas(target)
        val page = PrintPage(first + (index - 1), total, layout)
        target.save()
        try {
            target.clip(layout.printable)
            page.checkpoint = { canContinue() && active() }
            document.render(page, borrowed)
        } finally {
            page.checkpoint = null
            try { borrowed.finish() } finally { target.restore() }
        }
        true
    }
}
