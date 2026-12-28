@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import consumer.gtk.*
import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import kotlin.test.*

/** The host owns the GTK window. Keep ATK references across reordering, replacement and removal. */
class GtkRegionsTest {
    @Test fun firstQueryRepaintPopupAndRemovalRunAgainstTheCurrentSource() = memScoped {
        assertNotEquals(0, start_gtk())
        var frames = 0
        var allow = true
        val root = GtkAccess({ frames++ }, { allow })
        val area = root.widget
        val merged = AccessRegions()
        val tools = Controls {}
        val side = Controls {}
        val menu = Controls {}
        val main = AccessRegion("tools", tools)
        val sidebar = AccessRegion("side", side, Pt(200.0, 8.0), "A")
        val calls = mutableListOf<String>()
        val color = Rgba(0, 0, 0)
        val colors = Colors(color, color, color, color, color, color, color, color, color, color, color)
        fun Controls.draw(name: String, action: () -> Unit) {
            val scene = scene(Layout, colors, 1.0)
            val box = Rect(8.0, 5.0, 95.0, 30.0)
            describe(scene, box) { scene.button("shared", name, box, action = action) }
        }
        fun hold(index: Int) = assertNotNull(child(area, index)).also { ref -> defer { release_child(ref) } }
        merged.update(listOf(main, sidebar))
        root.showRegions(merged)
        assertEquals(0, frames)
        val window = assertNotNull(mount_area(area))
        try {
            assertEquals(0, child_count(area))
            assertTrue(frames > 0)
            tools.draw("Tools") { calls += "tools" }
            side.draw("Hide") {
                calls += "hide"
                merged.update(listOf(main))
                root.showRegions(merged)
            }
            root.showRegions(merged)
            assertEquals(2, child_count(area))
            val tool = hold(0)
            val old = hold(1)
            assertEquals("Tools", child_name(tool)?.toKString())
            assertEquals(208, child_left(old))
            root.invalidate()
            assertEquals(0, click_child(old))
            merged.update(listOf(sidebar.copy(subject = "B"), main))
            root.showRegions(merged)
            assertNotEquals(0, defunct(old))
            assertEquals(tool, hold(1))
            val live = hold(0)
            allow = false
            assertEquals(0, click_child(live))
            allow = true
            assertNotEquals(0, click_child(live))
            assertNotEquals(0, defunct(live))
            assertEquals(tool, hold(0))
            assertEquals(1, child_count(area))
            root.show(menu, Pt(42.0, 9.0))
            menu.draw("Menu") { calls += "menu"; root.show(null) }
            root.show(menu, Pt(42.0, 9.0))
            assertNotEquals(0, defunct(tool))
            val popup = hold(0)
            assertEquals(50, child_left(popup))
            assertNotEquals(0, click_child(popup))
            assertEquals(0, child_count(area))
            root.showRegions(merged)
            assertNotEquals(0, click_child(hold(0)))
            assertEquals(listOf("hide", "menu", "tools"), calls)
        } finally {
            root.close()
            merged.clear()
            unmount_area(window)
        }
    }
}
