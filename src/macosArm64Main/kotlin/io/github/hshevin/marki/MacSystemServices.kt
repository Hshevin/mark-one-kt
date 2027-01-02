@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import platform.AppKit.NSWorkspace
import platform.Foundation.*

internal actual fun performFileAction(paths: List<String>, open: Boolean): FileActionResult {
    check(NSThread.isMainThread)
    if (paths.isEmpty() || paths.any { !it.isLocalPath() }) return FileActionResult.INVALID_PATH
    if (paths.any { !NSFileManager.defaultManager.fileExistsAtPath(it) }) return FileActionResult.NOT_FOUND
    val urls = paths.map { NSURL.fileURLWithPath(it) }
    val workspace = NSWorkspace.sharedWorkspace
    if (!open) workspace.activateFileViewerSelectingURLs(urls)
    else if (!workspace.openURL(urls.single())) return FileActionResult.FAILED
    return FileActionResult.SUBMITTED
}

actual fun beginActivity(reason: String, level: ActivityLevel): SystemActivity {
    require(reason.isNotBlank())
    val options = when (level) {
        ActivityLevel.PREVENT_IDLE_SLEEP -> NSActivityUserInitiated
        ActivityLevel.ALLOW_IDLE_SLEEP -> NSActivityUserInitiatedAllowingIdleSystemSleep
    }
    val process = NSProcessInfo.processInfo
    val token = process.beginActivityWithOptions(options, reason)
    return SystemActivity { process.endActivity(token) }
}
