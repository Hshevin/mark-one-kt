package sample

import io.github.hshevin.marki.*

/** Synthetic rows only. Each page can be requested independently by the system. */
internal fun printExample(): PrintDocument {
    val rows = List(120) { "MarkI   ·   Sample row ${it + 1}" }
    val line = 20.0
    fun lines(layout: PrintLayout) = ((layout.printable.h - 96) / line).toInt().coerceAtLeast(1)
    return PrintDocument("MarkI Sample", paper = PrintPaper.A4, paginate = { layout ->
        val perPage = lines(layout)
        (rows.size + perPage - 1) / perPage
    }) { page, canvas ->
        val area = page.layout.printable.outset(-12.0)
        val ink = Rgba(26, 48, 63)
        val header = area.copy(h = 30.0)
        canvas.fill(header, LinearGradient(header.topLeft, Pt(header.right, header.top), ink, Rgba(25, 111, 119)))
        canvas.text("MarkI", header, 16.0, Rgba(255, 255, 255), strong = true, center = true, italic = true)
        val count = lines(page.layout)
        val first = (page.number - 1) * count
        for (index in first until minOf(rows.size, first + count)) {
            val row = area.copy(y = area.y + 40 + line * (index - first), h = line)
            canvas.text(rows[index], row, 12.0, ink, false, false)
        }
        canvas.text("${page.number} / ${page.count}", area.copy(y = area.bottom - line, h = line),
            11.0, ink, false, true)
    }
}
