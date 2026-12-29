package io.github.hshevin.marki

import kotlin.test.*

class DocumentWindowsTest {
    // Deliberately equal values: closing one copy must never close another.
    private data class Tab(val title: String = "Untitled")
    private class Host(var approve: (Tab) -> Boolean = { true }) {
        val changes = mutableListOf<DocumentChange<Int, Tab>>()
        val model = DocumentWindows<Int, Tab>({ approve(it) }) { changes += it }
        val a = Tab()
        val b = Tab()
        val c = Tab()
        init {
            assertTrue(model.register(1000))
            assertTrue(model.add(1000, a))
            assertTrue(model.add(1000, b))
            assertTrue(model.add(1000, c, select = false))
            assertTrue(model.register(2000))
        }
    }

    @Test fun orderAndSelectionAreScopedToTheWindowAndTheExactObject() = with(Host()) {
        assertFalse(model.register(1000))
        assertEquals(1000, model.active)
        assertSame(b, model.current)
        assertNull(model.selected(2000))
        assertNull(model.owner(Tab()))
        assertFalse(model.add(2000, b))
        assertFalse(model.add(2000, Tab(), -1))
        assertFalse(model.move(b, 1000, 3))
        assertEquals(1, model.index(b))
        assertTrue(model.move(c, 1000, 0, select = false))
        assertSame(b, model.current)
        assertSame(c, model.tabs(1000).first())
        assertTrue(model.move(c, 2000))
        assertSame(c, model.current)
        assertEquals(2000, model.owner(c))
        assertTrue(changes.last().removed.isEmpty())
        assertTrue(model.move(b, 2000, 0, false))
        assertSame(c, model.current)
        assertSame(a, model.selected(1000))
        assertTrue(model.move(a, 2000, 1))
        assertEquals(listOf(2000), model.windows)
        assertSame(a, model.current)
        assertTrue(model.remove(a))
        assertSame(c, model.current)
        assertSame(a, changes.last().removed.single())
        assertTrue(model.close(c))
        assertSame(b, model.current)
        assertTrue(model.close(b))
        assertNull(model.active)
        assertTrue(model.windows.isEmpty())
    }

    @Test fun neighborsStayLocalAndLookupStopsAtTheFirstLiveMatch() = with(Host()) {
        val start = changes.size
        assertSame(c, model.neighbor(a, -1))
        assertSame(b, model.neighbor(a, 4))
        assertSame(a, model.neighbor(b, Int.MAX_VALUE - 2))
        assertSame(b, model.neighbor(a, Int.MIN_VALUE))
        assertNull(model.neighbor(Tab(), 1))
        var visits = 0
        assertSame(b, model.findTab { ++visits == 2 })
        assertEquals(2, visits)
        assertSame(b, model.current)
        assertEquals(start, changes.size)
        assertTrue(model.move(c, 2000))
        assertNull(model.neighbor(c, 1))
        assertSame(a, model.neighbor(b, 1))
        assertNull(model.findTab { it === a && model.remove(a) })
        assertNull(model.findTab { it === a })
    }

    @Test fun vetoThrowAndReentryNeverLeaveHalfAWindow() = with(Host()) {
        val checks = mutableListOf<Tab>()
        val count = changes.size
        approve = {
            checks += it
            assertFalse(model.remove(b))
            assertFalse(model.move(c, 2000))
            assertNull(model.approveAll())
            it !== b
        }
        assertFalse(model.closeWindow(1000))
        assertEquals(2, checks.size)
        assertSame(b, checks.last())
        assertFalse(model.closeAll())
        assertEquals(count, changes.size)
        assertEquals(3, model.tabs.size)
        assertSame(b, model.current)
        approve = { error("failed save") }
        assertFailsWith<IllegalStateException> { model.close(a) }
        assertSame(a, model.tabs.first())
        approve = { true }
        assertTrue(model.closeWindow(1000))
        assertEquals(listOf(2000), model.windows)
        assertEquals(3, changes.last().removed.size)
        assertTrue(model.closeAll())
        assertTrue(model.windows.isEmpty())
    }

    @Test fun consentIsSingleUseAndNeverAppliesToANewerGroup() = with(Host()) {
        val cancelled = assertNotNull(model.approve(b))
        cancelled.cancel()
        assertFalse(cancelled.commit())
        val old = assertNotNull(model.approveWindow(1000))
        assertTrue(model.add(1000, Tab()))
        assertFalse(old.commit())
        assertEquals(4, model.tabs.size)
        val all = assertNotNull(model.approveAll())
        approve = { fail("should not ask again") }
        assertTrue(all.commit())
        assertFalse(all.commit())
        assertEquals(4, changes.last().removed.size)
        assertTrue(model.windows.isEmpty())
    }

    @Test fun nativeSplitsAndMergesTransferOnlyTheCompleteSetOfTabs() = with(Host()) {
        val first = DocumentGroup(3000, listOf(b, a), a)
        val second = DocumentGroup(4000, listOf(c), c)
        assertFalse(model.reconcile(listOf(first), 3000))
        assertFalse(model.reconcile(listOf(first, second, second), 4000))
        assertFalse(model.reconcile(listOf(first.copy(selected = Tab()), second), 4000))
        assertFalse(model.reconcile(listOf(first, second.copy(tabs = listOf(a))), 4000))
        assertFalse(model.reconcile(listOf(first, second), 1000))
        assertEquals(1000, model.active)
        assertTrue(model.reconcile(listOf(first, second), 3000))
        assertSame(a, model.current)
        assertEquals(0, model.index(b))
        assertTrue(changes.last().native)
        assertTrue(changes.last().removed.isEmpty())
        assertTrue(model.reconcile(listOf(DocumentGroup(4000, listOf(a, c, b), c)), 4000))
        assertEquals(2, model.index(b))
        assertEquals(4000, model.owner(b))
        assertSame(c, model.current)
    }

    @Test fun callbacksCanReadTheCommittedIndexAndAcknowledgeWithoutFeedback() {
        val tab = Tab()
        lateinit var model: DocumentWindows<String, Tab>
        var events = 0
        model = DocumentWindows { change ->
            events++
            assertTrue(model.notifying)
            assertTrue(model.reconcile(change.after, change.active))
            if (model.current != null) {
                assertEquals(0, model.index(tab))
                assertTrue(model.select(tab))
                assertTrue(model.move(tab, "first", 0))
                assertFalse(model.remove(tab))
                assertFalse(model.register("other"))
            }
        }
        assertTrue(model.register("first"))
        assertTrue(model.add("first", tab))
        assertEquals(2, events)
        assertFalse(model.notifying)
        assertTrue(model.removeAll())
        assertEquals(3, events)
    }

    @Test fun nativeInputAndPublishedSnapshotsCannotMutateTheModel() = with(Host()) {
        val native = mutableListOf(a, c, b)
        assertTrue(model.reconcile(listOf(DocumentGroup(5000, native, c)), 5000))
        native.clear()
        (model.tabs(5000) as? MutableList<Tab>)?.clear()
        (changes.last().after.single().tabs as? MutableList<Tab>)?.clear()
        assertEquals(3, model.tabs.size)
        assertSame(c, model.tabs[1])
        assertSame(c, model.current)
    }
}
