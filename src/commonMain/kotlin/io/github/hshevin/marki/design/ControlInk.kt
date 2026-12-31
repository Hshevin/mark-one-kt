package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.VisualRecord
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
