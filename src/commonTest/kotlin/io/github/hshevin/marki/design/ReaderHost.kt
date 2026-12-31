package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

internal class ReaderHost : SurfacePeer, AutoCloseable {
    var releases = 0
    val surface = Surface(this, object : SurfaceContent {
        override fun release(at: Pt) { releases++ }
    })
    val ui = UiState(surface, animate = false)
    var area = Rect(17.0, 10.0, 306.0, 206.0)
    var body: Ui.() -> Unit = {}
    var trace = Trace()
    init {
        surface.keyboardNavigation = true
        surface.enableSemantics()
        surface.refreshForInput = ::paint
    }
    override fun redraw() {}
    override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
    override fun place(box: Rect, style: FieldStyle) {}
    override fun copy(text: String) = false
    override fun endEdit(): String? = null
    override fun close() = surface.close()
    fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }
    fun key(name: String) = surface.key(Key(name))
    fun paint() {
        trace = Trace()
        surface.frame(1.25) { hits, over, pressed ->
            val scene = Scene(MeasuredCanvas(), Scheme.light.colors(), 1.25, hits, over, pressed)
            surface.describe(scene, area) { ui.paint(scene, area, Theme(false), trace, body) }
        }
    }
}
