package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

enum class BadgeTone { NEUTRAL, ACCENT, SUCCESS, WARNING, DANGER }

/** 只读状态标签。用非空文字说明状态，图标和颜色只作补充。 */
fun Ui.badge(
    id: String, text: String, tone: BadgeTone = BadgeTone.NEUTRAL, icon: Icon? = null,
    size: Size = Size.Natural,
) {
    require(text.isNotBlank() && '\n' !in text && '\r' !in text)
    val key = ids[id]
    val saved = rememberInk()
    val face = theme.type.label
    val palette = theme.palette
    val tint = when (tone) {
        BadgeTone.NEUTRAL -> palette.muted
        BadgeTone.ACCENT -> palette.accent
        BadgeTone.SUCCESS -> palette.success
        BadgeTone.WARNING -> palette.warning
        BadgeTone.DANGER -> palette.danger
    }
    val fill = palette.surface.mix(tint, .10)
    val ink = if (contrastRatio(tint, fill) >= 4.5) tint else palette.text
    val pad = theme.space.sm
    val glyph = if (icon == null) 0.0 else theme.icons.size
    val reserve = if (icon == null) 0.0 else glyph + theme.space.xs
    var preferred = 0.0
    add(Node(key, "Badge", theme, size, ink = InkBounds.button, unboundedInk = text.hasUnboundedInk(), measure = {
        preferred = it.measure(text, face) + reserve + 2 * pad
        Extent(preferred, maxOf(face.lineHeight, glyph) + theme.space.xs, minOf(preferred, reserve + 2 * pad + face.size * 3))
    }, draw = { _, box, background ->
        val at = box.copy(w = minOf(box.w, preferred))
        if (inputs.describing) inputs.describe(ControlInfo(key, at, text, Role.TEXT, readOnly = true))
        visual(saved, at, background) {
            ink {
                rounded(at, fill, at.h / 2)
                val show = icon != null && at.w >= reserve + 2 * pad + face.size
                if (show) icon(icon, Rect(at.x + pad, at.y, glyph, at.h), ink, theme.icons)
                val offset = if (show) reserve else 0.0
                label(key, text, Rect(at.x + pad + offset, at.y, maxOf(0.0, at.w - 2 * pad - offset), at.h),
                    face, ink, fill, Overflow.ELLIPSIS)
            }
        }
    }))
}
