package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/**
 * Lives inside one declaration. A new declaration (including new theme, inputs or font key)
 * starts empty. Store only visual values, never a Frame, a Scene or an action.
 */
internal class RegionInk {
    val record = VisualRecord()
    var box: Rect? = null
    var viewport: Rect? = null
    var background: Rgba? = null
    var colors: ControlPaint? = null
    var value = 0.0
}

internal fun Ui.rememberInk() = if (registry.recording == null) null else RegionInk()

/** Only wrap drawing of immutable built-ins. Always sample motion, update anchors and register
 * hits and semantics outside this block. Ordinary custom drawing is never replayed. */
internal fun Frame.visual(
    saved: RegionInk?, at: Rect, background: Rgba,
    colors: ControlPaint? = null, value: Double = 0.0, draw: () -> Unit,
) {
    if (saved == null) return draw()
    val viewport = paintViewport ?: return draw() // Observer, transformed content or captured layer.
    if (scene.contentSurface !== state.host || state.host == null ||
        scene.textMeasurements?.environment == null) return draw()
    val same = saved.box == at && saved.viewport == viewport && saved.background == background &&
        saved.colors == colors && saved.value == value
    if (!saved.record.paint(scene, same, draw)) return
    saved.box = at
    saved.viewport = viewport
    saved.background = background
    saved.colors = colors
    saved.value = value
}
