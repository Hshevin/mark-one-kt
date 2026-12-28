package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

private fun Rect.overlaps(clip: Rect) =
    left < clip.right && right > clip.left && top < clip.bottom && bottom > clip.top

// Native labels are centred on the line, including in a control squeezed below its font size.
internal fun Rect.lineIn(clip: Rect, origin: Pt, font: Double): Boolean {
    val half = maxOf(h * .5, font * .75)
    return left + origin.x < clip.right && right + origin.x > clip.left &&
        centerY + origin.y - half < clip.bottom && centerY + origin.y + half > clip.top
}

/** Test the node's own ink. List and data controls bind even out of view, native views
 * must report COVERED to their host, and unknown components keep their original behaviour. */
internal fun Node.drawsIn(clip: Rect): Boolean {
    val box = bounds
    if (box.overlaps(clip)) return true
    if (group != null) return false
    return when (component) {
        "Custom", "Spacer" -> false
        "Text", "Title" -> {
            // Text can have more lines than its constrained box. Frame.label checks each line.
            box.top < clip.bottom && box.left < clip.right && box.right > clip.left &&
                (size.height != null || size.maxHeight.isFinite() || box.top + height > clip.top)
        }
        "Button", "IconButton", "MenuButton" -> {
            val width = theme.icons.size + theme.space.sm
            val radius = maxOf(box.w, width) * .5
            val half = maxOf(box.h * .5, theme.type.label.size * .75)
            box.centerX - radius < clip.right && box.centerX + radius > clip.left &&
                box.centerY - half < clip.bottom && box.centerY + half > clip.top
        }
        "Switch" -> {
            val left = box.right - theme.space.sm - theme.sizes.track
            val half = maxOf(box.h * .5, theme.type.body.size * .75, theme.sizes.thumb * .5 + 2)
            minOf(box.left, left) < clip.right && box.right > clip.left &&
                box.centerY - half < clip.bottom && box.centerY + half > clip.top
        }
        "TextField", "SearchField" -> {
            val right = if (component == "SearchField") box.left + theme.space.sm + theme.icons.size else box.right
            val half = maxOf(box.h * .5, theme.type.body.size * .75)
            box.left < clip.right && maxOf(box.right, right) > clip.left &&
                box.centerY - half < clip.bottom && box.centerY + half > clip.top
        }
        else -> true
    }
}
