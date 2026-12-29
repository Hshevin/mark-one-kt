package io.github.hshevin.marki

import kotlin.math.floor
import kotlin.native.concurrent.ThreadLocal

@ThreadLocal
private val toolThread = Any()

/** Who handles subsequent motion after [ToolWindow.beginResize]. */
enum class ResizeMode {
    /** The host owns capture and forwards motion and release to this binding. */
    HOST,
    /** A native resize was requested. Observe the actual size in the native resize callback. */
    SYSTEM,
    /** No gesture started. The host may use its own fallback. */
    UNAVAILABLE,
}

/**
 * A UI-thread binding to one existing borderless window. The caller owns the window, event
 * loop and pointer capture. Close this binding before destroying or replacing the window.
 * Native adapters are macToolWindow, winToolWindow and gtkToolWindow.
 */
class ToolWindow internal constructor(target: ToolPeer) : AutoCloseable {
    private val owner = toolThread
    private var peer: ToolPeer? = target
        get() {
            check(owner === toolThread) { "Use the window on its binding thread" }
            return field
        }

    private class Drag(val frame: Rect, val press: Pt, val edge: ResizeEdge, val limits: ResizeLimits)
    private var drag: Drag? = null
    private val current: ToolPeer? get() = peer?.takeIf { it.live }

    /** False after unbinding or destruction. A replacement window needs a new binding. */
    val live: Boolean get() = current != null

    /** The actual outer size. Native configure events can arrive after a request returns. */
    val size: Pt? get() = current?.size

    /** Screen bounds with y increasing downwards. Null when global positioning is unavailable. */
    val bounds: Rect? get() = current?.bounds

    /** Available approach. A system request additionally needs a current native press. */
    val resizeMode: ResizeMode get() = current?.resizeMode ?: ResizeMode.UNAVAILABLE

    /** [at] is relative to the top left of the current window, in the units of [size]. */
    fun hit(at: Pt, thickness: Double): ResizeEdge? =
        size?.let { ResizeEdge.hit(Rect(0.0, 0.0, it.x, it.y), at, thickness) }

    /**
     * Call from a native button press. Supply the actual button and GTK event time when available.
     * Only HOST takes [limits]. SYSTEM uses native size hints, so a non-default [limits] request
     * is declined. A second press cannot replace an active host drag.
     */
    fun beginResize(
        edge: ResizeEdge, at: Pt, limits: ResizeLimits = ResizeLimits(), button: Int = 1, timestamp: UInt = 0u,
    ): ResizeMode {
        val target = current ?: return ResizeMode.UNAVAILABLE
        if (drag != null || button <= 0 || !at.x.isFinite() || !at.y.isFinite()) return ResizeMode.UNAVAILABLE
        return when (target.resizeMode) {
            ResizeMode.HOST -> {
                val frame = target.bounds ?: return ResizeMode.UNAVAILABLE
                if (!frame.validToolFrame() || at.x !in 0.0..frame.w || at.y !in 0.0..frame.h) return ResizeMode.UNAVAILABLE
                drag = Drag(frame, at, edge, limits)
                ResizeMode.HOST
            }
            ResizeMode.SYSTEM -> {
                val size = target.size ?: return ResizeMode.UNAVAILABLE
                if (at.x in 0.0..size.x && at.y in 0.0..size.y && limits == ResizeLimits() &&
                    target.requestResize(edge, button, timestamp)) ResizeMode.SYSTEM
                else ResizeMode.UNAVAILABLE
            }
            ResizeMode.UNAVAILABLE -> ResizeMode.UNAVAILABLE
        }
    }

    /** [at] is relative to the current window, even if dragging its top or left edge moved it. */
    fun resizeTo(at: Pt): Boolean {
        val origin = bounds?.topLeft ?: return false
        val active = drag ?: return false
        return resizeBy((origin - active.frame.topLeft) + (at - active.press))
    }

    /** Total displacement in screen units since the press. Useful with asynchronous X11 configure events. */
    fun resizeBy(delta: Pt): Boolean {
        val target = current ?: return false
        val active = drag ?: return false
        if (!delta.x.isFinite() || !delta.y.isFinite()) return false
        val frame = active.edge.resizeOrNull(active.frame, delta, active.limits) ?: return false
        return target.place(frame) && current === target && drag === active
    }

    /** End a host drag, optionally requesting its original bounds. Never cancels a native system drag. */
    fun endResize(cancel: Boolean = false): Boolean {
        val target = current ?: return false
        val active = drag ?: return false
        drag = null
        return !cancel || target.place(active.frame) && current === target
    }

    /** Discard any host drag and detach. The host window stays at its current size. */
    override fun close() {
        val target = peer ?: return
        peer = null
        drag = null
        target.close()
    }
}

internal interface ToolPeer : AutoCloseable {
    val live: Boolean
    val resizeMode: ResizeMode get() = ResizeMode.HOST
    val bounds: Rect?
    val size: Pt? get() = bounds?.let { Pt(it.w, it.h) }
    fun place(frame: Rect): Boolean
    fun requestResize(edge: ResizeEdge, button: Int, timestamp: UInt): Boolean = false
}

// Round edges independently to keep an anchored integer edge exact. Do not let an out-of-range
// coordinate saturate an Int before the native request.
internal fun Rect.integerToolFrame(): Rect? {
    // Resolve half-way ties in the same direction on both edges, even across zero.
    val l = floor(left + 0.5)
    val t = floor(top + 0.5)
    val r = floor(right + 0.5)
    val b = floor(bottom + 0.5)
    val min = Int.MIN_VALUE.toDouble()
    val max = Int.MAX_VALUE.toDouble()
    if (l < min || t < min || r > max || b > max || r - l !in 1.0..max || b - t !in 1.0..max) return null
    return Rect(l, t, r - l, b - t)
}
