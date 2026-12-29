@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

internal actual val printTestExtension = "pdf"
internal actual fun PrintSession.exportTestPages(path: String) = systemPrint(this, null, path)
