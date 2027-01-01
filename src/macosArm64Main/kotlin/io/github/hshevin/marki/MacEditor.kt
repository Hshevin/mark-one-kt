@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.darwin.NSObject
import platform.darwin.NSObjectProtocol

/** Each ordinary field keeps its own Cocoa undo history. A password uses AppKit's secure field editor. */
internal class MacEditor(
    private val surface: Surface, private val token: Int, field: TextField, box: Rect,
) : NSObject(), NSTextViewDelegateProtocol, NSTextFieldDelegateProtocol {
    private val history = NSUndoManager()
    private val observers = mutableListOf<NSObjectProtocol>()
    private val secure = if (field.password) NSSecureTextField(box.native()).apply {
        stringValue = field.text
        editable = !field.readOnly
        selectable = true
        bezeled = false
        bordered = false
        drawsBackground = true
        font = NSFont.systemFontOfSize(14.0)
    } else null
    private val storage = if (secure == null) NSTextStorage() else null
    private val plain = storage?.let { inputView(box, field.multiline, it) }?.apply {
        richText = false
        editable = !field.readOnly
        selectable = true
        allowsUndo = !field.readOnly
        drawsBackground = false
        font = NSFont.systemFontOfSize(14.0)
        autoresizingMask = NSViewWidthSizable
        verticallyResizable = true
        string = field.text
    }
    val container = secure ?: NSScrollView(box.native()).also {
        it.drawsBackground = true
        it.hasVerticalScroller = field.multiline
        it.autohidesScrollers = true
        it.documentView = plain
    }
    val target: NSView get() = secure ?: checkNotNull(plain)
    // Never cache a window's shared field editor. AppKit can move it when the responder changes.
    val view get() = plain ?: secure?.currentEditor() as? NSTextView
    val element: NSAccessibilityProtocol = plain ?: checkNotNull(secure?.cell)

    init {
        element.setAccessibilityLabel(field.label)
        element.setAccessibilityIdentifier(field.id)
        secure?.delegate = this
        plain?.delegate = this
        // AppKit can replay a text edit without notifying the text view delegate.
        if (plain != null && !field.readOnly) {
            for (name in listOf(NSUndoManagerDidUndoChangeNotification, NSUndoManagerDidRedoChangeNotification)) {
                observers += NSNotificationCenter.defaultCenter.addObserverForName(name, history, null) { syncText(plain) }
            }
        }
    }

    fun place(box: Rect, style: FieldStyle) {
        container.setFrame((if (secure == null) box else secure.centered(box)).native())
        center()
        target.appearance = NSAppearance.appearanceNamed(if (style.dark) NSAppearanceNameDarkAqua else NSAppearanceNameAqua)
        val ink = style.foreground.native()
        if (secure != null) {
            secure.backgroundColor = style.background.native()
            secure.textColor = ink
        } else (container as NSScrollView).backgroundColor = style.background.native()
        view?.let {
            it.textColor = ink
            it.insertionPointColor = ink
            if (it.horizontallyResizable) it.scrollRangeToVisible(it.selectedRange)
        }
    }

    /** AppKit lays out a single line from the top. A fallback font changes the height of the line,
     * so measure the text that is there and keep its baseline steady while typing. */
    private fun center() {
        val input = plain?.takeIf { it.horizontallyResizable } ?: return
        val layout = input.layoutManager ?: return
        val text = input.textContainer ?: return
        layout.ensureLayoutForTextContainer(text)
        val used = layout.usedRectForTextContainer(text).useContents { size.height }
        val line = maxOf(used, input.font?.let(layout::defaultLineHeightForFont) ?: 0.0)
        val room = container.frame.useContents { size.height }
        val inset = maxOf(0.0, (room - line) / 2)
        val current = input.textContainerInset.useContents { height }
        if (kotlin.math.abs(current - inset) > .1) input.textContainerInset = NSMakeSize(4.0, inset)
    }

    private fun NSTextField.centered(box: Rect): Rect {
        val line = (cell?.cellSize?.useContents { height } ?: box.h).coerceIn(1.0, maxOf(1.0, box.h))
        return Rect(box.x, box.y + (box.h - line) / 2, box.w, line)
    }

    fun focus(selectAll: Boolean) {
        // A panel may have opened between requesting the field and its first frame.
        val window = container.window
        val responder = window?.firstResponder
        if (responder == null || responder == window || responder == container.superview) window?.makeFirstResponder(target)
        val input = view ?: return
        val end = input.string.length.toULong()
        input.setSelectedRange(if (selectAll) NSMakeRange(0u, end) else NSMakeRange(end, 0u))
        input.scrollRangeToVisible(input.selectedRange)
    }

    fun end(): String {
        val input = view
        input?.unmarkText()
        val final = input?.string ?: checkNotNull(secure).stringValue
        val window = container.window
        if (input != null && window?.firstResponder == input) window.makeFirstResponder(container.superview)
        element.setAccessibilityParent(null)
        plain?.breakUndoCoalescing()
        observers.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
        observers.clear()
        history.removeAllActions()
        plain?.delegate = null
        secure?.delegate = null
        secure?.stringValue = ""
        (container as? NSScrollView)?.documentView = null
        container.removeFromSuperview()
        return final
    }

    override fun undoManagerForTextView(view: NSTextView) = if (view == plain) history else null
    override fun textDidChange(notification: NSNotification) {
        if (plain == null || notification.`object` != plain) return
        center()
        syncText(plain)
    }

    override fun controlTextDidChange(obj: NSNotification) {
        if (secure != null && obj.`object` == secure) view?.let(::syncText)
    }

    private fun syncText(input: NSTextView) {
        if (!input.editable || input.hasMarkedText()) return
        if (input.horizontallyResizable) input.scrollRangeToVisible(input.selectedRange)
        surface.changed(token, input.string)
    }

    override fun textView(textView: NSTextView, shouldChangeTextInRange: CValue<NSRange>,
                          replacementString: String?): Boolean {
        if (textView != plain || !textView.horizontallyResizable || textView.hasMarkedText()) return true
        val text = replacementString ?: return true
        val line = normalizeFieldText(text, multiline = false)
        if (line == text) return true
        // Insert the same text the model will keep, so the caret and undo ranges stay valid.
        textView.insertText(line, shouldChangeTextInRange)
        return false
    }

    override fun control(control: NSControl, textView: NSTextView, doCommandBySelector: COpaquePointer?) =
        control == secure && textView(textView, doCommandBySelector)

    override fun textView(textView: NSTextView, doCommandBySelector: COpaquePointer?): Boolean {
        if (textView != view || textView.hasMarkedText()) return false
        val key = when (doCommandBySelector) {
            NSSelectorFromString("cancelOperation:") -> "escape"
            NSSelectorFromString("insertNewline:") -> "enter"
            NSSelectorFromString("insertTab:"), NSSelectorFromString("insertBacktab:") -> "tab"
            else -> return false
        }
        val event = (plain?.dispatching ?: NSApplication.sharedApplication.currentEvent)
            ?.takeIf { it.type == NSEventTypeKeyDown }?.key()
            ?: Key(key, shift = doCommandBySelector == NSSelectorFromString("insertBacktab:"))
        return surface.key(event.copy(name = key))
    }
}

