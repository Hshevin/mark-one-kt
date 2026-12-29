@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.toKString
import platform.AppKit.*
import platform.Foundation.NSNotification
import platform.darwin.NSObject
import platform.posix.getenv
import kotlin.test.*

class MacDocumentWindowsTest {
    private class Page(val title: String)
    private class Delegate(private val host: MacDocumentWindows<Page>, private val page: Page) :
        NSObject(), NSWindowDelegateProtocol {
        var accepted: Boolean? = null
        override fun windowShouldClose(sender: NSWindow): Boolean = host.shouldClose(page)
        override fun windowWillClose(notification: NSNotification) { accepted = host.willClose(page) }
    }

    @Test fun delegateConsumesApprovalOnceAndReportsDirectClose() {
        NSApplication.sharedApplication
        var questions = 0
        var allow = false
        val host = MacDocumentWindows<Page>(mayClose = { questions++; allow })
        val page = Page("Document")
        val window = host.create(page, page.title, Rect(150.0, 150.0, 420.0, 320.0))
        val handler = Delegate(host, page)
        window.delegate = handler
        try {
            window.performClose(null)
            assertEquals(1, questions)
            assertSame(window, host.window(page))
            allow = true
            window.performClose(null)
            assertEquals(2, questions)
            assertEquals(true, handler.accepted)
            assertFalse(host.willClose(page))
            assertNull(host.tab(window))
            assertTrue(host.documents.windows.isEmpty())
            val next = host.create(page, page.title, Rect(100.0, 100.0, 370.0, 250.0))
            next.delegate = handler
            try {
                assertTrue(host.shouldClose(page))
                host.cancelClose(page)
                next.close()
                assertEquals(false, handler.accepted)
                assertEquals(3, questions)
                assertTrue(host.documents.tabs.isEmpty())
            } finally { next.delegate = null }
        } finally {
            window.delegate = null
            host.closeApproved(page)
        }
    }

    @Test fun appKitTabOrderSelectionTearOffAndCloseInAnInactiveProcess() {
        if (getenv("MARKI_TEST_DOCUMENT_TABS")?.toKString() != "1") return
        val app = NSApplication.sharedApplication
        val background = NSApplicationActivationPolicy.NSApplicationActivationPolicyProhibited
        if (app.activationPolicy() != background) app.setActivationPolicy(background)
        assertEquals(background, app.activationPolicy())
        assertFalse(app.active)
        val events = mutableListOf<DocumentChange<NSWindow, Page>>()
        val host = MacDocumentWindows<Page>(changed = { events += it })
        val first = Page("First")
        val second = Page("Second")
        val third = Page("Third")
        val home = Page("Home")
        fun make(page: Page) = host.create(page, page.title, Rect(80.0, 80.0, 420.0, 300.0), page !== home).apply {
            animationBehavior = NSWindowAnimationBehaviorNone
            alphaValue = 0.0
            ignoresMouseEvents = true
        }
        val a = make(first)
        val b = make(second)
        val c = make(third)
        make(home)
        val docs = host.documents
        try {
            assertTrue(host.show(first, activate = false))
            assertTrue(host.show(second, first, activate = false))
            assertTrue(host.show(third, second, after = false, activate = false))
            assertFalse(host.show(home, second, activate = false))
            assertTrue(host.sync(c))
            assertEquals(listOf(first, third, second), docs.tabs(a))
            assertSame(third, docs.current)
            assertEquals(2, docs.windows.size)
            assertEquals(listOf(a, c, b), a.tabbedWindows)
            val group = assertNotNull(a.tabGroup)
            group.selectedWindow = b
            assertTrue(host.sync(null))
            assertSame(second, docs.selected(a))
            group.removeWindow(b)
            assertTrue(host.sync(b))
            assertEquals(3, docs.windows.size)
            assertSame(second, docs.selected(b))
            assertTrue(host.show(second, third, activate = false))
            assertTrue(host.sync(b))
            assertSame(a, docs.active)
            assertTrue(host.closeApproved(first))
            assertNull(host.window(first))
            assertEquals(listOf(third, second), docs.tabs(c))
            assertSame(first, events.last().removed.single())
            assertFalse(app.active)
        } finally {
            for (page in listOf(first, second, third, home)) host.closeApproved(page)
        }
        assertTrue(docs.windows.isEmpty())
        assertEquals(4, events.sumOf { it.removed.size })
    }
}
