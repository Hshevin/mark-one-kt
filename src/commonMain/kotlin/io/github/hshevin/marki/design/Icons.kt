package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.math.*

/** Monochrome paths, independent of the available system glyphs. Names belong to the action. */
enum class Icon {
    BACK, NEXT, SEARCH, REFRESH, ADD, CLOSE, MORE, CHECK, MENU, DOWN, SUN, MOON, SLIDERS,
    PHONE, COMPUTER, FOLDER, FILE, SEND, RECEIVE, COPY, PAUSE, PLAY, QR_CODE, SETTINGS, TRASH, WARNING, INFO,
}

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

    fun outline(vararg xy: Int) {
        for (i in xy.indices step 2) {
            val j = (i + 2) % xy.size
            line(xy[i], xy[i + 1], xy[j], xy[j + 1])
        }
    }
    fun ring(radius: Int) {
        val k = (radius * .5523).roundToInt()
        val a = 12 - radius
        val b = 12 + radius
        arc(12, a, 12 + k, a, b, 12 - k, b, 12)
        arc(b, 12, b, 12 + k, 12 + k, b, 12, b)
        arc(12, b, 12 - k, b, a, 12 + k, a, 12)
        arc(a, 12, a, 12 - k, 12 - k, a, 12, a)
    }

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
        Icon.PHONE -> {
            outline(6, 2, 18, 2, 18, 22, 6, 22)
            line(10, 18, 14, 18)
        }
        Icon.COMPUTER -> {
            outline(2, 4, 22, 4, 22, 17, 2, 17)
            line(12, 17, 12, 21)
            line(7, 21, 17, 21)
        }
        Icon.FOLDER -> outline(2, 5, 9, 5, 12, 8, 22, 8, 22, 20, 2, 20)
        Icon.FILE -> {
            outline(5, 2, 14, 2, 20, 8, 20, 22, 5, 22)
            line(14, 2, 14, 8)
            line(14, 8, 20, 8)
        }
        Icon.SEND -> {
            line(12, 3, 12, 21)
            line(4, 11, 12, 3)
            line(12, 3, 20, 11)
        }
        Icon.RECEIVE -> {
            line(12, 2, 12, 15)
            line(6, 9, 12, 15)
            line(12, 15, 18, 9)
            line(3, 15, 3, 21)
            line(3, 21, 21, 21)
            line(21, 21, 21, 15)
        }
        Icon.COPY -> {
            outline(8, 8, 21, 8, 21, 21, 8, 21)
            line(3, 16, 3, 3)
            line(3, 3, 16, 3)
        }
        Icon.PAUSE -> for (x in listOf(8, 16)) segment(point(x, 5), point(x, 19), color, stroke * 2)
        Icon.PLAY -> outline(6, 3, 21, 12, 6, 21)
        Icon.QR_CODE -> {
            for ((x, y) in listOf(3 to 3, 14 to 3, 3 to 14))
                outline(x, y, x + 7, y, x + 7, y + 7, x, y + 7)
            line(14, 14, 17, 14)
            line(17, 14, 17, 18)
            line(21, 17, 21, 21)
            line(14, 21, 16, 21)
        }
        Icon.SETTINGS -> {
            ring(3)
            // Six teeth share the wheel contour, leaving the centre open.
            val offsets = intArrayOf(-22, -13, 13, 22)
            fun gear(i: Int): Pt {
                val angle = (i / 4 * 60 + offsets[i % 4]) * PI / 180
                val r = if (i % 4 in 1..2) 10.5 else 7.5
                return Pt(at.centerX + r * scale * sin(angle), at.centerY - r * scale * cos(angle))
            }
            for (i in 0 until 24) segment(gear(i), gear(i + 1), color, stroke)
        }
        Icon.TRASH -> {
            line(3, 6, 21, 6)
            line(9, 2, 15, 2)
            line(5, 6, 6, 21)
            line(6, 21, 18, 21)
            line(18, 21, 19, 6)
            line(10, 10, 10, 17)
            line(14, 10, 14, 17)
        }
        Icon.WARNING -> {
            outline(12, 3, 22, 21, 2, 21)
            line(12, 10, 12, 14)
            dot(12, 17, 1.2)
        }
        Icon.INFO -> {
            ring(10)
            dot(12, 7, 1.3)
            line(12, 11, 12, 17)
        }
    }
}
