package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Pt
import com.rheniumnote.core.geometry.Rect
import com.rheniumnote.core.model.Rgba

enum class Role { BUTTON, ITEM, DRAG_HANDLE, TEXT, FIELD }

/** Visible, clipped controls. Unlike a hit target, this retains no application callbacks. */
data class ControlInfo(
    val id: String, val at: Rect, val name: String, val role: Role,
    val enabled: Boolean = true, val selected: Boolean = false, val focused: Boolean = false,
)

open class Hit(
    val id: String, val at: Rect, val name: String, val role: Role, val run: () -> Unit = {},
    val track: ((Pt) -> Unit)? = null, val cancel: () -> Unit = {},
    /** Include in hover and hit testing, but leave the gesture to the content. */
    val passive: Boolean = false,
)

fun List<Hit>.hitAt(point: Pt): Hit? = lastOrNull { it.at.contains(point) }

open class Scene(
    private val canvas: Canvas, val colors: Colors, val density: Double,
    private val targets: MutableList<Hit>, private val hover: String?, private val pressed: String?,
) {
    private var origin = Pt.ZERO
    private var limit: Rect? = null
    private var descriptions: MutableList<ControlInfo>? = null

    /** Collect descriptions during this draw only. Normal frames allocate no description list. */
    fun describeControls(draw: () -> Unit): List<ControlInfo> {
        check(descriptions == null)
        val result = mutableListOf<ControlInfo>()
        descriptions = result
        try { draw() } finally { descriptions = null }
        return result
    }

    /** A modal layer replaces both the underlying hit targets and their descriptions. */
    fun clearControls() {
        targets.clear()
        descriptions?.clear()
    }

    protected fun absolute(area: Rect) = area.translate(origin.x, origin.y)

    protected fun visible(area: Rect): Rect? {
        if (area.w <= 0 || area.h <= 0) return null
        val rect = absolute(area)
        val outer = limit ?: return rect
        return outer.intersection(rect)
    }

    protected fun register(target: Hit) {
        descriptions?.add(ControlInfo(target.id, target.at, target.name, target.role))
        targets.add(target)
    }

    internal fun fieldBounds(field: TextField, box: Rect, focused: Boolean): Rect? {
        val at = visible(box) ?: return null
        descriptions?.add(ControlInfo(field.id, at, field.label, Role.FIELD, focused = focused))
        return at
    }

    internal fun fieldHit(field: TextField, at: Rect, action: () -> Unit) {
        targets.add(Hit(field.id, at, field.label, Role.FIELD, action))
    }

    /** Clip drawing and hit testing to [at]. Within [draw], its top left becomes the origin. */
    fun inside(at: Rect, draw: () -> Unit) {
        val clip = visible(at) ?: return
        val before = origin
        val outer = limit
        canvas.save()
        try {
            limit = clip
            origin = before + at.topLeft
            canvas.clip(at)
            canvas.translate(at.x, at.y)
            draw()
        } finally {
            origin = before
            limit = outer
            canvas.restore()
        }
    }

    fun active(id: String) = hover == id && (pressed == null || pressed == id)

    fun hit(id: String, area: Rect, name: String = id, action: () -> Unit) =
        item(id, area, name, action = action)

    fun item(id: String, area: Rect, name: String, selected: Boolean = false, enabled: Boolean = true, action: () -> Unit) {
        val at = visible(area) ?: return
        descriptions?.add(ControlInfo(id, at, name, Role.ITEM, enabled, selected))
        if (enabled) targets.add(Hit(id, at, name, Role.ITEM, action))
    }

    /** [move] receives press, motion and final release in the original local coordinates.
     * Commit the preview in [finish] and discard it in [cancel]. */
    fun drag(id: String, area: Rect, name: String = id, cancel: () -> Unit = {},
             finish: () -> Unit = {}, move: (Pt) -> Unit) {
        val base = origin
        register(Hit(id, visible(area) ?: return, name, Role.DRAG_HANDLE, finish, track = { move(it - base) }, cancel = cancel))
    }

    fun fill(box: Rect, color: Rgba) {
        if (box.w > 0 && box.h > 0) canvas.fill(box, color)
    }

    fun rounded(box: Rect, color: Rgba, corner: Double = 6.0) {
        val n = minOf(corner, box.w / 2, box.h / 2)
        if (n <= 0) return fill(box, color)
        fill(Rect(box.left + n, box.y, box.w - 2 * n, box.h), color)
        fill(Rect(box.x, box.top + n, box.w, box.h - 2 * n), color)
        for (x in listOf(box.left + n, box.right - n)) for (y in listOf(box.top + n, box.bottom - n))
            canvas.circle(Pt(x, y), n, color)
    }

    fun label(words: String, box: Rect, size: Double = 13.0, color: Rgba = colors.text,
              strong: Boolean = false, center: Boolean = false) {
        if (words.isEmpty() || box.w < 4 || box.h < 1) return
        val line = words.substringBefore('\n')
        if (line.isNotEmpty()) canvas.text(line, box, size, color, strong, center)
    }

    fun button(id: String, title: String, at: Rect, on: Boolean = false, enabled: Boolean = true,
               danger: Boolean = false, name: String = title, selected: Boolean = false, action: () -> Unit) {
        if (at.w < 8 || at.h <= 0) return
        when {
            (on || selected) && enabled -> rounded(at, colors.strong)
            enabled && active(id) -> rounded(at, if (id == pressed) colors.pressed else colors.hover)
        }
        val ink = when {
            !enabled -> colors.disabled
            on || selected -> colors.onStrong
            danger -> colors.danger
            else -> colors.text
        }
        label(title, at, if (title == "＋" || title == "−") 17.0 else 13.0, ink, center = true)
        val bounds = visible(at) ?: return
        descriptions?.add(ControlInfo(id, bounds, name, Role.BUTTON, enabled, selected))
        if (enabled) targets.add(Hit(id, bounds, name, Role.BUTTON, action))
    }

    fun line(x: Double, y: Double, w: Double, h: Double = 1.0) = fill(Rect(x, y, w, h), colors.hairline)
}
