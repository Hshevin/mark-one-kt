@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.COpaquePointer

/** A real platform clipping container. Its content origin always belongs to the full child. */
internal interface NativeContainer : AutoCloseable {
    val platform: NativeViewPlatform
    val handle: COpaquePointer
    val focused: Boolean
    fun place(area: Rect, visible: Rect, density: Double)
    fun show(visible: Boolean)
    fun returnFocus()
}

internal class NativeRequest(
    val id: String, val subject: String?, val name: String, val host: NativeViewHost,
    val area: Rect, val clip: Rect?, val density: Double, var blocked: NativeViewState?,
    val owner: InputOwner? = null,
)

internal class NativeViews(val surface: Surface, val create: () -> NativeContainer?) {
    private val requests = linkedMapOf<String, NativeRequest>()
    private val active = mutableMapOf<String, NativeAttachment>()
    private var cover: Rect? = null
    private var external = false

    fun begin() = requests.clear()
    fun rejectFrame() {
        begin()
        updateCover()
    }
    fun retireInputs() {
        requests.entries.removeAll { it.value.owner?.live == false }
        detachAll(active.values.filter { it.owner?.live == false })
    }
    fun modal() { for (request in requests.values) request.blocked = NativeViewState.COVERED }

    fun checkpoint(): () -> Unit {
        if (requests.isEmpty()) return ::begin
        val old = requests.values.map { it to it.blocked }
        return {
            requests.clear()
            for ((request, reason) in old) {
                request.blocked = reason
                requests[request.id] = request
            }
        }
    }

    fun cover(area: Rect?) {
        cover = area
        updateCover()
    }

    fun external(hidden: Boolean) {
        external = hidden
        updateCover()
    }

    private fun updateCover() {
        for (attachment in active.values.toList()) {
            val request = requests[attachment.id]
            attachment.visibility(if (request == null || !attachment.matches(request)) NativeViewState.COVERED
                else block(request))
        }
    }

    private fun block(request: NativeRequest) = when {
        external || cover?.intersection(request.area) != null -> NativeViewState.COVERED
        else -> request.blocked
    }

    fun offer(request: NativeRequest): NativeViewState {
        require(request.id !in requests) { "Duplicate native view ID '${request.id}'" }
        require(requests.values.none { it.host === request.host }) {
            "The same NativeViewHost was declared twice at '${request.id}'"
        }
        requests[request.id] = request
        block(request)?.let { return it }
        val current = active[request.id]
        return if (current == null || !current.matches(request)) NativeViewState.ATTACHING else current.state
    }

    fun canFocus(attachment: NativeAttachment): Boolean {
        val request = requests[attachment.id] ?: return false
        return surface.canAct && attachment.matches(request) && block(request) == null
    }

    private fun current(request: NativeRequest) = !surface.closed && request.owner?.live != false &&
        request.host.state != NativeViewState.CLOSED && requests[request.id] === request

    /** Only the outer display pass commits. An input lookup may replace pending geometry but cannot mount. */
    fun commit() {
        if (requests.isEmpty() && active.isEmpty()) return
        for (attachment in active.values.toList()) {
            val request = requests[attachment.id]
            if (request == null || !attachment.matches(request)) attachment.detach()
        }
        for (request in requests.values.toList()) {
            if (!current(request)) continue
            val existing = active[request.id]
            if (existing != null) existing.owner = request.owner
            val blocked = block(request)
            if (blocked != null) {
                existing?.visibility(blocked)
                continue
            }
            val attachment = existing ?: run {
                // The same host may be transferred to another window before the source repaints.
                request.host.attachment?.detach(refresh = true)
                // The source child's close callback can withdraw this request or move it again.
                if (!current(request) || request.host.attachment != null) continue
                NativeAttachment(this, request.id, request.subject, request.host).also {
                    it.owner = request.owner
                    request.host.attachment = it
                    active[request.id] = it
                }
            }
            try { attachment.place(request) } catch (failure: Throwable) {
                attachment.detach()
                throw failure
            }
        }
    }

    fun forget(attachment: NativeAttachment) {
        if (active[attachment.id] === attachment) active.remove(attachment.id)
    }

    fun releaseFocus() {
        for (attachment in active.values.toList()) attachment.returnFocus()
    }

    val focused get() = active.values.any { it.focused }

