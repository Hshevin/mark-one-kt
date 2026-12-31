@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import consumer.gtk.*
import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import kotlin.test.*

/** The host owns the GTK window. Keep ATK references across reordering, replacement and removal. */
class GtkRegionsTest {
    @Test fun aRetainedAtkChildTracksTheCurrentLanguage() = memScoped {
        assertNotEquals(0, start_gtk())
        val root = GtkAccess({}, { true })
        val controls = Controls {}
        val color = Rgba(0, 0, 0)
        val colors = Colors(color, color, color, color, color, color, color, color, color, color, color)
        val box = Rect(8.0, 5.0, 128.0, 35.0)
        val parent = assertNotNull(mount_area(root.widget))
        fun draw(tag: String) {
            MarkILocale.use(tag)
            val scene = controls.scene(Layout, colors, 1.0)
            controls.describe(scene, box) { scene.item("save", box, MarkIStrings.save.text, role = Role.BUTTON) {} }
            root.show(controls)
        }
        try {
            root.show(controls)
            child_count(root.widget)
            draw("de-DE")
            val save = assertNotNull(child(root.widget, 0))
            defer { release_child(save) }
            assertEquals("Speichern", child_name(save)?.toKString())
            draw("ja-JP")
            assertEquals("保存", child_name(save)?.toKString())
            MarkILocale.register("it", mapOf(MarkIStrings.save.key to "Salva"))
            draw("it-CH")
            assertEquals("Salva", child_name(save)?.toKString())
            assertEquals(0, defunct(save))
        } finally {
            root.close()
            unmount_area(parent)
            MarkILocale.unregister("it")
            MarkILocale.use(MarkILanguage.SIMPLIFIED_CHINESE)
        }
    }

    @Test fun aReaderRequestWaitingForPaintCannotCrossAPopup() = memScoped {
        assertNotEquals(0, start_gtk())
        var beforeInput: (() -> Unit)? = null
        val root = GtkAccess({}, { beforeInput?.invoke(); true })
        val peer = object : SurfacePeer {
            override fun redraw() {}
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
            override fun copy(text: String) = false
        }
        val body = Surface(peer, object : SurfaceContent {})
        val regions = AccessRegions().apply { update(listOf(AccessRegion("doc", body))) }
        val ink = Rgba(1, 2, 3)
        val colors = Colors(ink, ink, ink, ink, ink, ink, ink, ink, ink, ink, ink)
        val box = Rect(5.0, 5.0, 100.0, 42.0)
        var called = 0
        fun paint() = body.frame(1.0) { hits, over, down ->
            val scene = Scene(Layout, colors, 1.0, hits, over, down)
            body.describe(scene, box) { scene.item("remove", box, "Remove", role = Role.BUTTON) { called++ } }
        }
        fun hold() = assertNotNull(child(root.widget, 0)).also { ref -> defer { release_child(ref) } }
        root.showRegions(regions)
        val window = assertNotNull(mount_area(root.widget))
        try {
            assertEquals(0, child_count(root.widget))
            paint()
            root.showRegions(regions)
            val button = hold()
            body.invalidate()
            assertNotEquals(0, click_child(button))
            paint()
            // The next main-loop turn may occur after a popup has opened and closed.
            root.show(Controls {})
            root.showRegions(regions)
            run_queued_actions()
            assertEquals(0, called)
            assertNotEquals(0, defunct(button))
            // The host can even replace and restore the same tree inside acceptsInput.
            beforeInput = { root.show(null); root.showRegions(regions) }
            assertEquals(0, click_child(hold()))
            beforeInput = null
            assertEquals(0, called)
            body.invalidate()
            assertNotEquals(0, click_child(hold()))
            paint()
            root.showRegions(regions)
            run_queued_actions()
            assertEquals(1, called)
        } finally {
            root.close()
            body.close()
            unmount_area(window)
        }
    }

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
            describe(scene, box) { scene.item("shared", box, name, role = Role.BUTTON, action = action) }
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
