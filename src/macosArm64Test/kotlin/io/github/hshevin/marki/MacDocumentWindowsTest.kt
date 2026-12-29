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

    @Test fun directClosesDuringAnObserverOrPreflightAreReconciledAfterTheCallback() {
        NSApplication.sharedApplication
        for (preflight in listOf(false, true)) {
            val a = Page("A")
            val b = Page("B")
            val c = Page("C")
            lateinit var windows: MacDocumentWindows<Page>
            var pending = false
            var nested = false
            lateinit var handler: Delegate
            val removed = mutableListOf<Page>()
            fun disappear() {
                if (!pending) return
                pending = false
                nested = true
                assertNotNull(windows.window(b)).close()
                assertEquals(false, handler.accepted)
                assertFalse(windows.willClose(c))
                assertNull(windows.window(b))
                assertNull(windows.window(c))
                assertFalse(windows.willClose(c))
                nested = false
            }
            windows = MacDocumentWindows(mayClose = {
                if (preflight) disappear()
                true
            }, changed = {
                assertFalse(nested)
                removed += it.removed
                if (!preflight) disappear()
            })
            fun make(page: Page) = windows.create(page, page.title, Rect(50.0, 80.0, 320.0, 220.0))
            val first = make(a)
            val second = make(b)
            handler = Delegate(windows, b)
            second.delegate = handler
            val third = make(c)
            try {
                pending = true
                if (preflight) assertFalse(windows.shouldClose(a))
                else assertTrue(windows.sync(first))
                assertFalse(pending)
                assertEquals(listOf(b, c), removed)
                assertEquals(listOf(a), windows.documents.tabs)
                assertSame(first, windows.documents.owner(a))
                assertTrue(windows.shouldClose(a))
                assertTrue(windows.willClose(a))
                assertEquals(listOf(b, c, a), removed)
                assertTrue(windows.documents.windows.isEmpty())
            } finally {
                second.delegate = null
                first.close()
                if (handler.accepted == null) second.close()
                third.close()
            }
        }
    }

    @Test fun bothNativeShellsCloseWhenTheFirstViewCannotFinishEditing() {
        NSApplication.sharedApplication
        val left = Page("left")
        val right = Page("right")
        val size = platform.Foundation.NSMakeRect(0.0, 0.0, 240.0, 170.0)
        fun shell() = NSWindow(size, NSWindowStyleMaskBorderless, NSBackingStoreBuffered, false)
            .apply { releasedWhenClosed = false }
        val first = shell()
        val second = shell()
        val retired = mutableListOf<NSWindow>()
        val released = mutableListOf<Page>()
        val failure = IllegalStateException("editor")
        val model = DocumentWindows<NSWindow, Page> { change ->
            change.dispatch(
                detach = { _, tab -> if (tab === left) throw failure },
                release = { released += it },
                retire = { it.close(); retired += it },
            )
        }
        try {
            model.register(first)
            model.add(first, left)
            model.register(second)
            model.add(second, right)
            assertSame(failure, assertFailsWith<IllegalStateException> { model.closeAll() })
            assertEquals(listOf(first, second), retired)
            assertEquals(listOf(left, right), released)
            assertTrue(model.windows.isEmpty())
        } finally {
            if (first !in retired) first.close()
            if (second !in retired) second.close()
        }
    }

    @Test fun aThrowingAddNeverLeavesAnUnreturnedWindowMounted() {
        NSApplication.sharedApplication
        val page = Page("Failure")
        val primary = IllegalStateException("add")
        val secondary = IllegalStateException("cleanup")
        lateinit var created: NSWindow
        val host = MacDocumentWindows<Page>(changed = { change ->
            if (change.added.isNotEmpty()) {
                created = change.after.single().window
                throw primary
            }
            change.dispatch(release = { throw secondary })
        })
        val error = assertFailsWith<IllegalStateException> {
            host.create(page, page.title, Rect(10.0, 10.0, 250.0, 180.0), allowsTabs = false)
        }
        assertSame(primary, error)
        assertSame(secondary, primary.suppressedExceptions.single())
        assertTrue(host.documents.windows.isEmpty())
        assertNull(host.window(page))
        assertNull(host.tab(created))
        assertFalse(created.visible)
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
