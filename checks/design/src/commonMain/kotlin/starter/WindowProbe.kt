package starter

import io.github.hshevin.marki.*

/** A self-closing integration check using only the same public dependency as Main. */
class WindowProbe {
    private var light = false
    private var dark = false
    private var editing = false
    private var closed = 0

    fun attach(window: Window, query: TextField, page: WindowContent): WindowContent {
        window.appearance = Appearance.LIGHT
        window.after(5000) { window.requestClose() }
        return object : WindowContent by page {
            override fun paint(scene: Scene, bounds: Rect) {
                val controls = scene.describeControls { page.paint(scene, bounds) }
                check(controls.map { it.id }.containsAll(listOf("back", "heading", "query", "refresh", "notify")))
                check(controls.single { it.id == "notify" }.role == Role.CHECK_BOX)
                check(controls.single { it.id == "back" }.name == "返回")
                check((scene.labelWidth("收件箱") ?: 0.0) > 0)
                if (!light && !window.dark) {
                    light = true
                    window.after(40) {
                        window.focus(query)
                        window.appearance = Appearance.DARK
                    }
                } else if (light && window.dark && !dark) {
                    dark = true
                    editing = window.isEditing && controls.single { it.id == "query" }.nativeEditor
                    window.after(40) { window.requestClose() }
                }
            }

            override fun closed() {
                page.closed()
                closed++
            }
        }
    }

    fun verify() {
        check(light && dark && editing && closed == 1)
        println("MarkI starter passed (layout, labels, search, appearance, close)")
    }
}
