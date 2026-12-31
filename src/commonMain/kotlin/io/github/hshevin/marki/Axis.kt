package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

enum class Axis {
    HORIZONTAL, VERTICAL;

    @FrameworkApi val other get() = if (this == HORIZONTAL) VERTICAL else HORIZONTAL
    @FrameworkApi fun coordinate(p: Pt) = if (this == HORIZONTAL) p.x else p.y
    @FrameworkApi fun length(box: Rect) = if (this == HORIZONTAL) box.w else box.h

    /** Offsets are relative to the beginning of the track, in logical units. */
    @FrameworkApi fun slice(box: Rect, offset: Double, length: Double) = if (this == HORIZONTAL)
        Rect(box.x + offset, box.y, length, box.h)
    else Rect(box.x, box.y + offset, box.w, length)
}
