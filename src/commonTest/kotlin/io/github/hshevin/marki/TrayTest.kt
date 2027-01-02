package io.github.hshevin.marki

import kotlin.test.*

class TrayTest {
    private class Host : TrayHost {
        var updates = 0
        var closes = 0
        var track: (TraySession) -> Unit = {}
        override fun checkThread() {}
        override fun applyContent(tray: Tray, old: TrayContent?, content: TrayContent) { updates++ }
        override fun showMenu(session: TraySession, entries: List<TrayEntry>) = track(session)
        override fun cancelMenu() {}
        override fun close() { closes++ }
    }

    private val icon = TrayIcon { error("Unexpected drawing") }

    @Test fun opensFreshMenuAndDispatchesOnlyOnce() {
        val host = Host()
        var opens = 0
        var clicks = 0
        val chosen = mutableListOf<Int>()
        val disabled = MenuEntry("disabled", "Disabled", enabled = false) { fail() }
        val child = MenuEntry("child", "Child") { fail() }
        val content = TrayContent(icon, "Transfer") {
            val n = ++opens
            listOf(TrayEntry.Action(disabled), TrayEntry.Submenu("Group", listOf(TrayEntry.Action(child)), false),
                TrayEntry.Action(MenuEntry("same", "Item") { chosen.add(n) }))
        }
        Tray(content, host).use { tray ->
            var stale: TraySession? = null
            host.track = { session ->
                stale?.let { tray.choose(it, it.actions.single()) }
                tray.choose(session, disabled)
                tray.choose(session, child)
                tray.choose(session, MenuEntry("same", "Item") { fail() })
                repeat(2) { tray.choose(session, session.actions.single()) }
                stale = session
            }
            tray.update(content.copy())
            assertEquals(1, host.updates)
            tray.click(false)
            tray.click(true)
            tray.update(content.copy(onClick = { clicks++ }))
            tray.click(false)
            tray.click(true)
            assertEquals(1, clicks)
            assertEquals(listOf(1, 2, 3), chosen)
        }
    }

    @Test fun replacementAndCloseRevokeTrackingActions() {
        val host = Host()
        val content = TrayContent(icon, "Transfer") { listOf(TrayEntry.Action(MenuEntry("old", "Old") { fail() })) }
        val tray = Tray(content, host)
        host.track = {
            tray.update(content.copy(menu = null))
            tray.choose(it, it.actions.single())
        }
        tray.click(false)
        tray.update(content)
        host.track = {
            tray.close()
            tray.choose(it, it.actions.single())
        }
        tray.click(false)
        tray.close()
        tray.update(content)
        tray.click(true)
        assertEquals(3, host.updates)
        assertEquals(1, host.closes)
        assertFalse(tray.isActive)
    }

    @Test fun unavailableDoesNoWork() {
        val content = TrayContent(icon, "Transfer", onClick = { fail() }) { fail() }
        fun verify(tray: Tray) = tray.use {
            assertFalse(it.isActive)
            it.update(content.copy(title = "Idle"))
            it.click(false)
            it.click(true)
        }
        verify(Tray(content, null))
        if (!Tray.isAvailable) verify(Tray(content))
    }
}
