package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class ContextMenuTest {
    private class Host : SurfacePeer, SurfaceContent, AutoCloseable {
        val surface = Surface(this, this)
        val ui = UiState(surface, "primary", animate = false)
        val secondary = UiState(surface, "other", animate = false)
        val outer = Rect(17.5, 23.75, 410.0, 300.0)
        val bounds = Rect(34.0, 250.0, 186.0, 46.0)
        var limit = Rect(-10.0, -18.0, 399.0, 308.0)
        val point = Pt(68.25, 60.5)
        val anchor = Rect(point.x, point.y, 0.0, 0.0)
        val theme = Theme(false)
        var scope = "workspace A"
        var mounted = true
        var choices = 0
        var underlying = 0
        var didEnd: () -> Unit = {}
        val field = TextField("search", "Search", onEnd = { didEnd() })
        var view: Ui.() -> Unit = { textField(field) }
        val entries = mutableListOf(MenuEntry("action", "Act") { choices++ })

        init {
            surface.enableSemantics()
            surface.refreshForInput = ::draw
        }
        override fun context(at: Pt, hit: Hit?): Boolean =
            ui.showMenu("options", "Options", Rect(at.x, at.y, 0.0, 0.0), entries)
        override var composing = false
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? = null
        override fun copy(text: String) = false
        fun show(target: UiState = ui, box: Rect = anchor) = target.showMenu("options", "Options", box, entries)
        fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }

        fun draw() = surface.frame(1.25) { hits, over, down ->
            val scene = Scene(MeasuredCanvas(), theme.palette.colors(), 1.25, hits, over, down)
            surface.describe(scene, outer) {
                scene.inside(outer) {
                    scene.item("base", Rect(0.0, 0.0, outer.w, outer.h), "Background") { underlying++ }
                    scene.scope(scope) {
                        if (mounted) ui.paintOverlay(scene, bounds, limit, theme, body = view)
                    }
                    secondary.paintOverlay(scene, Rect(295.0, 0.0, 96.0, 44.0), limit, theme) {
                        button("behind", "More") { underlying++ }
                    }
                }
            }
        }

        override fun close() = surface.close()
    }

    @Test fun contextPointUsesTheSurfaceOriginAndTheActualViewportAndSnapshotsEntries() = Host().use { h ->
        assertFalse(h.show())
        h.draw()
        assertTrue(h.surface.context(h.point))
        assertTrue(h.ui.menuOpen)
        assertFalse(h.show(h.secondary))
        val expected = MenuSession(h.entries.toList()).frame(h.anchor,
            h.outer.intersection(h.limit.translate(h.outer.x, h.outer.y))!!)
        h.entries.clear()
        h.draw()
        assertEquals(expected, h.node("options.menu").info.at)
        assertFalse(h.surface.semantics.nodes.any { it.info.id == "behind" || it.info.id == "base" })
        assertEquals("Act", h.node("action").info.name)
        assertTrue(h.surface.perform(h.node("action").serial, Act.PRESS))
        assertEquals(1, h.choices)
        assertFalse(h.ui.menuOpen)
        assertEquals(0, h.underlying)
    }

    @Test fun earlyEscapeShortcutBlurOutsideClickAndReaderDismissNeverSelect() = Host().use { h ->
        val host = h.surface
        h.draw()
        assertTrue(h.show())
        assertTrue(host.key(Key("escape")))
        assertFalse(h.ui.menuOpen)
        h.draw()
        assertTrue(h.show(box = Rect(385.0, 292.0, 160.0, 60.0)))
        h.draw()
        val menu = h.node("options.menu")
        assertTrue(h.outer.intersection(menu.info.at) == menu.info.at)
        assertTrue(host.perform(menu.serial, Act.DISMISS))
        h.draw()
        assertTrue(h.show())
        h.draw()
        assertFalse(host.perform(menu.serial, Act.DISMISS))
        assertFalse(host.key(Key("s", command = true)))
        assertFalse(h.ui.menuOpen)
        h.draw()
        assertTrue(h.show())
        h.ui.blur()
        assertFalse(h.ui.menuOpen)
        h.draw()
        assertTrue(h.show())
        h.draw()
        val outside = Pt(h.outer.left + 2.0, h.outer.top + 3.0)
        host.press(outside)
        host.release(outside)
        assertFalse(h.ui.menuOpen)
        assertEquals(0, h.choices + h.underlying)
    }

    @Test fun changingScopeClippingOrUnmountingRetiresTheMenuAndItsActions() = Host().use { h ->
        h.draw()
        assertTrue(h.show())
        h.draw()
        val stale = h.node("action").serial
        h.scope = "workspace B"
        h.surface.invalidate()
        assertFalse(h.surface.perform(stale, Act.PRESS))
        assertFalse(h.ui.menuOpen)
        assertTrue(h.show())
        h.limit = h.bounds
        h.draw()
        assertFalse(h.ui.menuOpen)
        assertFalse(h.show())
        h.limit = Rect(0.0, 0.0, 400.0, 280.0)
        h.draw()
        assertTrue(h.show())
        h.mounted = false
        h.draw()
        assertFalse(h.ui.menuOpen)
        assertFalse(h.show())
        assertEquals(0, h.choices)
    }

    @Test fun cannotReenterDuringAnEditOrOpenOnItsReplacement() = Host().use { h ->
        h.draw()
        h.surface.focus(h.field)
        h.draw()
        assertSame(h.field, h.surface.editing)
        h.composing = true
        assertFalse(h.show())
        assertSame(h.field, h.surface.editing)
        h.composing = false
        var ended = 0
        h.didEnd = {
            ended++
            assertFalse(h.show())
            h.ui.clear()
            h.draw()
        }
        assertFalse(h.show())
        assertEquals(1, ended)
        assertFalse(h.ui.menuOpen)
        assertTrue(h.show())
        h.close()
        assertFalse(h.show())
    }

    @Test fun blockedHostsAndInvalidTargetsNeverAcquireTheMenuLayer() = Host().use { h ->
        h.view = { assertFalse(h.show()) }
        h.draw()
        h.draw()
        assertFalse(h.show(box = h.anchor.copy(x = Double.NaN)))
        assertFalse(h.show(box = h.anchor.copy(w = -1.0)))
        assertFalse(h.ui.showMenu("a", "A", h.anchor, emptyList()))
        assertFailsWith<IllegalArgumentException> { h.ui.showMenu("a", "A", h.anchor, h.entries + h.entries) }
        h.surface.press(h.point)
        assertFalse(h.show())
        h.surface.cancelPointer()
        h.surface.overlay(Controls {})
        assertFalse(h.show())
        h.surface.overlay(null)
        h.draw()
        assertTrue(h.show())
        assertFalse(h.show())
        assertFalse(h.show(h.secondary))
    }

    @Test fun commandsReachOnlyTheOpeningRegionEvenBeforeItsFirstPaint() = Host().use { h ->
        h.draw()
        h.entries.add(0, MenuEntry("disabled", "Disabled", enabled = false) { fail("disabled") })
        repeat(28) { h.entries += MenuEntry("more$it", "More $it") {} }
        assertTrue(h.show())
        h.surface.wheel(h.point, 0.0, 96.0)
        h.draw()
        assertEquals(96.0, h.node("options.menu-scroll").info.range?.current)
        assertTrue(h.surface.key(Key("home")))
        assertTrue(h.surface.key(Key("enter")))
        assertEquals(1, h.choices)
        assertFalse(h.ui.menuOpen)
    }

    @Test fun choosingCanReplaceItsOwnMenuWithoutReusingAnOldHitOrReaderAction() {
        for (trigger in listOf("pointer", "key", "reader")) Host().use { h ->
            val surface = h.surface
            var first = 0
            var accepted = false
            h.entries[0] = MenuEntry("action", "More") {
                first++
                assertFalse(h.ui.menuOpen)
                assertFalse(h.show(h.secondary))
                val second = listOf(MenuEntry("action", "Move") { h.choices++ })
                accepted = h.ui.showMenu("options", "Position", h.anchor, second)
                assertFalse(h.show())
            }
            h.draw()
            assertTrue(h.show())
            h.draw()
            val row = h.node("action")
            val menu = h.node("options.menu")
            val at = row.info.at.center
            when (trigger) {
                "pointer" -> { surface.press(at); surface.release(at) }
                "key" -> { assertTrue(surface.key(Key("home"))); assertTrue(surface.key(Key("enter"))) }
                else -> assertTrue(surface.perform(row.serial, Act.PRESS))
            }
            assertEquals(1, first)
            assertTrue(accepted, trigger)
            assertTrue(h.ui.menuOpen)
            // Same location, parent ID, item ID and role. The old down and the old
            // reader serial must not transfer to the new menu at this position.
            surface.press(at)
            surface.release(at)
            h.draw()
            assertFalse(surface.perform(menu.serial, Act.DISMISS))
            assertFalse(surface.perform(row.serial, Act.PRESS))
            assertEquals("Position", h.node("options.menu").info.name)
            assertEquals("Move", h.node("action").info.name)
            assertEquals(0, h.choices + h.underlying)
            assertTrue(surface.perform(h.node("action").serial, Act.PRESS))
            assertEquals(1, h.choices)
            assertFalse(h.ui.menuOpen)
        }
    }

    @Test fun replacementTakesEscapeBeforeAnotherDisplayEvenWithoutASynchronousHost() = Host().use { h ->
        h.entries[0] = MenuEntry("more", "More") {
            assertTrue(h.ui.showMenu("next", "Next", h.anchor, listOf(MenuEntry("move", "Move") { h.choices++ })))
        }
        h.draw()
        assertTrue(h.show())
        h.draw()
        h.surface.refreshForInput = null
        val at = h.node("more").info.at.center
        h.surface.press(at)
        h.surface.release(at)
        assertTrue(h.ui.menuOpen)
        assertTrue(h.surface.key(Key("escape")))
        assertFalse(h.ui.menuOpen)
        h.draw()
        assertFalse(h.surface.semantics.nodes.any { it.info.role == Role.MENU })
        assertEquals(0, h.choices + h.underlying)
    }

    @Test fun onlyAnUninterruptedCommandMayContinueOnTheOriginalMount() {
        val interruptions = listOf<Host.() -> Unit>(
            { ui.blur() }, { surface.blur() }, { assertTrue(surface.key(Key("escape"))) },
            { surface.overlay(Controls {}) }, { composing = true },
            { scope = "workspace B"; surface.invalidate() },
            { ui.clear(); draw() }, { mounted = false; draw(); mounted = true; draw() },
            { limit = bounds; draw() }, { surface.close() },
        )
        for ((index, interrupt) in interruptions.withIndex()) Host().use { h ->
            var accepted: Boolean? = null
            h.entries[0] = MenuEntry("more", "More") {
                h.interrupt()
                accepted = h.show()
            }
            h.draw()
            assertTrue(h.show())
            h.draw()
            val at = h.node("more").info.at.center
            h.surface.press(at)
            h.surface.release(at)
            assertEquals(false, accepted, "interruption $index")
            assertFalse(h.ui.menuOpen)
            assertEquals(0, h.underlying)
        }
    }

    @Test fun aReplacementCannotOutliveItsScopeOrGiveAnotherCommandTheOldPermission() {
        for (change in listOf("scope", "blur", "unmount", "clip", "escape")) Host().use { h ->
            h.entries[0] = MenuEntry("more", "More") {
                assertTrue(h.ui.showMenu("next", "Next", h.anchor,
                    listOf(MenuEntry("move", "Move") { h.choices++ })))
                if (change == "escape") {
                    assertTrue(h.surface.key(Key("escape")))
                    assertFalse(h.show())
                }
            }
            h.draw()
            assertTrue(h.show())
            h.draw()
            assertTrue(h.surface.perform(h.node("more").serial, Act.PRESS))
            when (change) {
                "scope" -> h.scope = "workspace B"
                "blur" -> h.surface.blur()
                "unmount" -> h.mounted = false
                "clip" -> h.limit = h.bounds
            }
            h.draw()
            assertFalse(h.ui.menuOpen, change)
            assertFalse(h.surface.semantics.nodes.any { it.info.role == Role.MENU })
            assertEquals(0, h.choices + h.underlying)
        }
    }

    @Test fun thePermissionEndsWhenChooseReturnsOrThrows() {
        for (throws in listOf(false, true)) Host().use { h ->
            h.entries[0] = MenuEntry("more", "More") { if (throws) error("command failed") }
            h.draw()
            assertTrue(h.show())
            h.draw()
            val row = h.node("more")
            fun choose() = h.surface.perform(row.serial, Act.PRESS)
            if (throws) assertFailsWith<IllegalStateException> { choose() } else assertTrue(choose())
            assertFalse(h.ui.menuOpen)
            assertFalse(h.show())
            h.draw()
            assertTrue(h.show())
            assertFalse(h.show())
        }
    }

    @Test fun aSynchronousLayoutInChooseNeverPublishesTheBackgroundAsAnInputTarget() = Host().use { h ->
        h.entries[0] = MenuEntry("more", "More") {
            h.draw()
            assertFalse(h.surface.semantics.nodes.any { it.info.id == "base" || it.info.id == "behind" })
            h.surface.press(h.point)
            h.surface.release(h.point)
            assertEquals(0, h.underlying)
            assertTrue(h.show())
        }
        h.draw()
        assertTrue(h.show())
        h.draw()
        val at = h.node("more").info.at.center
        h.surface.press(at)
        h.surface.release(at)
        assertTrue(h.ui.menuOpen)
        h.draw()
        assertTrue(h.surface.key(Key("escape")))
        assertFalse(h.ui.menuOpen)
        assertEquals(0, h.underlying)
    }
}
