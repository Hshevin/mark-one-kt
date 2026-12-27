package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Rect

/** A single delayed hint per surface. Never captures a Hit, application callback or Scene. */
internal class Hint(private val surface: Surface) {
    private data class Anchor(val id: String, val subject: String?, val box: Rect, val text: String)
    private var anchor: Anchor? = null
    private var timer: Cancellation? = null
    private var showing = false

    fun hide() {
        timer?.cancel()
        timer = null
        anchor = null
        if (showing) {
            showing = false
            surface.redraw()
        }
    }

    fun hover(hit: Hit?) {
        if (hit?.hint.isNullOrBlank()) return hide()
        val next = Anchor(hit.id, hit.subject, hit.at, hit.hint)
        if (next == anchor) return
        hide()
        anchor = next
        timer = surface.after(500) {
            timer = null
            if (anchor == next && valid(next)) {
                showing = true
                surface.redraw()
            }
        }
    }

    private fun valid(at: Anchor) = surface.targets.any {
        it.id == at.id && it.subject == at.subject && it.at == at.box && it.hint == at.text
    }

    fun paint(scene: Scene, bounds: Rect) {
        val at = anchor ?: return
        if (!valid(at)) return hide()
        if (!showing || bounds.w < 36 || bounds.h < 36) return
        val width = minOf(bounds.w - 8, 360.0, 16.0 + at.text.take(60).sumOf { if (it.code < 128) 8 else 14 })
        val x = at.box.centerX - width / 2
        val y = if (at.box.bottom + 34 <= bounds.bottom) at.box.bottom + 5 else at.box.top - 31
        val box = Rect(x.coerceIn(bounds.left + 4, bounds.right - width - 4),
            y.coerceIn(bounds.top + 4, bounds.bottom - 30), width, 26.0)
        scene.rounded(box, scene.colors.outline, 5.0)
        scene.rounded(box.outset(-1.0), scene.colors.paper, 4.0)
        scene.label(at.text, box.outset(-4.0), 12.0, center = true)
    }
}
