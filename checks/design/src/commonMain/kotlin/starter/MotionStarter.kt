package starter

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

/** Exercise real native editor placement and the automatic redraw loop through public APIs. */
internal fun motionStarter(smoke: Boolean) {
    val design = DesignSystem()
    var step = 0
    var closed = 0
    runWindow(design.options("org.example.motion", "Motion", width = 520, height = 380)) { window ->
        val name = TextField("name", "Display name", "Mira")
        var shown by stateOf(true)
        var shifted by stateOf(false)
        var initialY = 0.0
        var frames = 0
        val page = design.content(window) {
            column("body", padding = Space.LG) {
                switch("show", "Show profile", shown) { shown = it }
                switch("move", "Move down", shifted) { shifted = it }
                val dy = motion.value("dy", if (shifted) 24.0 else 0.0, tween(300))
                motionLayer("position", MotionPose(y = dy)) {
                    animatedVisibility("profile", shown,
                        enter = fadeIn(240) + slideIn(16, tween(240)), exit = fadeOut(320)) {
                        settingsPanel("panel", "Profile") {
                            textField(name)
                            button("hide", "Hide") { shown = false }
                        }
                    }
                }
            }
        }
        if (!smoke) return@runWindow page
        window.after(15000) { window.requestClose() }
        object : WindowContent by page {
            override fun paint(scene: Scene, bounds: Rect) {
                if (!scene.supportsDrawing) return page.paint(scene, bounds)
                val controls = scene.describeControls { page.paint(scene, bounds) }
                val input = controls.firstOrNull { it.id == "name" }
                frames++
                when (step) {
                    0 -> {
                        initialY = checkNotNull(input).at.top
                        step++
                        window.post { window.focus(name, selectAll = true) }
                    }
                    1 -> if (input?.nativeEditor == true && window.isEditing) {
                        step++
                        window.post { shifted = true }
                    }
                    2 -> if (input != null && input.at.top >= initialY + 23.99) {
                        check(window.isEditing && input.nativeEditor)
                        step++
                        window.post { shown = false }
                    }
                    3 -> if (input == null) {
                        check(controls.none { it.id == "hide" })
                        step++
                        window.after(60) {
                            check(!window.isEditing)
                            shown = true
                        }
                    }
                    4 -> if (input != null && shown && input.at.top <= initialY + 24.01) {
                        check(controls.single { it.id == "hide" }.name == "Hide")
                        step++
                        window.post { window.requestClose() }
                    }
                }
            }

            override fun closed() {
                page.closed()
                closed++
                println("motion step=$step frames=$frames")
            }
        }
    }
    if (smoke) check(step == 5 && closed == 1) { "Motion stopped at step $step, closed=$closed" }
}
