@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*

private fun COpaquePointer?.job() = checkNotNull(this).asStableRef<PrintSession>().get()

/** The export branch is only used by isolated native tests. It never falls back to a printer. */
internal fun systemPrint(session: PrintSession, parent: COpaquePointer?, output: String? = null): PrintResult = memScoped {
    require(parent != null || !output.isNullOrBlank())
    val document = session.document
    val owner = StableRef.create(session)
    val error = alloc<CPointerVar<ByteVar>>()
    error.value = null
    try {
        val status = marki_print(parent, owner.asCPointer(), document.title, document.paper?.ordinal ?: -1,
            when (document.landscape) { true -> 1; false -> 0; null -> -1 },
            staticCFunction { data, width, height, x, y, w, h ->
                data.job().paginate(width, height, Rect(x, y, w, h))
            }, staticCFunction { data, context, number ->
                val job = data.job()
                job.guarded(0) { if (job.drawNative(number, checkNotNull(context))) 1 else 0 }
            }, staticCFunction { data -> data.job().guarded(0) { 1 } },
            MarkIStrings.printing.text, MarkIStrings.cancel.text, output, error.ptr)
        when (status) {
            1 -> PrintResult.Submitted
            0 -> PrintResult.Cancelled
            else -> PrintResult.Failed(error.value?.toKString() ?: "System printing failed")
        }
    } finally {
        error.value?.let { marki_dispose(it) }
        owner.dispose()
    }
}
