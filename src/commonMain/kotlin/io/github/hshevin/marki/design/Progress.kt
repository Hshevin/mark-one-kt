package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*
import kotlin.math.*

/** 水平进度条。value 为 0 到 1，越界时截到端点，非有限值会抛出 IllegalArgumentException。null 表示总量未知。valueText 可提供读屏说明。 */
fun Ui.progressBar(
    id: String, name: String, value: Double?, valueText: String? = null, subject: String? = null,
    size: Size = Size.Natural,
) = progress(id, name, value, valueText, subject, size, ring = false)

/** 从顶部顺时针绘制进度。value 为 0 到 1，越界时截到端点，非有限值会抛出 IllegalArgumentException。null 表示总量未知。减少动效时显示静止弧线。 */
fun Ui.progressRing(
    id: String, name: String, value: Double?, valueText: String? = null, subject: String? = null,
    size: Size = Size.Natural,
) = progress(id, name, value, valueText, subject, size, ring = true)

private fun Ui.progress(
    local: String, name: String, value: Double?, valueText: String?, subject: String?, size: Size, ring: Boolean,
) {
    require(name.isNotBlank())
    require(value == null || value.isFinite())
    val target = value?.coerceIn(0.0, 1.0)
    val id = ids[local]
    val saved = rememberInk()
    val side = theme.sizes.control
    val colors = theme.palette
    add(Node(id, if (ring) "ProgressRing" else "ProgressBar", theme, size, ink = InkBounds.box, measure = {
        if (ring) Extent(side, side) else Extent(theme.sizes.field, 6.0, side)
    }, draw = { _, box, background ->
        val d = minOf(box.w, box.h)
        val at = if (ring) Rect(box.centerX - d / 2, box.centerY - d / 2, d, d) else box
        if (d <= 0) return@Node
        val visible = scene.nativeClip(at) ?: return@Node
        val damage = visible.takeIf { scene.directDrawing && scene.contentSurface === state.host }
        if (inputs.describing) {
            // Equal bounds retain the progress role without publishing a numeric value.
            val range = ControlRange(0.0, if (target == null) 0.0 else 1.0, target ?: 0.0, 0.0, Axis.HORIZONTAL)
            inputs.describe(ControlInfo(id, at, name, Role.STATUS, value = valueText, hint = valueText,
                range = range, readOnly = true, subject = subject))
        }
        val motion = theme.motion
        val clock = state.transitions.takeUnless { motion.reduced }
        val t = if (target == null) clock?.cycle(damage) ?: .25 else
            clock?.fraction("$id/progress/${inputs.scoped(subject)}", target, motion.toggleMs, damage) ?: target
        scene.controlInk {
            visual(saved, at, background, value = t) {
                // Cubic control points may lie outside the circle. Bound their damage as well as the pixels.
                if (ring) scene.clippedGroup(at) {
                    if (target != 1.0 || t != 1.0) scene.progressArc(at, colors.divider, 0.0, 1.0)
                    if (target == null) scene.progressArc(at, colors.accent, t, .30)
                    else if (t > 0) scene.progressArc(at, colors.accent, 0.0, t)
                } else {
                    scene.rounded(at, colors.divider, d / 2)
                    val start = if (target == null) (1 - cos(2 * PI * t)) * .35 else 0.0
                    val width = at.w * if (target == null) .30 else t
                    if (width > 0) scene.rounded(at.copy(x = at.x + start * at.w, w = width), colors.accent, d / 2)
                }
            }
        }
    }))
}

// Split at quarter turns. Scene.curve keeps each segment in the damage trace.
private fun Scene.progressArc(at: Rect, color: Rgba, start: Double, turns: Double) {
    val width = at.w / 9
    val radius = (at.w - width) / 2
    fun point(angle: Double) = Pt(at.centerX + radius * sin(angle), at.centerY - radius * cos(angle))
    val first = start * 2 * PI
    if (turns * 2 * PI * radius < width / 2) {
        circle(point(first), width / 2, color)
        return
    }
    val count = ceil(turns * 4).toInt()
    val step = turns * 2 * PI / count
    val handle = radius * 4 / 3 * tan(step / 4)
    fun tangent(angle: Double) = Pt(handle * cos(angle), handle * sin(angle))
    for (i in 0 until count) {
        val a = first + i * step
        val b = a + step
        val from = point(a)
        val to = point(b)
        curve(from, from + tangent(a), to - tangent(b), to, color, width)
    }
}
