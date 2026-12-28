package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/**
 * Lives inside one declaration. A new declaration (including new theme, inputs or font key)
 * starts empty. Store only visual values, never a Frame, a Scene or an action.
 */
internal class RegionInk {
    val span = InkSpan()
    var box: Rect? = null
    var viewport: Rect? = null
    var origin: Pt? = null
    var limit: Rect? = null
    var background: Rgba? = null
    var colors: ControlPaint? = null
    var value = 0.0
}

internal fun Ui.rememberInk() = if (registry.recording == null) null else RegionInk()

/** Only wrap drawing of immutable built-ins. Always sample motion, update anchors and register
 * hits and semantics outside this block. Ordinary custom drawing is never replayed. */
internal inline fun Frame.visual(
    saved: RegionInk?, at: Rect, background: Rgba,
    colors: ControlPaint? = null, value: Double = 0.0, draw: () -> Unit,
) {
    if (saved == null) return draw()
    val trace = scene.paintTrace ?: return draw()
    val viewport = paintViewport ?: return draw() // Observer, transformed content or captured layer.
    if (!trace.safe || scene.nativeSurface !== state.host || state.host == null ||
        scene.textMeasurements?.environment == null) return draw()
    val start = trace.position
    val same = saved.box == at && saved.origin == scene.offset && saved.limit == scene.paintLimit &&
        saved.viewport == viewport && saved.background == background && saved.colors == colors && saved.value == value
    if (!same || !trace.recall(saved.span, scene.layoutOnly)) draw()
    if (scene.layoutOnly) return
    trace.remember(saved.span, start)
    saved.box = at
    saved.origin = scene.offset
    saved.limit = scene.paintLimit
    saved.viewport = viewport
    saved.background = background
    saved.colors = colors
    saved.value = value
}
