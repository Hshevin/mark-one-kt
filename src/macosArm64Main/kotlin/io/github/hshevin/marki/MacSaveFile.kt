@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.darwin.NSObject

/** The final URL always comes from AppKit after extension handling and overwrite confirmation. */
internal class MacSaveFile(private val options: SaveFileOptions) : NSObject() {
    private val panel = NSSavePanel.savePanel()
    private val formats = NSPopUpButton(NSMakeRect(0.0, 0.0, 260.0, 28.0), false)

    @ObjCAction fun selectFormat(sender: NSPopUpButton) {
        val index = sender.indexOfSelectedItem.toInt()
        if (index !in options.types.indices) return
        val name = panel.nameFieldStringValue
        panel.allowedFileTypes = options.types[index].extensions
        if (name.isNotEmpty()) panel.nameFieldStringValue = options.nameFor(name, index)
    }

    private fun configure() {
        options.initialDirectory?.let { panel.directoryURL = NSURL.fileURLWithPath(it, isDirectory = true) }
        panel.title = options.title
        panel.prompt = MarkIStrings.save.text
        panel.nameFieldStringValue = options.suggestedName
        panel.extensionHidden = false
        if (options.types.isNotEmpty()) {
            panel.allowsOtherFileTypes = false
            panel.allowedFileTypes = options.types[options.initialType].extensions
            if (options.types.size > 1) {
                options.types.forEach { formats.addItemWithTitle(it.name) }
                formats.selectItemAtIndex(options.initialType.toLong())
                formats.target = this
                formats.action = NSSelectorFromString("selectFormat:")
                panel.accessoryView = formats
            } else panel.message = options.types.first().name
        }
    }

    private fun finish(response: Long): SaveFileSelection? {
        val index = if (options.types.size == 1) 0 else formats.indexOfSelectedItem.toInt()
        formats.target = null
        panel.accessoryView = null
        return if (response == NSModalResponseOK) panel.URL?.path?.let { options.selection(it, index) } else null
    }

    fun show(): SaveFileSelection? {
        configure()
        return finish(panel.runModal())
    }

    fun sheet(parent: NSWindow, done: (SaveFileSelection?) -> Unit) {
        configure()
        panel.beginSheetModalForWindow(parent) { response -> done(finish(response)) }
    }
}