    fun reposition() {
        for (attachment in active.values.toList()) attachment.reposition()
    }

    fun clear() {
        requests.clear()
        detachAll(active.values.toList())
    }

    private fun detachAll(attachments: List<NativeAttachment>) {
        var failure: Throwable? = null
        for (attachment in attachments) {
            try { attachment.detach() } catch (error: Throwable) {
                if (failure == null) failure = error else failure.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }
}

internal class NativeAttachment(
    private val registry: NativeViews, val id: String, private val subject: String?, private val host: NativeViewHost,
) {
    private val surface get() = registry.surface
    var owner: InputOwner? = null
    var state = NativeViewState.ATTACHING
        private set
    var view: NativeView? = null
        private set
    private var parent: NativeViewParent? = null
    private var viewport: NativeContainer? = null
    val container get() = checkNotNull(viewport) { "Native view parent has expired" }
    private var bounds: Rect? = null
    private var clip: Rect? = null
    private var layout: NativeViewLayout? = null
    val live get() = host.attachment === this && !surface.closed
    val focused get() = live && state == NativeViewState.VISIBLE && viewport?.focused == true
    fun matches(request: NativeRequest) = request.host === host && request.subject == subject

    fun invalidate() { if (live) surface.invalidateObserved() }

    fun reposition() {
        val area = bounds ?: return
        val current = layout ?: return
        if (live) viewport?.place(area, clip ?: return, current.density)
    }

    fun place(request: NativeRequest) {
        if (!live || state == NativeViewState.UNAVAILABLE) return
        val visible = checkNotNull(request.clip)
        if (viewport == null) {
            viewport = registry.create()
            if (viewport == null) return unavailable()
        }
        val layout = NativeViewLayout(request.area.w, request.area.h, request.density, request.name)
        if (bounds != request.area || clip != visible || this.layout?.density != request.density) {
            container.place(request.area, visible, request.density)
            bounds = request.area
            clip = visible
        }
        if (view == null) {
            val resource = NativeViewParent(this)
            parent = resource
            val child = host.create(resource)
            if (!live) {
                child?.close()
                return
            }
            if (child == null) return unavailable()
            view = child
        }
        if (layout != this.layout) {
            this.layout = layout
            view?.layout(layout)
        }
        if (live) visibility(null)
    }

    private fun unavailable() {
        state = NativeViewState.UNAVAILABLE
        release()
        invalidate()
    }

    fun visibility(reason: NativeViewState?) {
        if (!live || view == null) return
        val next = reason ?: NativeViewState.VISIBLE
        if (state == next) return
        val visible = reason == null
        val wasVisible = state == NativeViewState.VISIBLE
        if (!visible) returnFocus()
        state = next
        if (visible != wasVisible) {
            container.show(visible)
            view?.visibility(visible)
            if (live) surface.repaintNativeChild()
        }
    }

    fun focus(): Boolean {
        if (!live || state != NativeViewState.VISIBLE || view?.focusable != true || !registry.canFocus(this)) return false
        if (surface.needsFrame && !surface.refreshActions() && surface.staleModel) return false
        if (!live || !registry.canFocus(this)) return false
        surface.finishText()
        if (surface.needsFrame && !surface.refreshActions() && surface.staleModel) return false
        if (!live || !registry.canFocus(this) || surface.focused != null) return false
        val result = view?.focus() == true
        if (result) didFocus()
        return result
    }

    fun didFocus() {
        if (live && registry.canFocus(this)) {
            surface.finishText()
            invalidate()
        }
    }

    fun returnFocus() {
        if (focused) {
            container.returnFocus()
            invalidate()
        }
    }

    private fun release() {
        val old = view
        view = null
        try { old?.close() } finally {
            parent?.owner = null
            parent = null
            viewport?.close()
            viewport = null
        }
    }

    fun detach(refresh: Boolean = false) {
        if (host.attachment !== this) return
        registry.forget(this)
        host.attachment = null
        try {
            if (state == NativeViewState.VISIBLE) {
                if (viewport?.focused == true) viewport?.returnFocus()
                viewport?.show(false)
                view?.visibility(false)
            }
        } finally {
            state = NativeViewState.DETACHED
            release()
            if (refresh && !surface.closed) surface.invalidateObserved()
        }
    }
}
