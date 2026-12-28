package consumer

import io.github.hshevin.marki.*

// These public references had unambiguous types before retained drawing was added.
// Keep the inferred declarations separate from the typed uses.
@Suppress("unused")
private fun existingReferences(window: Window, surface: Surface, peer: SurfacePeer) {
    val invalidateWindow = window::invalidate
    val invalidateSurface = surface::invalidate
    val redraw = peer::redraw
    val frame = surface::frame
    val actions: List<() -> Unit> = listOf(invalidateWindow, invalidateSurface, redraw)
    actions.forEach { it() }
    frame(1.0) { _, _, _ -> }
}
