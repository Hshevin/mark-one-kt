package io.github.hshevin.marki.design

import io.github.hshevin.marki.Rect

/**
 * Preflight a [UiState.showMenu] for a separately painted native view. Pass the
 * clipped popup viewport in Surface coordinates. No layout, scrolling or focus changes.
 * Button menus have no surface anchor before layout and return null.
 */
fun UiState.menuBounds(viewport: Rect): Rect? {
    if (!menuOpen || viewport.w <= 0 || viewport.h <= 0 ||
        !viewport.right.isFinite() || !viewport.bottom.isFinite()) return null
    val current = popup ?: return null
    val anchor = current.surfaceAnchor?.popupAnchorIn(viewport) ?: return null
    return current.menu.frame(anchor, viewport)
}
