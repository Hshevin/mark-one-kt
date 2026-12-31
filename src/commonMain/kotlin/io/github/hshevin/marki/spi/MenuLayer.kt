package io.github.hshevin.marki.spi

import io.github.hshevin.marki.*

/** Shared by a mounted region and the workspace. Placement, cursor, scroll and
 * the lifetime of a command belong to the Core implementation. */
@FrameworkApi
interface MenuLayer {
    fun frame(anchor: Rect, bounds: Rect): Rect
    fun scroll(by: Double): Boolean
    fun key(event: Key, dismiss: () -> Unit, invalidate: () -> Unit): Boolean
    fun paint(
        scene: Scene, id: String, title: String, anchor: Rect, bounds: Rect,
        dismiss: () -> Unit, invalidate: () -> Unit,
    )
}

@FrameworkApi
fun menuLayer(entries: List<MenuEntry>): MenuLayer = MenuSession(entries)
