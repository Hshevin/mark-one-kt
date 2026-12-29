package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/**
 * One ordered timeline per Surface. Layout and drawing acknowledge the version at
 * entry, never a later invalidation from a callback inside that pass.
 */
internal class SurfaceVersions : InputValidity {
    var requested = 0L
        private set
    var model = 0L
        private set
    var layout = 0L
        private set
    var displayed = 0L
        private set

    // A focus change needs layout, but it does not invalidate the previous pointer
    // map. A control action can invalidate that map without replacing the model.
    private var requiredLayout = 0L
    private var bindings = 0L
    private var interruptedPreview = 0L

    override val needsLayout get() = layout < requiredLayout
    override val staleBindings get() = layout < bindings
    override val staleModel get() = layout < model
    val needsDisplay get() = displayed < requested
    val previewInterrupted get() = layout < interruptedPreview

    fun visualChange() { requested++ }

    fun focusChange() {
        visualChange()
        requiredLayout = requested
    }

    fun contentChange() {
        focusChange()
        bindings = requested
    }

    fun modelChange(interruptPreview: Boolean) {
        contentChange()
        model = requested
        if (interruptPreview) interruptedPreview = requested
    }

    fun layoutCompleted(start: Long) { layout = maxOf(layout, start) }
    fun displayCompleted(start: Long) { displayed = maxOf(displayed, start) }

    fun allowsCapture(preview: Boolean) = !staleBindings || preview && !previewInterrupted
}
