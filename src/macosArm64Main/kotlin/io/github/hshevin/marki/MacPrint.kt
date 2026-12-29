@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.mac.marki_mac_print
import io.github.hshevin.marki.mac.marki_mac_print_sheet
import kotlinx.cinterop.*
import platform.AppKit.NSWindow

private class Panel(val job: PrintSession, val done: (PrintResult) -> Unit)

internal fun macPrintSheet(parent: NSWindow, session: PrintSession, done: (PrintResult) -> Unit) {
    val ref = StableRef.create(Panel(session, done))
    val doc = session.document
    marki_mac_print_sheet(parent, doc.paper?.width ?: 0.0, doc.paper?.height ?: 0.0,
        when (doc.landscape) { true -> 1; false -> 0; null -> -1 }, ref.asCPointer(),
        staticCFunction { owner, settings, accepted ->
            val token = owner!!.asStableRef<Panel>()
            val panel = token.get()
            token.dispose()
            panel.done(when (accepted) {
                1 -> panel.job.run { macPrint(panel.job, settings = settings) }
                0 -> PrintResult.Cancelled
                else -> PrintResult.Failed("Cannot present the print panel")
            })
        })
}

internal fun macPrint(session: PrintSession, output: String? = null, settings: COpaquePointer? = null): PrintResult {
    val owner = StableRef.create(session)
    val doc = session.document
    return try {
        val status = marki_mac_print(owner.asCPointer(), doc.title, doc.paper?.width ?: 0.0,
            doc.paper?.height ?: 0.0, when (doc.landscape) { true -> 1; false -> 0; null -> -1 },
            staticCFunction { data, width, height, x, y, w, h ->
                data!!.asStableRef<PrintSession>().get().paginate(width, height, Rect(x, y, w, h))
            }, staticCFunction { data, context, number ->
                val job = data!!.asStableRef<PrintSession>().get()
                job.guarded(0) { if (job.draw(number, MacCanvas(context!!.reinterpret()))) 1 else 0 }
            }, output, settings)
        when (status) {
            1 -> PrintResult.Submitted
            0 -> PrintResult.Cancelled
            else -> PrintResult.Failed("AppKit could not complete the print operation")
        }
    } finally { owner.dispose() }
}
