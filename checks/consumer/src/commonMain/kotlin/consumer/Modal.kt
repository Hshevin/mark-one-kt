package consumer

import io.github.hshevin.marki.*

/** Drive the installed native editor with real keys, without clicking or waiting for another paint. */
internal fun modalProbe(colors: SceneStyle, compose: Boolean) {
    val events = mutableListOf<String>()
    val body = TextField("query", "Search", "untouched")
    val page = TextField("page", "Page number", "128")
    var shown = false
    val options = WindowOptions("io.github.hshevin.marki.modal", "MarkI Modal Probe", 480, 320) { colors }
    runWindow(options) { window ->
        window.after(20_000) { window.requestClose() }
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) {
                scene.fill(bounds, scene.colors.surface)
                val field = Rect(32.0, 78.0, 250.0, 34.0)
                scene.label("J opens the page number field", field.translate(0.0, -42.0))
                window.field(scene, body, field)
                if (!shown) return
                scene.modal()
                scene.shield("shade", bounds)
                scene.fill(bounds, scene.colors.surface)
                scene.label("Page number", field.translate(0.0, -42.0))
                window.field(scene, page, field)
            }

            override fun key(event: Key): Boolean {
                if (event.name != "j" || shown) return false
                shown = true
                window.invalidate()
                window.focus(page, selectAll = true)
                return true
            }

            override fun fieldKey(field: TextField, event: Key): Boolean {
                events += field.id + " " + event.name + " " + field.text
                shown = false
                window.finishText()
                window.invalidate()
                if (events.size == 2) window.post { window.requestClose() }
                return true
            }
        }
    }
    val first = if (compose) "7拼" else "7"
    check(events == listOf("page enter $first", "page escape 2")) { "Unexpected modal commands: $events" }
    check(body.text == "untouched")
    println("MarkI modal editor passed: $events")
}
