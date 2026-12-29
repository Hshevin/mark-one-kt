@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*

internal interface SystemDialogPeer : DialogPeer {
    override val dialogOwner: COpaquePointer
    override fun print(session: PrintSession) = systemPrint(session, dialogOwner)
    override fun chooseSaveDestination(options: SaveFileOptions): SaveFileSelection? = memScoped {
        val types = options.types
        val filters = if (types.isEmpty()) null else allocArray<KitSaveType>(types.size) { index ->
            val type = types[index]
            name = type.name.cstr.ptr
            pattern = type.extensions.joinToString(";") { "*.$it" }.cstr.ptr
            extension = type.extensions.first().cstr.ptr
        }
        val selected = alloc<IntVar>()
        selected.value = -1
        marki_choose_save(dialogOwner, options.title, options.suggestedName, filters, types.size, options.initialType,
            options.initialDirectory, selected.ptr, MarkIStrings.cancel.text, MarkIStrings.save.text, MarkIStrings.overwrite.text, MarkIStrings.replace.text)
            .takeString()?.let { options.selection(it, selected.value) }
    }
}

internal fun bindDialogs(parent: COpaquePointer): NativeDialogs {
    MainLoop.start()
    val dialogs = NativeDialogs(object : SystemDialogPeer {
        override val dialogOwner = parent
    })
    val ref = StableRef.create(dialogs)
    val monitor = marki_dialog_watch(parent, ref.asCPointer(), staticCFunction { owner ->
        owner!!.asStableRef<NativeDialogs>().get().parentClosed()
    })
    if (monitor == null) {
        ref.dispose()
        error("Expected a live native window on the UI thread")
    }
    dialogs.detach = {
        marki_dialog_unwatch(monitor)
        ref.dispose()
    }
    return dialogs
}
