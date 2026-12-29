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
    private val current: ToolPeer? get() = peer?.takeIf { !closing && it.live }
    private var closing = false
    private var changingInput = false
    private var originalInput: Boolean? = null

    /** False after unbinding or destruction. A replacement window needs a new binding. */
    val live: Boolean get() = current != null

    /** The actual outer size. Native configure events can arrive after a request returns. */
    val size: Pt? get() = current?.size

    /** Screen bounds with y increasing downwards. Null when global positioning is unavailable. */
    val bounds: Rect? get() = current?.bounds

    /** Available approach. A system request additionally needs a current native press. */
    val resizeMode: ResizeMode get() = current?.resizeMode ?: ResizeMode.UNAVAILABLE

    /**
     * Whether this tool lets pointer events reach windows behind it. Null if unsupported or detached.
     * GTK reports the input region requested through this binding. It has no query for arbitrary regions.
     */
    val mousePassthrough: Boolean? get() = current?.mousePassthrough

    /**
     * Keep a recovery action outside this window. Release any pointer capture first.
     * Returns false if unavailable, rejected or detached during a synchronous native callback.
     * Only this binding should change the window's pointer policy until [restoreMousePassthrough].
     */
    fun setMousePassthrough(enabled: Boolean): Boolean {
        val target = current ?: return false
        if (changingInput || enabled && drag != null) return false
        val before = target.mousePassthrough ?: return false
        if (before == enabled) {
            if (originalInput == enabled) originalInput = null
            return true
        }
        if (originalInput == null) originalInput = before
        changingInput = true
        try {
            target.applyMousePassthrough(enabled)
            val actual = current?.mousePassthrough
            if (actual == originalInput) originalInput = null
            return actual == enabled
        } finally {
            changingInput = false
            // On Win32, even a single style write can synchronously close this binding.
            if (closing) release(target)
        }
    }

    /** Restore the value preceding the first change. The binding remains usable. */
    fun restoreMousePassthrough(): Boolean {
        val original = originalInput ?: return mousePassthrough != null
        return setMousePassthrough(original)
    }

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
        if (changingInput || target.mousePassthrough == true) return ResizeMode.UNAVAILABLE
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

    /**
     * Discard any host drag, try to restore pointer policy, then detach. For a checked result,
     * call [restoreMousePassthrough] first. The host window stays at its current size.
     */
    override fun close() {
        val target = peer ?: return
        if (closing) return
        closing = true
        drag = null
        if (!changingInput) release(target)
    }

    private fun release(target: ToolPeer) {
        peer = null
        try {
            val original = originalInput
            if (original != null && target.live && target.mousePassthrough == !original)
                target.applyMousePassthrough(original)
        } finally {
            originalInput = null
            target.close()
        }
    }
}

internal interface ToolPeer : AutoCloseable {
    val live: Boolean
    val resizeMode: ResizeMode get() = ResizeMode.HOST
    val bounds: Rect?
    val size: Pt? get() = bounds?.let { Pt(it.w, it.h) }
    fun place(frame: Rect): Boolean
    fun requestResize(edge: ResizeEdge, button: Int, timestamp: UInt): Boolean = false
    val mousePassthrough: Boolean? get() = null
    fun applyMousePassthrough(enabled: Boolean) {}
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
