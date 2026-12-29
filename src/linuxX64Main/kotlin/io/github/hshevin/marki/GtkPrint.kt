@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*

internal fun PrintSession.drawNative(index: Int, context: COpaquePointer) =
    draw(index, systemCanvas(context) as DrawingCanvas)
