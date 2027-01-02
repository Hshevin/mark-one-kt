package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.VisualRecord
import io.github.hshevin.marki.spi.clippedGroup
import io.github.hshevin.marki.spi.measuringLayout

// Layout passes never write a visual record. With reuse disabled this only
// distinguishes a damage comparison (needs all commands) from an input pass.
private val layoutInk = VisualRecord()

internal inline fun Scene.controlInk(crossinline paint: () -> Unit) {
    if (measuringLayout) layoutInk.paint(this, false) { paint() }
    else paint()
}

@DslMarker
internal annotation class FrameDsl

/** Only drawing and read-only visual state. An ink callback cannot implicitly
 * reach the enclosing frame's registration methods. */
@FrameDsl
internal class ControlInk(private val frame: Frame) {
    private val scene get() = frame.scene
    val pressedId get() = frame.state.host?.pressedId
    fun active(id: String) = scene.active(id)
    fun fill(at: Rect, color: Rgba) = scene.fill(at, color)
    fun rounded(at: Rect, color: Rgba, radius: Double) = scene.rounded(at, color, radius)
    fun outlined(at: Rect, fill: Rgba, stroke: Rgba?, radius: Double, width: Double) =
        scene.outlined(at, fill, stroke, radius, width)
    fun segment(a: Pt, b: Pt, color: Rgba, width: Double) = scene.segment(a, b, color, width)
    fun icon(icon: Icon, at: Rect, color: Rgba, style: IconStyle) = scene.icon(icon, at, color, style)
    fun label(
        id: String, value: String, at: Rect, style: TextStyle, color: Rgba, background: Rgba,
        overflow: Overflow, enabled: Boolean = true, center: Boolean = false, relativeTo: Pt = Pt.ZERO,
    ) = frame.label(id, value, at, style, color, background, overflow, enabled, center, relativeTo)

    fun areaPreview(
        id: String, value: String, edit: Rect, style: TextStyle, color: Rgba, background: Rgba,
    ) {
        // Match the text container's horizontal line fragment padding.
        val padding = 5.0
        val width = edit.w - padding * 2
        if (width <= 0 || edit.h <= 0) return
        val rows = (edit.h / style.lineHeight).toInt().coerceAtLeast(1)
        scene.clippedGroup(edit) {
            var start = 0
            for (row in 0 until rows) {
                val end = scene.areaLineEnd(value, start, width, style)
                val more = end < value.length
                val suffix = if (more && row == rows - 1) "…" else ""
                val line = value.substring(start, end).trimEnd() + suffix
                val box = Rect(edit.x + padding, edit.y + row * style.lineHeight, width, style.lineHeight)
                if (line.isNotEmpty()) label(id, line, box, style, color, background, Overflow.ELLIPSIS)
                if (!more) break
                start = if (value[end] == '\n') end + 1 else end
            }
        }
    }

    fun paragraph(
        saved: RegionInk?, id: String, lines: List<String>, at: Rect, style: TextStyle, color: Rgba,
        background: Rgba, overflow: Overflow, alwaysPaint: List<Int>,
    ) = frame.visual(saved, at, background) {
        frame.paragraph(id, lines, at, style, color, background, overflow, alwaysPaint)
    }

    fun control(
        key: String, at: Rect, style: Theme, background: Rgba, status: ControlState,
        open: Boolean, clipped: Boolean, draw: ControlDraw.() -> Unit,
    ) {
        val painter = ControlDraw(frame, key, at, style, background, status, open, clipped)
        if (clipped) scene.inside(at) { painter.run(draw) } else painter.run(draw)
    }
}
