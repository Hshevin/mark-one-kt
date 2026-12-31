@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi

enum class NativeViewPlatform { APPKIT, WIN32, GTK3 }

/** PREVIEW belongs to a drawing pass. It never replaces the status of a live host. */
enum class NativeViewState { DETACHED, PREVIEW, ATTACHING, VISIBLE, COVERED, TRANSFORMED, UNAVAILABLE, CLOSED }

/** Full logical content size, including the parts clipped by the viewport. */
data class NativeViewLayout(val width: Double, val height: Double, val density: Double, val name: String)

/** A child of [NativeViewParent]. All callbacks run on the UI thread. */
interface NativeView : AutoCloseable {
    /** Called on creation and on changes to size, density or accessible name. */
    fun layout(layout: NativeViewLayout)
    /** Hidden children remain owned, but must stop receiving input. */
    fun visibility(visible: Boolean) {}
    val focusable: Boolean get() = false
    fun focus(): Boolean = false
    /** Release child resources and callbacks. The host disposes its own container afterwards. */
    override fun close()
}

/**
 * The parent lives for one attachment. Add the child at (0, 0) in this dedicated container:
 * NSView* on AppKit (flipped), HWND on Win32, GtkFixed* on GTK 3. Never release the parent.
 */
class NativeViewParent internal constructor(internal var owner: NativeAttachment?) {
    private val attachment get() = checkNotNull(owner) { "Native view parent has expired" }
    val platform get() = attachment.container.platform
    val attached get() = owner?.live == true

    @ExperimentalForeignApi
    val handle: COpaquePointer get() = attachment.container.handle

    /** Call on the UI thread when the child needs the surrounding scene to be updated. */
    fun invalidate() { owner?.invalidate() }
    /** Notify MarkI when a native control receives focus independently, for example by a click. */
    fun didFocus() { owner?.didFocus() }
    /** Leave this native subtree and resume keyboard handling in the enclosing surface. */
    fun returnFocus() { owner?.returnFocus() }
}

/**
 * Stable identity for one platform view. Keep it outside the declaration, one per object.
 * Return null from [create] for an unavailable runtime. Moving between surfaces recreates
 * only the attachment. Removing a declaration frees the child. [close] is permanent.
 */
class NativeViewHost(internal val create: (NativeViewParent) -> NativeView?) : AutoCloseable {
    internal var attachment: NativeAttachment? = null
    private var closed = false
    val state: NativeViewState get() = if (closed) NativeViewState.CLOSED
        else attachment?.state ?: NativeViewState.DETACHED
    val focused get() = attachment?.focused == true

    fun requestFocus(): Boolean = attachment?.focus() == true
    fun returnFocus() { attachment?.returnFocus() }

    /** Retry a previously unavailable factory on the next live display frame. */
    fun retry() {
        val current = attachment ?: return
        if (!closed && current.state == NativeViewState.UNAVAILABLE) current.detach(refresh = true)
    }

    override fun close() {
        if (closed) return
        closed = true
        attachment?.detach(refresh = true)
    }
}

/**
 * Declare a platform child in the current live Surface. Render a placeholder behind the
 * child when needed. Snapshots and input-only passes never run a view factory.
 */
fun Scene.nativeView(
    id: String, name: String, host: NativeViewHost, area: Rect, subject: String? = null,
): NativeViewState {
    require(id.isNotBlank() && name.isNotBlank())
    val surface = nativeSurface
    val status = when {
        host.state == NativeViewState.CLOSED -> NativeViewState.CLOSED
        surface == null || surface.closed || surface.nativeViews == null -> NativeViewState.PREVIEW
        else -> {
            val full = area.translate(offset.x, offset.y)
            val clip = nativeClip(area)
            val reason = when {
                !acceptsInput || clip == null || clip.w < 1 || clip.h < 1 || controls.fieldCovered(area) -> NativeViewState.COVERED
                layer != null || suspendNative -> NativeViewState.TRANSFORMED
                else -> null
            }
            checkNotNull(surface.nativeViews).offer(
                NativeRequest(id, scoped(subject), name, host, full, clip, density, reason, controls.inputOwner))
        }
    }
    if (status == NativeViewState.VISIBLE) {
        paintTrace?.let { trace -> nativeClip(area)?.let(trace::placement) }
        val focusable = host.attachment?.view?.focusable == true
        shield(id, area) { host.requestFocus() }
        if (describing) describe(ControlInfo(id, area, name, Role.GROUP, subject = subject, focused = host.focused,
            acts = if (focusable) setOf(Act.FOCUS) else emptySet())) { act, _ -> act == Act.FOCUS && host.requestFocus() }
    }
    return status
}
