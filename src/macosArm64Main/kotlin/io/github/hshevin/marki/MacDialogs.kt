@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import platform.AppKit.*
import platform.Foundation.*

internal interface MacDialogPeer : DialogPeer {
    override val dialogOwner: NSWindow
    override fun chooseSaveDestination(options: SaveFileOptions) = MacSaveFile(options).show()
    override fun showSave(options: SaveFileOptions, done: (SaveFileSelection?) -> Unit) = MacSaveFile(options).sheet(dialogOwner, done)
    override fun showPrint(session: PrintSession, done: (PrintResult) -> Unit) = macPrintSheet(dialogOwner, session, done)
}

/** Borrow an application-owned NSWindow without changing its delegate or closing it. */
fun nativeDialogs(parent: NSWindow): NativeDialogs {
    check(NSThread.isMainThread)
    val dialogs = NativeDialogs(object : MacDialogPeer { override val dialogOwner = parent })
    val center = NSNotificationCenter.defaultCenter
    val observer = center.addObserverForName(NSWindowWillCloseNotification, parent, null) { dialogs.parentClosed() }
    dialogs.detach = { center.removeObserver(observer) }
    return dialogs
}
