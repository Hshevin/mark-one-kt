@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package io.github.hshevin.marki.pdf

import kotlinx.cinterop.COpaquePointer
import platform.posix.*

internal fun <T> withGlobalModule(path: String, action: (COpaquePointer) -> T): T {
    val module = checkNotNull(dlopen(path, RTLD_NOW or RTLD_GLOBAL))
    return try { action(module) } finally { dlclose(module) }
}
