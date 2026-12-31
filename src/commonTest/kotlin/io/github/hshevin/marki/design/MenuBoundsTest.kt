package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class MenuBoundsTest {
    @Test fun preflightMatchesTheLiveMenuBeforeAndAfterEdgeClipping() = ReaderHost().use { host ->
        val ui = host.ui
        host.body = { button("open", "Open") {} }
        host.paint()
        assertNull(ui.menuBounds(host.area))
        val entries = List(70) { MenuEntry("item-$it", "Item $it") {} }
        val anchor = Rect(host.area.right - 4, host.area.bottom - 3, 40.0, 32.0)
        assertTrue(ui.showMenu("m", "Menu", anchor, entries))
        assertNull(ui.menuBounds(host.area.copy(w = 28.0)))
        val box = assertNotNull(ui.menuBounds(host.area))
        host.paint()
        assertEquals(box, host.node("m.menu").info.at)
        host.surface.wheel(box.center, 0.0, 82.0)
        host.paint()
        val offset = host.node("m.menu-scroll").info.range!!.current
        assertEquals(box, ui.menuBounds(host.area))
        host.paint()
        assertTrue(offset > 0)
        assertEquals(offset, host.node("m.menu-scroll").info.range!!.current)
        assertFalse(host.surface.key(Key("s", command = true)))
        assertNull(ui.menuBounds(host.area))
    }
}
