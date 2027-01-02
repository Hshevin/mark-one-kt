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
    private var pending: FilePromises? = null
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
        val unsupported = pending != null && next != null && next.incoming == null
        if (blocked || unsupported || !same(hover, next) || surface.hasModal && next == null) {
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
        pending = null
        position = null
        stale = false
        accepted = false
        select(null)
        leaveFallback()
    }

    fun update(
        paths: List<String>, at: Pt, content: FileWindowContent?, promises: FilePromises? = null,
    ): Boolean {
        if (paths.isEmpty() && promises == null || !available()) {
            exit()
            return false
        }
        if (at == position) recheck() else stale = false
        pending = promises
        position = at
        val next = target(at)
        if (stale || blocked || next != null || surface.hasModal || content == null) {
            leaveFallback()
            select(next?.takeUnless { stale || promises != null && it.incoming == null })
            accepted = hover != null
        } else {
            select(null)
            val entering = fallback == null
            fallback = content
            accepted = try {
                if (promises != null) content.filePromiseMoved(promises.info, at)
                else if (entering) content.fileDragEntered(paths, at) else content.fileDragMoved(paths, at)
            } catch (_: Exception) { false }
        }
        return accepted && surface.open
    }

    fun perform(
        paths: List<String>, at: Pt, content: FileWindowContent?, direct: Boolean = false, promises: FilePromises? = null,
    ): Boolean {
        return try {
            if (!direct && (!accepted || position == null || pending !== promises) ||
                paths.isEmpty() && promises == null ||
                !available() || blocked || stale) return false
            val next = target(at)
            if (!direct && !same(hover, next)) return false
            if (!direct && next == null && position != at) {
                val allowed = if (promises != null) content?.filePromiseMoved(promises.info, at)
                    else content?.fileDragMoved(paths, at)
                if (allowed != true) return false
            }
            val result = when {
                promises != null && next != null -> IncomingFiles(promises).offer(surface, next.incoming ?: return false)
                next != null -> next.drop(paths)
                surface.hasModal -> false
                promises != null -> IncomingFiles(promises).offer(surface) { content?.dropIncomingFiles(it, at) == true }
                else -> content?.dropFiles(paths, at) == true
            }
            if (result) surface.invalidate()
            result
        } catch (_: Exception) {
            false
        } finally { exit() }
    }
}
