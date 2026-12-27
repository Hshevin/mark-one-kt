package gallery

import io.github.hshevin.marki.Canvas

/** Pixel size and logical scale. A null output still executes the native draw and measurement pass. */
internal expect fun bitmap(width: Int, height: Int, scale: Double, path: String?, paint: (Canvas) -> Unit)