// A host can send a key directly to its window. NSApp.currentEvent then lacks the modifiers
// of that key. Let AppKit and the IME interpret it normally before the delegate handles commands.
private class FieldEditor(frame: CValue<NSRect>, container: NSTextContainer) : NSTextView(frame, container) {
    var dispatching: NSEvent? = null
        private set

    override fun keyDown(event: NSEvent) {
        val previous = dispatching
        dispatching = event
        try { super.keyDown(event) } finally { dispatching = previous }
    }
}

private fun inputView(box: Rect, multiline: Boolean, storage: NSTextStorage): FieldEditor {
    val container = NSTextContainer(size = NSMakeSize(box.w, Double.MAX_VALUE))
    container.widthTracksTextView = true
    val layout = NSLayoutManager()
    storage.addLayoutManager(layout)
    layout.addTextContainer(container)
    return FieldEditor(NSMakeRect(0.0, 0.0, box.w, box.h), container).apply {
        if (!multiline) {
            // The scroll view clips the title. The text container has to lay out the entire line.
            horizontallyResizable = true
            maxSize = NSMakeSize(Double.MAX_VALUE, box.h)
            textContainerInset = NSMakeSize(4.0, 0.0)
            container.maximumNumberOfLines = 1u
            container.lineFragmentPadding = 0.0
            container.widthTracksTextView = false
            container.containerSize = maxSize
        }
    }
}
