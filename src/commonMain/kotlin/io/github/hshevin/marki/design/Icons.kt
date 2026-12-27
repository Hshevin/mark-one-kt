package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** Monochrome paths, independent of the available system glyphs. Names belong to the action. */
enum class Icon { BACK, NEXT, SEARCH, REFRESH, ADD, CLOSE, MORE, CHECK, MENU, DOWN, SUN, MOON, SLIDERS }

fun Scene.icon(icon: Icon, at: Rect, color: Rgba = colors.text, style: IconStyle = IconStyle()) {
    val size = minOf(style.size, at.w, at.h)
    if (size <= 0.0) return
    val scale = size / 24.0
    val stroke = minOf(style.stroke * (size / style.size), size / 4)
    fun point(x: Int, y: Int) = Pt(at.centerX + (x - 12) * scale, at.centerY + (y - 12) * scale)
    fun line(x: Int, y: Int, u: Int, v: Int) = segment(point(x, y), point(u, v), color, stroke)
    fun arc(x: Int, y: Int, a: Int, b: Int, c: Int, d: Int, u: Int, v: Int) =
        curve(point(x, y), point(a, b), point(c, d), point(u, v), color, stroke)
    fun dot(x: Int, y: Int, radius: Double) = rounded(
        Rect(point(x, y).x - radius * scale, point(x, y).y - radius * scale,
            2 * radius * scale, 2 * radius * scale), color, radius * scale)

    when (icon) {
        Icon.BACK, Icon.NEXT -> {
            val edge = if (icon == Icon.BACK) 4 else 20
            line(4, 12, 20, 12)
            line(edge, 12, 12, 4)
            line(edge, 12, 12, 20)
        }
        Icon.SEARCH -> {
            arc(3, 10, 3, 1, 17, 1, 17, 10)
            arc(3, 10, 3, 19, 17, 19, 17, 10)
            line(15, 15, 21, 21)
        }
        Icon.REFRESH -> {
            arc(20, 10, 17, 0, 3, 2, 3, 12)
            arc(3, 12, 3, 22, 17, 24, 20, 15)
            line(20, 4, 20, 10)
            line(14, 10, 20, 10)
        }
        Icon.ADD -> { line(4, 12, 20, 12); line(12, 4, 12, 20) }
        Icon.CLOSE -> { line(5, 5, 19, 19); line(5, 19, 19, 5) }
        Icon.MORE -> for (x in listOf(4, 12, 20)) dot(x, 12, 2.0)
        Icon.CHECK -> { line(3, 12, 9, 18); line(9, 18, 21, 6) }
        Icon.MENU -> for (y in listOf(5, 12, 19)) line(3, y, 21, y)
        Icon.DOWN -> { line(5, 9, 12, 16); line(12, 16, 19, 9) }
        Icon.SUN -> {
            dot(12, 12, 4.5)
            for (x in -1..1) for (y in -1..1) {
                if (x == 0 && y == 0) continue
                val r = if (x * y == 0) 8 else 6
                line(12 + x * r, 12 + y * r, 12 + x * (r + 2), 12 + y * (r + 2))
            }
        }
        Icon.MOON -> {
            arc(11, 3, 0, 4, 0, 21, 12, 21)
            arc(12, 21, 16, 21, 20, 18, 21, 14)
            arc(21, 14, 14, 17, 7, 10, 11, 3)
        }
        Icon.SLIDERS -> {
            for (y in listOf(5, 12, 19)) {
                line(3, y, 21, y)
                dot(if (y == 12) 16 else 8, y, 2.6)
            }
        }
    }
}
