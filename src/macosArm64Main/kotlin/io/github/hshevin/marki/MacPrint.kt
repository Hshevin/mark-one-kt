@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.mac.marki_mac_print
import kotlinx.cinterop.*

internal fun macPrint(session: PrintSession, output: String? = null): PrintResult {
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
            }, output)
        when (status) {
            1 -> PrintResult.Submitted
            0 -> PrintResult.Cancelled
            else -> PrintResult.Failed("AppKit could not complete the print operation")
        }
    } finally { owner.dispose() }
}
