@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import kotlin.native.Platform
import platform.posix.fputs
import platform.posix.stderr

internal actual fun warnPaintInvalidation() {
    if (Platform.isDebugBinary) fputs("MarkI: invalidate() during layout or paint invalidates input. " +
        "Use nextFrame for animation or change state in an event.\n", stderr)
}
