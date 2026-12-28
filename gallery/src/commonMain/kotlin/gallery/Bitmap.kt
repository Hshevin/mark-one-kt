package gallery

import io.github.hshevin.marki.Canvas
import io.github.hshevin.marki.offscreen

/** Pixel size and logical scale. A null output still executes the native draw and measurement pass. */
internal fun bitmap(width: Int, height: Int, scale: Double, path: String?, paint: (Canvas) -> Unit) {
    offscreen(width, height, scale, paint).use { image ->
        if (path != null) check(image.writePng(path)) { "Cannot write PNG to $path" }
    }
}
