@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package io.github.hshevin.marki.pdf

import kotlinx.cinterop.COpaquePointer
import platform.windows.*

internal fun <T> withGlobalModule(path: String, action: (COpaquePointer) -> T): T {
    val module = checkNotNull(LoadLibraryW(path))
    return try { action(module) } finally { FreeLibrary(module) }
}
