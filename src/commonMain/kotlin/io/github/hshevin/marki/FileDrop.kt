package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/** Keep the identity seen by the user until the pointer actually moves. AppKit may send
 * periodic updates at an unchanged position while a list reorders under the pointer. */
internal class FileDrop(private val surface: Surface) {
    private var laidOut = false
    // Finder can deliver files and invalidate the window before its first paint.
    private fun available() = surface.canAct && (!laidOut || surface.refreshActions())
    private var position: Pt? = null
    private var stale = false
    private var fallback: FileWindowContent? = null
    private var accepted = false
    val active get() = position != null
    val ready get() = accepted && !stale
    var hover: FileTarget? = null
        private set

    private fun same(a: FileTarget?, b: FileTarget?) = a === b || a != null && b != null &&
        a.region === b.region && a.id == b.id && a.subject == b.subject

    private fun select(next: FileTarget?) {
        val old = hover
        hover = next
        if (!same(old, next) || old?.area != next?.area) {
            old?.let { surface.fileFeedback(it.area) }
            next?.let { surface.fileFeedback(it.area) }
        }
    }

    private val blocked get() = !surface.open || surface.inputCovered || surface.regions.pendingLayer
    private fun target(at: Pt) = if (blocked) null else surface.regions.fileInput(at)?.fileTarget(at)

    fun layoutCompleted() {
        laidOut = true
        recheck()
    }

    fun recheck() {
        val at = position ?: return
        val next = target(at)
        if (blocked || !same(hover, next) || surface.hasModal && next == null) {
            stale = true
            select(null)
        } else select(next)
    }

    private fun leaveFallback() {
        val previous = fallback
        fallback = null
        try { previous?.fileDragExited() } catch (_: Exception) {}
    }

    fun exit() {
        position = null
        stale = false
        accepted = false
        select(null)
        leaveFallback()
    }

    fun update(paths: List<String>, at: Pt, content: FileWindowContent?): Boolean {
        if (paths.isEmpty() || !available()) {
            exit()
            return false
        }
        if (at == position) recheck() else stale = false
        position = at
        val next = target(at)
        if (stale || blocked || next != null || surface.hasModal || content == null) {
            leaveFallback()
            select(next.takeUnless { stale })
            accepted = hover != null
        } else {
            select(null)
            val entering = fallback == null
            fallback = content
            accepted = try {
                if (entering) content.fileDragEntered(paths, at) else content.fileDragMoved(paths, at)
            } catch (_: Exception) { false }
        }
        return accepted && surface.open
    }

    fun perform(paths: List<String>, at: Pt, content: FileWindowContent?, direct: Boolean = false): Boolean {
        return try {
            if (!direct && (!accepted || position == null) || paths.isEmpty() ||
                !available() || blocked || stale) return false
            val next = target(at)
            if (!direct && !same(hover, next)) return false
            if (!direct && next == null && position != at && content?.fileDragMoved(paths, at) != true) return false
            val result = when {
                next != null -> next.drop(paths)
                surface.hasModal -> false
                else -> content?.dropFiles(paths, at) == true
            }
            if (result) surface.invalidate()
            result
        } catch (_: Exception) {
            false
        } finally { exit() }
    }
}
