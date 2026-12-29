package io.github.hshevin.marki

import kotlin.test.*

class DocumentDispatchTest {
    private data class Page(val id: String = "same")

    @Test fun aThrowingDetachStillReleasesAllPagesAndBothShellsBeforeReporting() {
        val first = Page()
        val second = Page()
        val slots = mutableListOf(first, second)
        val shells = mutableSetOf("one", "two")
        val attempts = mutableListOf<String>()
        val failure = IllegalStateException("end edit")
        val later = IllegalArgumentException("release first")
        lateinit var documents: DocumentWindows<String, Page>
        lateinit var event: DocumentChange<String, Page>
        documents = DocumentWindows { change ->
            if (change.removed.isEmpty()) return@DocumentWindows
            event = change
            assertTrue(documents.notifying)
            assertTrue(documents.windows.isEmpty())
            change.dispatch(
                deselect = { window, _, next ->
                    assertNull(next)
                    attempts += "leave $window"
                    assertFailsWith<IllegalStateException> { change.dispatch() }
                    assertFalse(documents.register("nested"))
                },
                detach = { window, _ ->
                    attempts += "detach $window"
                    if (window == "one") {
                        (change.removed as? MutableList<*>)?.clear()
                        throw failure
                    }
                },
                release = { page ->
                    val index = slots.indexOfFirst { it === page }
                    assertTrue(index >= 0)
                    slots.removeAt(index)
                    if (page === first) {
                        attempts += "release first"
                        throw later
                    }
                    attempts += "release second"
                },
                retire = { window ->
                    attempts += "close $window"
                    assertTrue(shells.remove(window))
                },
            )
        }
        documents.register("one")
        documents.register("two")
        documents.add("one", first)
        documents.add("two", second)
        val ticket = assertNotNull(documents.approveAll())
        val thrown = assertFailsWith<IllegalStateException> { ticket.commit() }
        assertSame(failure, thrown)
        assertSame(later, thrown.suppressedExceptions.single())
        assertEquals(listOf("leave one", "leave two", "detach one", "detach two",
            "release first", "release second", "close one", "close two"), attempts)
        assertTrue(slots.isEmpty() && shells.isEmpty())
        assertFalse(ticket.commit())
        assertFailsWith<IllegalStateException> { event.dispatch() }
        assertFalse(documents.notifying)
        assertTrue(documents.register("next"))
    }

    @Test fun moveDetachesBeforeAttachingAndDoesNotDisposeEqualOrReorderedTabs() {
        val a = Page()
        val b = Page()
        val calls = mutableListOf<String>()
        val model = DocumentWindows<Int, Page> { change ->
            fun name(page: Page) = if (page === a) "a" else "b"
            change.dispatch(
                deselect = { win, tab, _ -> calls += "hide/$win/${name(tab)}" },
                detach = { win, tab -> calls += "detach/$win/${name(tab)}" },
                attach = { win, tab, index -> calls += "attach/$win/${name(tab)}/$index" },
                release = { calls += "dispose/${name(it)}" },
                tabsChanged = { win, tabs -> calls += "tabs/$win/${tabs.joinToString("", transform = ::name)}" },
                select = { win, tab -> calls += "show/$win/${name(tab)}" },
                retire = { win -> calls += "close/$win" },
            )
        }
        assertTrue(model.register(1))
        assertTrue(model.register(2))
        assertTrue(model.add(1, a))
        assertTrue(model.add(1, b))
        calls.clear()
        assertTrue(model.move(b, 1, 0))
        assertEquals(listOf("tabs/1/ba"), calls)
        calls.clear()
        assertTrue(model.move(b, 2))
        assertEquals(listOf("hide/1/b", "detach/1/b", "attach/2/b/0", "tabs/1/a", "tabs/2/b",
            "show/1/a", "show/2/b"), calls)
        calls.clear()
        assertTrue(model.move(a, 2, 0, select = false))
        assertEquals(listOf("hide/1/a", "detach/1/a", "attach/2/a/0", "tabs/2/ab", "close/1"), calls)
        calls.clear()
        assertTrue(model.reconcile(listOf(DocumentGroup(3, listOf(b, a), a)), 3))
        assertEquals(listOf("hide/2/b", "tabs/3/ba", "show/3/a"), calls)
        calls.clear()
        assertTrue(model.close(b))
        assertEquals(listOf("detach/3/b", "dispose/b", "tabs/3/a"), calls)
        assertSame(a, model.current)
    }

    @Test fun preflightVetoAndLegacySnapshotNeverReplayRetiredActions() {
        var saved: DocumentChange<Int, Page>? = null
        var allow = false
        var calls = 0
        val page = Page()
        val model = DocumentWindows<Int, Page>({ allow }) {
            saved = it
            calls++
            if (it.removed.isNotEmpty()) error("legacy observer")
        }
        model.register(1)
        model.add(1, page)
        assertFailsWith<IllegalStateException> { saved!!.dispatch() }
        assertFalse(model.closeAll())
        assertEquals(2, calls)
        assertSame(page, model.current)
        allow = true
        assertEquals("legacy observer", assertFailsWith<IllegalStateException> { model.closeAll() }.message)
        assertEquals(3, calls)
        assertTrue(model.tabs.isEmpty())
        assertFalse(model.close(page))
        assertEquals(3, calls)
        assertFailsWith<IllegalStateException> { saved!!.dispatch() }
    }

    @Test fun pendingNativeReconciliationPreservesBothErrorsWithoutNestingCallbacks() {
        for (approve in listOf(true, false)) {
            val error = IllegalStateException("application")
            val pending = IllegalStateException("deferred close")
            lateinit var model: DocumentWindows<Int, Page>
            var trigger = false
            val a = Page()
            val b = Page()
            fun directClose() {
                trigger = false
                model.reconcileWhenIdle { model.remove(b) }
                throw error
            }
            model = DocumentWindows({
                if (approve && trigger) directClose()
                true
            }) {
                if (!approve && trigger) directClose()
                if (it.removed.any { item -> item === b }) throw pending
            }
            model.register(1)
            model.add(1, a)
            model.add(1, b)
            trigger = true
            val failure = assertFailsWith<IllegalStateException> {
                if (approve) model.close(a) else model.select(a)
            }
            assertSame(error, failure)
            assertSame(pending, error.suppressedExceptions.single())
            assertFalse(model.busy)
            assertSame(a, model.current)
            assertNull(model.owner(b))
        }
    }
}
