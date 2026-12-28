package starter

import example.NativeEntry
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

internal fun nativeStarter(smoke: Boolean, keys: Boolean) {
    val design = DesignSystem()
    val note = NativeEntry(if (keys) "" else "Native input")
    val host = note.host
    var step = 0
    var closed = 0
    runWindow(design.options("org.example.native", "MarkI Native", 540, 400)) { window ->
        var mounted by stateOf(true)
        var covered by stateOf(false)
        var rotated by stateOf(false)
        var wide by stateOf(false)
        val other = TextField("other", "MarkI input")
        val page = design.content(window) {
            column("page", padding = Space.LG) {
                row("commands") {
                    button("focus", "Focus child") { host.requestFocus() }
                    button("cover", "Dialog") { covered = true }
                    button("width", "Resize") { wide = !wide }
                }
                switch("mounted", "Show native control", mounted) { mounted = it }
                switch("rotate", "Rotate layer", rotated) { rotated = it }
                if (mounted) motionLayer("panel", MotionPose(rotationDegrees = if (rotated) 6.0 else 0.0)) {
                    nativeView("entry", "Native note", host, Size(width = if (wide) 388.0 else 260.0, height = 44.0))
                }
                textField(other)
            }
            dialog("coverNote", covered, "Dialog", onDismiss = { covered = false }) {
                button("close", "Back") { covered = false }
            }
        }
        var hasNative = false
        var hasDialog = false
        fun tick() {
            when (step) {
                0 -> if (host.state == NativeViewState.VISIBLE && hasNative) {
                    check(note.showing && note.created == 1 && note.disposed == 0)
                    check(note.size?.width == 260.0 && note.size!!.density > 0)
                    check(host.requestFocus())
                    step++
                }
                1 -> if (host.focused) { wide = true; step++ }
                2 -> if (note.size?.width == 388.0) {
                    check(note.created == 1 && host.focused)
                    covered = true
                    step++
                }
                3 -> if (host.state == NativeViewState.COVERED && hasDialog) {
                    check(!host.focused && !note.showing && !hasNative && !host.requestFocus())
                    covered = false
                    step++
                }
                4 -> if (host.state == NativeViewState.VISIBLE && hasNative) {
                    check(note.created == 1 && host.requestFocus())
                    window.focus(other)
                    step++
                }
                5 -> if (window.isEditing) {
                    check(!host.focused && host.requestFocus())
                    check(!window.isEditing)
                    rotated = true
                    step++
                }
                6 -> if (host.state == NativeViewState.TRANSFORMED) {
                    check(!host.focused && !note.showing)
                    rotated = false
                    step++
                }
                7 -> if (note.showing) {
                    check(note.created == 1)
                    mounted = false
                    step++
                }
                8 -> if (host.state == NativeViewState.DETACHED) {
                    check(note.disposed == 1)
                    mounted = true
                    step++
                }
                9 -> if (host.state == NativeViewState.VISIBLE && hasNative) {
                    check(note.created == 2 && note.disposed == 1)
                    step++
                    window.requestClose()
                    return
                }
            }
            window.after(75, ::tick)
        }
        if (smoke) {
            window.after(150, ::tick)
            window.after(15000) { window.requestClose() }
        }
        if (keys) {
            window.after(350) { check(host.requestFocus()) }
            window.after(5000) {
                check(host.focused)
                host.returnFocus()
                mounted = false
                window.after(250) { window.requestClose() }
            }
        }
        object : WindowContent by page {
            override fun paint(scene: Scene, bounds: Rect) {
                if (!smoke || !scene.supportsDrawing) return page.paint(scene, bounds)
                val controls = scene.describeControls { page.paint(scene, bounds) }
                hasNative = controls.any { it.id == "entry" && it.role == Role.GROUP && it.name == "Native note" }
                hasDialog = controls.any { it.id == "coverNote" }
            }
            override fun closed() {
                page.closed()
                closed++
                println("native step=$step created=${note.created} disposed=${note.disposed} density=${note.size?.density}")
            }
        }
    }
    if (smoke) check(step == 10 && closed == 1 && note.disposed == 2 && host.state == NativeViewState.DETACHED) {
        "Native view stopped at step $step, state=${host.state}"
    }
    if (keys) {
        check(note.disposed == 1 && note.value in listOf("note", "note拼"))
        println("native keys=${note.value}")
    }
    host.close()
}
