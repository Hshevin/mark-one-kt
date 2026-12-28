package example

import io.github.hshevin.marki.*

/** Application data outlives a platform attachment. No factory runs in the snapshot renderer. */
internal class NativeEntry(initial: String) {
    var value = initial
        private set
    var created = 0
        private set
    var disposed = 0
        private set
    var showing = false
        private set
    var size: NativeViewLayout? = null
        private set
    val host = NativeViewHost { parent ->
        val child = createEntry(parent, value) { value = it } ?: return@NativeViewHost null
        created++
        object : NativeView by child {
            override fun layout(layout: NativeViewLayout) {
                size = layout
                child.layout(layout)
            }
            override fun visibility(visible: Boolean) {
                showing = visible
                child.visibility(visible)
            }
            override fun close() {
                disposed++
                child.close()
            }
        }
    }
}

internal expect fun createEntry(parent: NativeViewParent, initial: String, save: (String) -> Unit): NativeView?
