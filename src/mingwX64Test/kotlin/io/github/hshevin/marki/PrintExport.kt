@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

internal actual val landscapeTestBounds = Rect(18.0, 18.0, 756.0, 576.0)
internal actual val printTestExtension = "emf"
internal actual fun PrintSession.exportTestPages(path: String) = systemPrint(this, null, path)
