@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*

internal fun COpaquePointer.gradient(box: Rect, paint: Gradient) {
    val from: Pt
    val to: Pt
    val radius: Double
    when (paint) {
        is LinearGradient -> { from = paint.from; to = paint.to; radius = 0.0 }
        is RadialGradient -> { from = paint.center; to = paint.center; radius = paint.radius }
    }
    paint.components.usePinned { rgba ->
        paint.offsets.usePinned { stops ->
            check(marki_gradient(this, box.x, box.y, box.w, box.h, from.x, from.y, to.x, to.y, radius,
                stops.addressOf(0), rgba.addressOf(0), paint.offsets.size) != 0) { "Cannot paint gradient" }
        }
    }
}
