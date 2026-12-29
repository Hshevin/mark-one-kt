@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

// GTK's Letter setup has a .56 inch bottom margin, on the left in landscape.
internal actual val landscapeTestBounds = Rect(40.32, 18.0, 733.68, 576.0)
internal actual val printTestExtension = "pdf"
internal actual fun PrintSession.exportTestPages(path: String) = systemPrint(this, null, path)
