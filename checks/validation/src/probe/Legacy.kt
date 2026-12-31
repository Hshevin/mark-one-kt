package validation

import io.github.hshevin.marki.*

// Exercise an old, custom host without inheriting new drawing capabilities from the framework.
private object MinimalCanvas : Canvas {
    override fun save() {}
    override fun restore() {}
    override fun translate(x: Double, y: Double) {}
    override fun clip(box: Rect) {}
    override fun fill(box: Rect, color: Rgba) {}
    override fun circle(center: Pt, radius: Double, color: Rgba) {}
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {}
}

private class Embedded(colors: SceneStyle, hits: MutableList<Hit>) : Scene(MinimalCanvas, colors, 1.0, hits, null, null) {
    fun registerAction() {
        inside(Rect(20.0, 20.0, 40.0, 40.0)) {
            val local = Rect(-4.0, 5.0, 20.0, 20.0)
            check(absolute(local).x == 16.0)
            register(Hit("legacy", checkNotNull(visible(local)), "Apply", Role.BUTTON))
        }
    }
}

internal fun checkLegacy(colors: SceneStyle) {
    val hits = mutableListOf<Hit>()
    Embedded(colors, hits).registerAction()
    check(hits.single().at == Rect(20.0, 25.0, 16.0, 20.0))
}
