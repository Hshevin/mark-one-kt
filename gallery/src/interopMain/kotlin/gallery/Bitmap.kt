@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package gallery

import gallery.bitmap.*
import io.github.hshevin.marki.*

internal actual fun bitmap(width: Int, height: Int, scale: Double, path: String?, paint: (Canvas) -> Unit) {
    val image = checkNotNull(gallery_bitmap(width, height, scale)) { "Cannot create a native bitmap" }
    var painted = false
    try {
        paint(systemCanvas(checkNotNull(gallery_context(image))))
        painted = true
    } finally {
        val saved = gallery_finish(image, path.takeIf { painted })
        if (painted) check(saved != 0) { "Cannot finish rendering or write PNG to $path" }
    }
}
