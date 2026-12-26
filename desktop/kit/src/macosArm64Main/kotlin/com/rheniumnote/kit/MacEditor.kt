@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Rect
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.darwin.NSObject
import platform.darwin.NSObjectProtocol

/** A field keeps its own Cocoa undo history until the edit ends, including while a panel covers it. */
internal class MacEditor(
    private val surface: Surface, private val token: Int, field: TextField, box: Rect,
) : NSObject(), NSTextViewDelegateProtocol {
    private val history = NSUndoManager()
    private val observers = mutableListOf<NSObjectProtocol>()
    val view = inputView(box, field.multiline).apply {
        richText = false
        allowsUndo = true
        drawsBackground = false
        font = NSFont.systemFontOfSize(14.0)
        autoresizingMask = NSViewWidthSizable
        verticallyResizable = true
        string = field.text
        setAccessibilityLabel(field.label)
    }
    val scroll = NSScrollView(box.native()).also {
        it.drawsBackground = true
        it.hasVerticalScroller = field.multiline
        it.autohidesScrollers = true
        it.documentView = view
    }

    init {
        view.delegate = this
        // AppKit can replay a text edit without notifying the text view delegate.
        for (name in listOf(NSUndoManagerDidUndoChangeNotification, NSUndoManagerDidRedoChangeNotification)) {
            observers += NSNotificationCenter.defaultCenter.addObserverForName(name, history, null) { syncText() }
        }
    }

    fun place(box: Rect, style: FieldStyle) {
        scroll.setFrame(box.native())
        scroll.backgroundColor = style.background.native()
        view.appearance = NSAppearance.appearanceNamed(if (style.dark) NSAppearanceNameDarkAqua else NSAppearanceNameAqua)
        val ink = style.foreground.native()
        view.textColor = ink
        view.insertionPointColor = ink
        if (view.horizontallyResizable) view.scrollRangeToVisible(view.selectedRange)
    }

    fun focus(selectAll: Boolean) {
        // A panel may have opened between requesting the field and its first frame.
        val window = view.window
        val responder = window?.firstResponder
        if (responder == null || responder == window || responder == scroll.superview) window?.makeFirstResponder(view)
        val end = view.string.length.toULong()
        view.setSelectedRange(if (selectAll) NSMakeRange(0u, end) else NSMakeRange(end, 0u))
        view.scrollRangeToVisible(view.selectedRange)
    }

    fun end(): String {
        view.unmarkText()
        val final = view.string
        val window = view.window
        if (window?.firstResponder == view) window.makeFirstResponder(scroll.superview)
        view.breakUndoCoalescing()
        observers.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
        observers.clear()
        history.removeAllActions()
        view.delegate = null
        scroll.documentView = null
        scroll.removeFromSuperview()
        return final
    }

    override fun undoManagerForTextView(view: NSTextView) = if (view == this.view) history else null
    override fun textDidChange(notification: NSNotification) {
        if (notification.`object` == view) syncText()
    }

    private fun syncText() {
        if (view.hasMarkedText()) return
        if (view.horizontallyResizable) view.scrollRangeToVisible(view.selectedRange)
        surface.changed(token, view.string)
    }

    override fun textView(textView: NSTextView, shouldChangeTextInRange: CValue<NSRange>,
                          replacementString: String?): Boolean {
        if (textView != view || !textView.horizontallyResizable || textView.hasMarkedText()) return true
        val text = replacementString ?: return true
        val line = normalizeFieldText(text, multiline = false)
        if (line == text) return true
        // Insert the same text the model will keep, so the caret and undo ranges stay valid.
        textView.insertText(line, shouldChangeTextInRange)
        return false
    }

    override fun textView(textView: NSTextView, doCommandBySelector: COpaquePointer?): Boolean {
        if (textView != view || textView.hasMarkedText()) return false
        val key = when (doCommandBySelector) {
            NSSelectorFromString("cancelOperation:") -> "escape"
            NSSelectorFromString("insertNewline:") -> "enter"
            NSSelectorFromString("insertTab:"), NSSelectorFromString("insertBacktab:") -> "tab"
            else -> return false
        }
        val event = NSApplication.sharedApplication.currentEvent?.takeIf { it.type == NSEventTypeKeyDown }?.key()
            ?: Key(key, shift = doCommandBySelector == NSSelectorFromString("insertBacktab:"))
        return surface.key(event.copy(name = key))
    }
}

private fun inputView(box: Rect, multiline: Boolean) = NSTextView(NSMakeRect(0.0, 0.0, box.w, box.h)).apply {
    if (!multiline) {
        // The scroll view clips the title. The text container has to lay out the entire line.
        horizontallyResizable = true
        maxSize = NSMakeSize(Double.MAX_VALUE, box.h)
        textContainerInset = NSMakeSize(4.0, 0.0)
        textContainer?.apply {
            maximumNumberOfLines = 1u
            lineFragmentPadding = 0.0
            widthTracksTextView = false
            containerSize = maxSize
        }
    }
}
