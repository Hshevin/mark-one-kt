@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import platform.AppKit.*
import platform.Foundation.NSMakeRect

/**
 * AppKit owns native tab dragging and grouping. Each document keeps its own NSWindow.
 * Query [documents] for ordering and selection. Give native events to this adapter,
 * leaving the application delegate, window delegates and run loop in place.
 */
class MacDocumentWindows<T : Any>(
    mayClose: (T) -> Boolean = { true },
    changed: (DocumentChange<NSWindow, T>) -> Unit = {},
) {
    private class Entry<T : Any>(val tab: T, val window: NSWindow, val allowsTabs: Boolean) {
        var approved = false
        var closing = false
    }
    private val entries = mutableListOf<Entry<T>>()
    private val closed = mutableListOf<T>()
    private fun entry(tab: T) = entries.firstOrNull { it.tab === tab }
    private fun find(window: NSWindow) = entries.firstOrNull { it.window == window }
    val documents = DocumentWindows<NSWindow, T>(mayClose, changed)
    fun window(tab: T): NSWindow? = entry(tab)?.window
    fun tab(window: NSWindow): T? = find(window)?.tab

    /** [frame] is an AppKit content rectangle in screen points, with a bottom-left origin. */
    fun create(tab: T, title: String, frame: Rect, allowsTabs: Boolean = true): NSWindow {
        require(frame.x.isFinite() && frame.y.isFinite() && frame.w.isFinite() && frame.h.isFinite() &&
            frame.w > 0.0 && frame.h > 0.0)
        check(entry(tab) == null && !documents.busy)
        val native = NSWindow(NSMakeRect(frame.x, frame.y, frame.w, frame.h),
            NSWindowStyleMaskTitled or NSWindowStyleMaskClosable or NSWindowStyleMaskResizable or
                NSWindowStyleMaskMiniaturizable, NSBackingStoreBuffered, false)
        native.title = title
        native.releasedWhenClosed = false
        try {
            check(register(tab, native, allowsTabs)) { "Unable to register a document window" }
            return native
        } catch (failure: Throwable) {
            // No caller received this freshly created window. Unregister the exact
            // instance even if the add notification already committed its model.
            val cleanup = DocumentCleanup(failure)
            if (window(tab) === native) cleanup.attempt { willClose(tab) }
            cleanup.attempt { native.close() }
            cleanup.finish()
            throw failure
        }
    }

    /** Register an existing window. Windows such as a launcher can opt out of tabbing. */
    fun register(tab: T, window: NSWindow, allowsTabs: Boolean = true): Boolean {
        if (documents.busy || entry(tab) != null || find(window) != null) return false
        val item = Entry(tab, window, allowsTabs)
        val previous = window.tabbingMode
        window.tabbingMode = if (allowsTabs) NSWindowTabbingMode.NSWindowTabbingModePreferred
            else NSWindowTabbingMode.NSWindowTabbingModeDisallowed
        entries += item
        try {
            return snapshot(NSApplication.sharedApplication.keyWindow, added = tab)
        } finally {
            if (documents.owner(tab) == null) {
                entries.remove(item)
                window.tabbingMode = previous
            }
        }
    }

    fun show(tab: T, beside: T? = null, after: Boolean = true, activate: Boolean = true): Boolean {
        val item = entry(tab) ?: return false
        if (item.closing || documents.busy) return false
        val window = item.window
        if (beside != null) {
            val neighbor = entry(beside) ?: return false
            if (neighbor === item || neighbor.closing || !neighbor.allowsTabs || !item.allowsTabs) return false
            neighbor.window.addTabbedWindow(window, if (after) NSWindowAbove else NSWindowBelow)
        }
        if (activate) window.makeKeyAndOrderFront(null) else window.orderFront(null)
        return entry(tab) === item && sync(if (activate) window else NSApplication.sharedApplication.keyWindow)
    }

    /** Call on key-window, tab selection and group changes, also after a native tear-off or merge. */
    fun sync(active: NSWindow? = NSApplication.sharedApplication.keyWindow): Boolean = snapshot(active)

    private fun snapshot(active: NSWindow?, added: T? = null, removed: List<T> = emptyList()): Boolean {
        val groups = mutableListOf<DocumentGroup<NSWindow, T>>()
        val pending = entries.toMutableList()
        var key: NSWindow? = null
        while (pending.isNotEmpty()) {
            val head = pending.first()
            val native = if (head.allowsTabs) head.window.tabbedWindows?.filterIsInstance<NSWindow>().orEmpty()
                else emptyList()
            val members = if (head.window in native) native.mapNotNull { window ->
                pending.firstOrNull { it.window == window && it.allowsTabs }
            } else listOf(head)
            if (members.isEmpty()) return false
            pending.removeAll(members)
            val representative = members.first().window
            val selected = head.window.tabGroup?.selectedWindow
            val focused = members.firstOrNull { it.window == active }
            val choice = focused ?: members.firstOrNull { it.window == selected } ?: members.first()
            groups += DocumentGroup(representative, members.map { it.tab }, choice.tab)
            if (focused != null) key = representative
        }
        return documents.nativeChange(groups, key, added, removed)
    }

    /** Forward windowShouldClose. Consent is local to this exact window registration. */
    fun shouldClose(tab: T): Boolean {
        val item = entry(tab) ?: return false
        if (item.approved) return true
        val permit = documents.approve(tab) ?: return false
        permit.cancel() // AppKit commits in windowWillClose, possibly after selecting another tab.
        if (entry(tab) !== item) return false
        item.approved = true
        return true
    }

    fun cancelClose(tab: T) { entry(tab)?.approved = false }

    /** Forward windowWillClose. False means a direct native close bypassed approval, or
     * this registration has already ended. The application decides how to save its data. */
    fun willClose(tab: T): Boolean {
        val item = entry(tab) ?: return false
        val approved = item.approved
        item.approved = false
        entries.remove(item)
        closed += tab
        documents.reconcileWhenIdle {
            val removed = closed.filter { documents.owner(it) != null }
            closed.clear()
            if (!snapshot(NSApplication.sharedApplication.keyWindow, removed = removed)) {
                // A native group can still be changing. Retire only confirmed closes.
                val cleanup = DocumentCleanup()
                for (page in removed) cleanup.attempt { documents.remove(page) }
                cleanup.finish()
            }
        }
        return approved
    }

    fun close(tab: T): Boolean = shouldClose(tab) && closeApproved(tab)

    /** The caller has already obtained consent. Never call performClose recursively here. */
    fun closeApproved(tab: T): Boolean {
        val item = entry(tab) ?: return false
        if (item.closing || documents.busy) return false
        item.approved = true
        item.closing = true
        item.window.close()
        if (entry(tab) === item) willClose(tab)
        return true
    }
}
