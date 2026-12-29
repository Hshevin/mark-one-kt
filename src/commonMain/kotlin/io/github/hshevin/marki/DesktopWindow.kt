package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/**
 * Coordinates grow right/down from the primary screen's top left. Origins and screen work areas
 * use the native desktop grid (AppKit points, Win32 physical pixels, GDK logical coordinates).
 * Client widths, heights and local points are always logical. Convert a point through both
 * windows, never by multiplying a global origin by a window's density.
 */
@FrameworkApi
data class DesktopFrame(
    val bounds: Rect, val unitsPerPoint: Double, val visible: Boolean = true, val order: Int = 0,
) {
    init { require(unitsPerPoint.isFinite() && unitsPerPoint > 0.0) }

    fun toDesktop(local: Pt) = bounds.topLeft + local * unitsPerPoint
    fun toLocal(desktop: Pt) = (desktop - bounds.topLeft) / unitsPerPoint
    fun contains(desktop: Pt): Boolean {
        val p = toLocal(desktop)
        return visible && p.x in 0.0..bounds.w && p.y in 0.0..bounds.h
    }
}

@FrameworkApi
data class DesktopScreen(val work: Rect, val unitsPerPoint: Double) {
    init { require(unitsPerPoint.isFinite() && unitsPerPoint > 0.0 && work.w > 0.0 && work.h > 0.0) }

    /** Fit a client origin in desktop units and a logical size to the destination monitor. */
    fun fit(bounds: Rect): Rect {
        val w = minOf(bounds.w, work.w / unitsPerPoint)
        val h = minOf(bounds.h, work.h / unitsPerPoint)
        return Rect(bounds.x.coerceIn(work.x, maxOf(work.x, work.right - w * unitsPerPoint)),
            bounds.y.coerceIn(work.y, maxOf(work.y, work.bottom - h * unitsPerPoint)), w, h)
    }
}

/** Optional, owner-thread-only host capability. A compositor can allow new windows while denying
 * global positions. In that case [frame] and [screen] return null and [place] returns false.
 * [openChild] shares the caller's event loop. Closing a child never quits that loop. */
internal interface DesktopWindow {
    val frame: DesktopFrame?
    fun screen(point: Pt): DesktopScreen?
    fun openChild(options: WindowOptions, at: Rect, create: (Window) -> WindowContent): Window?
    fun place(at: Rect): Boolean
    fun activate()
}
