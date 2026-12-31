package drawing

import io.github.hshevin.marki.*

private val cream = Rgba(249, 247, 239)
private val night = Rgba(17, 41, 48)

internal fun palette(dark: Boolean): Colors {
    val paper = if (dark) night else cream
    val ink = if (dark) cream else night
    val soft = if (dark) Rgba(178, 201, 202) else Rgba(68, 91, 91)
    return Colors(paper, ink, soft, soft, soft, soft, ink.withAlpha(24), ink.withAlpha(48),
        ink, paper, Rgba(196, 75, 54))
}

private fun frame(r: Rect, radius: Double) = VectorPath {
    moveTo(Pt(r.x + radius, r.y))
    lineTo(Pt(r.right - radius, r.y))
    quadTo(Pt(r.right, r.y), Pt(r.right, r.y + radius))
    lineTo(Pt(r.right, r.bottom - radius))
    quadTo(Pt(r.right, r.bottom), Pt(r.right - radius, r.bottom))
    lineTo(Pt(r.x + radius, r.bottom))
    quadTo(Pt(r.x, r.bottom), Pt(r.x, r.bottom - radius))
    lineTo(Pt(r.x, r.y + radius))
    quadTo(r.topLeft, Pt(r.x + radius, r.y))
    close()
}

private fun lens(center: Pt, radius: Double) = VectorPath {
    val k = radius * 0.55228475
    fun at(x: Double, y: Double) = center + Pt(x, y)
    moveTo(at(radius, 0.0))
    cubicTo(at(radius, k), at(k, radius), at(0.0, radius))
    cubicTo(at(-k, radius), at(-radius, k), at(-radius, 0.0))
    cubicTo(at(-radius, -k), at(-k, -radius), at(0.0, -radius))
    cubicTo(at(k, -radius), at(radius, -k), at(radius, 0.0))
    close()
}

internal class Viewer(private val source: RasterImage, private val changed: () -> Unit) {
    var focus = Pt(0.43, 0.675)
        private set
    var magnify = true
        private set
    var mirror = false
        private set

    private fun move(point: Pt) {
        focus = Pt(point.x.coerceIn(0.0, 1.0), point.y.coerceIn(0.0, 1.0))
        changed()
    }

    fun toggleLens() { magnify = !magnify; changed() }
    fun flip() {
        mirror = !mirror
        // Follow the same source pixel when the image is reflected.
        move(Pt(1.0 - focus.x, focus.y))
    }

    fun key(key: Key): Boolean {
        when (key.name) {
            "m" -> flip()
            "l" -> toggleLens()
            "left" -> move(focus - Pt(0.03, 0.0))
            "right" -> move(focus + Pt(0.03, 0.0))
            "up" -> move(focus - Pt(0.0, 0.03))
            "down" -> move(focus + Pt(0.0, 0.03))
            else -> return false
        }
        return true
    }

    fun paint(scene: Scene, bounds: Rect) = with(scene) {
        fill(bounds, colors.paper)
        val margin = if (bounds.w < 480) 14.0 else 24.0
        val right = bounds.right - margin
        val view = Rect(margin, 70.0, bounds.w - 2 * margin, bounds.h - 120.0)
        val on = colors.strong
        val fit = maxOf(view.w / source.width, view.h / source.height)
        val w = view.w / fit
        val h = view.h / fit
        val crop = Rect((source.width - w) / 2, (source.height - h) / 2, w, h)
        val x = if (mirror) 1.0 - focus.x else focus.x
        val pixel = Pt(crop.x + x * w, crop.y + focus.y * h)
        val point = Pt(view.x + x * view.w, view.y + focus.y * view.h)
        val radius = minOf(110.0, view.w / 5, view.h / 4)

        label("MarkI  /  Lens", Rect(margin, 13.0, view.w - 166, 42.0), 21.0, on, strong = true)
        label("Lens", Rect(right - 152, 17.0, 68.0, 34.0), center = true)
        item("lens", Rect(right - 152, 17.0, 68.0, 34.0), "Lens", role = Role.BUTTON, selected = magnify, hint = "Toggle magnification (L)", action = ::toggleLens)
        label("Mirror", Rect(right - 78, 17.0, 78.0, 34.0), center = true)
        item("mirror", Rect(right - 78, 17.0, 78.0, 34.0), "Mirror", role = Role.BUTTON, selected = mirror, hint = "Reflect horizontally (M)", action = ::flip)

        // Only drawing is transformed. The hit area and arrow-key controls use window coordinates.
        if (supportsDrawing) clipped(frame(view, 18.0)) {
            val reflection = if (mirror) Affine(a = -1.0, tx = 2 * view.centerX) else Affine()
            transformed(reflection) {
                image(source, view, crop)
                if (magnify) {
                    val rim = lens(point, radius)
                    val half = radius / (fit * 2.0)
                    val detail = Rect(pixel.x - half, pixel.y - half, half * 2, half * 2)
                    val box = Rect(point.x - radius, point.y - radius, radius * 2, radius * 2)
                    clipped(rim) {
                        fill(box, colors.paper)
                        image(source, box, detail)
                    }
                    stroke(rim, night.withAlpha(80), 9.0)
                    stroke(rim, cream, 5.0)
                }
            }
        }
        if (magnify) {
            val previous = focus
            drag("focus", view, "Move the lens", cancel = { move(previous) }) { p ->
                move(Pt((p.x - view.x) / view.w, (p.y - view.y) / view.h))
            }
        }
        val note = if (magnify) "2×   Drag or use arrow keys" else "L   Toggle lens"
        label(note, Rect(margin, view.bottom, view.w, 46.0), 13.0, colors.secondary)
        if (view.w > 420) {
            val size = "${source.width} × ${source.height} px"
            val width = (fixedWidth(size, 13.0) ?: 152.0) + 3
            fixed(size, Rect(right - width, view.bottom, width, 46.0), 13.0, colors.secondary)
        }
    }
}
