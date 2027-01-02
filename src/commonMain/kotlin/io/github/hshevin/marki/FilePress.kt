package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/** Rebind on threshold crossing. A removed row cannot supply paths or a released image. */
internal class FilePress(val at: Pt, source: FileSource) {
    private val region = source.region
    private val id = source.id
    private val subject = source.subject

    fun start(surface: Surface): Boolean {
        if (!surface.refreshActions()) return false
        val current = surface.regions.fileInput(at)?.fileSource(at) ?: return false
        if (current.region !== region || current.id != id || current.subject != subject) return false
        return surface.startFileDrag(current.paths(), current.image, current.ended)
    }
}
