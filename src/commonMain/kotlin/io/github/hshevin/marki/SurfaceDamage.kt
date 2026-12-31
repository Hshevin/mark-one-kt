@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.abs
import kotlin.math.round
import kotlin.native.ref.WeakReference

/** Per-surface diagnostics. Commands count Scene primitives that actually reached the canvas. */
internal data class SurfacePaint(
    val bounds: Rect, val area: Rect, val pixels: Long,
    val submitted: Int, val skipped: Int, val layoutPasses: Int, val layoutMeasurements: Int,
    val requests: Int, val complete: Boolean, val reusedVisuals: Int, val layoutReusedVisuals: Int,
) {
    val partial get() = complete && area != bounds
}

private fun Rect.valid() = w > 0 && h > 0 && x.isFinite() && y.isFinite() && right.isFinite() && bottom.isFinite()
private fun Rect.covers(other: Rect) =
    left <= other.left && top <= other.top && right >= other.right && bottom >= other.bottom

// Reconstruct a device edge after converting native integers to DIPs and back.
private fun pixel(value: Double): Double {
    val nearest = round(value)
    return if (abs(value - nearest) < 1e-7) nearest else value
}

private fun Rect.align(density: Double): Rect {
    val l = floor(left * density) / density
    val t = floor(top * density) / density
    return Rect(l, t, ceil(right * density) / density - l, ceil(bottom * density) / density - t)
}

// Request damage outwards, but never enlarge a borrowed clip. Repainting a partial physical
// pixel over its old antialiased colour would blend that edge twice.
private fun Rect.wholePixels(density: Double): Rect {
    if (!(density > 0 && density.isFinite())) return this
    val l = pixel(left * density)
    val t = pixel(top * density)
    val r = pixel(right * density)
    val b = pixel(bottom * density)
    if (l == ceil(l) && t == ceil(t) && r == floor(r) && b == floor(b)) return this
    return Rect(ceil(l) / density, ceil(t) / density, (floor(r) - ceil(l)).coerceAtLeast(0.0) / density,
        (floor(b) - ceil(t)).coerceAtLeast(0.0) / density)
}

private fun SceneStyle.matches(other: SceneStyle) = this === other ||
    surface == other.surface && text == other.text && muted == other.muted && disabled == other.disabled &&
    divider == other.divider && outline == other.outline && hover == other.hover && pressed == other.pressed &&
    accent == other.accent && onAccent == other.onAccent && danger == other.danger

/** Only a request for an ink comparison can start without a known extent.
 * An explicit full repaint always wins, even when a comparison is already pending. */
internal class SurfaceDamage(
    area: Rect?, var checkLayout: Boolean, var requests: Int = 1, compareOnly: Boolean = false,
) {
    var awaitingInk = compareOnly
        private set
    var area = area?.takeIf { it.valid() }
        private set
    var layouts = 0
    var measurements = 0
    var reusedVisuals = 0

    fun include(more: Rect?) {
        if (awaitingInk) {
            awaitingInk = false
            area = more?.takeIf { it.valid() }
            return
        }
        val current = area ?: return
        area = more?.takeIf { it.valid() }?.let { current.union(it).takeIf { union -> union.valid() } }
    }

    fun request(previous: PaintTrace?): Rect? {
        if (previous == null || !previous.safe) return null
        val box = area?.intersection(previous.bounds) ?: return null
        // Antialiasing can cover the neighbouring pixel. Round the outside edges independently.
        val aligned = box.outset(1.0 / previous.density).align(previous.density)
        return previous.bounds.intersection(aligned)?.takeUnless { it == previous.bounds }
    }
}

// Both the layout viewport and the damage clip must admit the same overhanging glyphs.
// Include fallback fonts and stacked marks even in very short line boxes.
@FrameworkApi fun verticalOverhang(font: Double, lineHeight: Double) =
    (2 * font + 1 - lineHeight / 2).coerceAtLeast(0.0)

private fun Rect.inkBounds(kind: Int, size: Double): Rect {
    if (kind < PaintTrace.TEXT) return this
    val vertical = verticalOverhang(size, h)
    return Rect(x - size, y - vertical, w + 2 * size, h + 2 * vertical)
}

// A bounded comparison of geometry and ink, never a replay list. In particular we cannot keep a
// Scene, an action, a native context, images or a field's text alive for the following frame.
private class Ink(
    val area: Rect, val clip: Rect?, val color: Rgba, val kind: Int, val size: Double,
    words: String?, val curve: List<Pt>?,
) {
    private val text = words?.let { WeakReference(it) }
    private val unbounded = words?.hasUnboundedInk() == true

    fun touches(damage: Rect) = clip?.intersects(damage) != false &&
        (unbounded || damage.intersects(area.inkBounds(kind, size)))

    fun visibleIn(bounds: Rect): Rect? {
        if (unbounded) return if (clip == null) bounds else clip.intersection(bounds)
        val box = area.inkBounds(kind, size)
        return if (clip != null) clip.intersection(box) else box
    }

    fun matches(
        box: Rect, limit: Rect?, paint: Rgba, operation: Int, width: Double, words: String?, points: List<Pt>?,
    ): Boolean {
        if (area != box || clip != limit || kind != operation || size != width ||
            color != paint || curve != points) return false
        if (text == null) return words == null
        // A collected string is unknown. Equality of hashes is not evidence of equality of ink.
        val line = text.get() ?: return false
        return line == words
    }

    fun same(other: Ink) = this === other || matches(other.area, other.clip, other.color, other.kind,
        other.size, other.text?.get(), other.curve)
}

/** A range in a single successful trace. The identity holds no drawing or application objects. */
internal class InkSpan {
    var frame: Any? = null
    var start = 0
    var end = 0
}

/** The device clip never constrains hit testing, accessibility or native child placement. */
internal class PaintTrace(
    val bounds: Rect, val density: Double, private val colors: SceneStyle, val clip: Rect?,
) {
    private val ink = ArrayList<Ink>()
    private var previousInk: List<Ink>? = null
    private val identity = Any()
    private var previousIdentity: Any? = null
    val position get() = ink.size
    var reusedVisuals = 0
        private set
    private var planes: MutableList<Rect>? = null
    private var comparable = bounds.valid() && density > 0 && density.isFinite()
    private var text = false
    private var fontKey: Any? = null
    val safe get() = comparable && ink.isNotEmpty()
    private var submitted = 0
    private var skipped = 0
    var measurements = 0

    fun matches(box: Rect, scale: Double, palette: SceneStyle) =
        safe && bounds == box && density == scale && colors.matches(palette)

    // Only compare actual render targets, even if a pre-layout uses a different font context.
    fun finishText(canvas: Canvas) {
        if (text && comparable && canvas is TextMeasurementCanvas) {
            fontKey = canvas.textMeasurementKey ?: return complex()
        }
    }

    fun sameFonts(previous: PaintTrace?) =
        !text || previous?.text != true || fontKey == previous.fontKey

    // Share unchanged records, including their weak labels, without retaining a chain of frames.
    fun reuse(previous: PaintTrace?) {
        previousInk = previous?.ink
        previousIdentity = previous?.takeIf { it.matches(bounds, density, colors) }?.identity
    }

    fun remember(span: InkSpan, start: Int) {
        span.frame = if (safe && start < ink.size) identity else null
        span.start = start
        span.end = ink.size
    }

    // Only the owner of an unchanged, pure visual may reuse its records. Keep the ink in
    // declaration order so that a moved or removed neighbour still expands the dirty area.
    fun recall(span: InkSpan, layoutOnly: Boolean): Boolean {
        val old = previousInk ?: return false
        if (!safe || previousIdentity == null || span.frame !== previousIdentity ||
            span.end - span.start > MAX_INK - ink.size) return false
        if (!layoutOnly) {
            val repaint = clip ?: return false
            for (index in span.start until span.end) {
                if (old[index].touches(repaint)) return false
            }
        }
        for (index in span.start until span.end) {
            val command = old[index]
            if (command.kind >= TEXT) text = true
            ink += command
        }
        skipped += span.end - span.start
        reusedVisuals++
        return true
    }

    fun complex() {
        comparable = false
        ink.clear()
        planes = null
    }

    /** A native child can expose old pixels without producing any drawing commands itself. */
    fun placement(visible: Rect) {
        if (!comparable) return
        val boxes = planes ?: mutableListOf<Rect>().also { planes = it }
        if (boxes.size >= MAX_INK || !visible.valid()) complex() else boxes += visible
    }

    fun paint(
        box: Rect, limit: Rect?, color: Rgba, kind: Int = FILL, size: Double = 0.0,
        words: String? = null, curve: List<Pt>? = null,
    ): Boolean {
        if (words != null) text = true
        if (comparable) {
            // Replaying translucent content over the previous frame accumulates alpha. Insist on an
            // opaque base and conservatively redraw layered/transparent scenes in their entirety.
            if (color.a != 255 || !box.valid() || ink.size >= MAX_INK ||
                ink.isEmpty() && (kind != FILL || !box.covers(bounds) || limit?.covers(bounds) == false)) {
                complex()
            } else {
                val old = previousInk?.getOrNull(ink.size)
                ink += if (old != null && old.matches(box, limit, color, kind, size, words, curve)) old
                else Ink(box, limit, color, kind, size, words, curve)
            }
        }
        if (comparable && clip != null && !ink.last().touches(clip)) {
            skipped++
            return false
        }
        submitted++
        return true
    }

    /** Account for moved, added, removed and restyled siblings, including otherwise identical geometry. */
    fun extend(previous: PaintTrace?, change: SurfaceDamage) {
        if (!safe || previous == null || !previous.matches(bounds, density, colors)) {
            change.include(null)
            return
        }
        val oldPlanes = previous.planes.orEmpty()
        val newPlanes = planes.orEmpty()
        for (i in 0 until maxOf(oldPlanes.size, newPlanes.size)) {
            val old = oldPlanes.getOrNull(i)
            val next = newPlanes.getOrNull(i)
            if (old != next) {
                if (old != null) change.include(old)
                if (next != null) change.include(next)
            }
        }
        val before = previous.ink
        fun include(command: Ink) {
            command.visibleIn(bounds)?.let(change::include)
        }
        if (before.size == ink.size) {
            for (i in ink.indices) {
                if (ink[i].same(before[i])) continue
                include(before[i])
                include(ink[i])
            }
        } else {
            // An inserted focus ring or a removed row must not displace every later command.
            val common = minOf(before.size, ink.size)
            var first = 0
            while (first < common && ink[first].same(before[first])) first++
            var tail = 0
            while (tail < common - first && ink[ink.lastIndex - tail].same(before[before.lastIndex - tail])) tail++
            for (i in first until before.size - tail) include(before[i])
            for (i in first until ink.size - tail) include(ink[i])
        }
    }

    fun stats(change: SurfaceDamage, complete: Boolean): SurfacePaint {
        val area = clip ?: bounds
        val width = ceil(pixel(area.right * density)).toLong() - floor(pixel(area.left * density)).toLong()
        val height = ceil(pixel(area.bottom * density)).toLong() - floor(pixel(area.top * density)).toLong()
        return SurfacePaint(bounds, area, width * height, submitted, skipped, change.layouts, change.measurements,
            change.requests, complete, reusedVisuals, change.reusedVisuals)
    }

    companion object {
        const val FILL = 0
        const val CIRCLE = 1
        const val CURVE = 2
        const val TEXT = 4
        const val FIXED = 12 // Each face reserves three bits for centering, weight and slant.
        private const val MAX_INK = 4096
    }
}

/** Owns only value snapshots and the current host clip. Neither borrowed drawing context escapes. */
internal class SurfacePaintState {
    private class Exposure(val area: Rect?, val rectangular: Boolean)
    private var exposure: Exposure? = null
    private var pending: SurfaceDamage? = null
    private var painting: SurfaceDamage? = null
    private var displayed: PaintTrace? = null
    private var candidate: PaintTrace? = null
    private var retry = false
    private enum class Repair { NONE, QUEUED, SENT }
    private var repair = Repair.NONE
    private var beforeRequest = false
    var last: SurfacePaint? = null
        private set

    val canRetain get() = displayed?.safe == true
    val complete get() = repair == Repair.NONE

    fun submitted() {
        if (repair == Repair.QUEUED) repair = Repair.SENT
    }

    fun unwritable(): Boolean {
        displayed = null
        last = null
        return needsRepair(true)
    }

    fun request(area: Rect?, checkLayout: Boolean = false, compareOnly: Boolean = false) {
        val next = pending
        if (next == null) pending = SurfaceDamage(area, checkLayout, compareOnly = compareOnly)
        else {
            next.requests++
            if (!compareOnly) next.include(area)
            if (checkLayout) next.checkLayout = true
        }
    }

    /** A layout hint belongs to this pass, even if a callback already invalidated the next one. */
    fun expand(area: Rect?) {
        val change = painting ?: pending
        if (change != null) change.include(area)
        else if (exposure != null) {
            // Window observes scale and appearance before begin(), including unsolicited exposes.
            pending = SurfaceDamage(area, false, requests = 0)
        }
    }

    fun requested(refresh: () -> Unit): Rect? {
        val change = pending ?: return null
        val initial = change.request(displayed)
        if (!change.checkLayout || initial == null && !change.awaitingInk) return initial
        refresh()
        return pending?.request(displayed)
    }

    fun exposing(area: Rect?, rectangular: Boolean, draw: () -> Unit) {
        if (area != null && !area.valid()) return
        val previous = exposure
        exposure = Exposure(area, rectangular)
        try { draw() } finally { exposure = previous }
    }

    fun begin(queued: Boolean) {
        beforeRequest = queued
        painting = pending ?: SurfaceDamage(null, false, requests = 0, compareOnly = true)
        pending = null
        candidate = null
        retry = false
    }

    fun describe(scene: Scene, bounds: Rect, draw: () -> Unit) {
        val frame = painting
        if (frame == null) {
            val change = pending ?: return draw()
            if (!canRetain || change.area == null && !change.awaitingInk) return draw()
            val trace = PaintTrace(bounds, scene.density, scene.colors, null)
            trace.draw(scene, draw)
            trace.extend(displayed, change)
            change.layouts++
            change.measurements += trace.measurements
            change.reusedVisuals += trace.reusedVisuals
            change.checkLayout = false
            return
        }
        val host = exposure ?: return draw() // A legacy host has not promised to keep any pixels.
        // The host limits writes even for an unsolicited exposure or a pending full repaint.
        // Whether those writes form a usable baseline is decided independently below.
        val allowed = host.area
        val writable = allowed?.let { it.intersection(bounds) ?: Rect(bounds.x, bounds.y, 0.0, 0.0) }
        val clip = writable?.takeUnless { it.covers(bounds) }?.wholePixels(scene.density)
        val trace = PaintTrace(bounds, scene.density, scene.colors, clip)
        trace.draw(scene, draw, clip ?: writable)
        trace.finishText(scene.canvas)
        if (clip != null) {
            // A second edit, embedder-only layout or environment change can arrive between the
            // request and an already clipped native callback. Never publish a partial baseline
            // for a scene whose old and new ink was not covered. Repair it on the next turn.
            trace.extend(displayed, frame)
            val required = frame.request(displayed)
            retry = clip !== writable || !trace.sameFonts(displayed) ||
                !frame.awaitingInk && (required == null || !clip.outset(1e-7).covers(required))
        }
        // Bounding boxes can hide holes. A queued update has not yet reached the OS and
        // cannot be assumed to be part of an earlier native exposure.
        if (!host.rectangular || beforeRequest && allowed != null) retry = true
        candidate = trace
    }

    private fun PaintTrace.draw(scene: Scene, draw: () -> Unit, writable: Rect? = null) {
        val old = scene.paintTrace
        val canvas = scene.canvas
        if (writable != null) canvas.save()
        try {
            if (writable != null) canvas.clip(writable)
            reuse(displayed)
            scene.paintTrace = this
            draw()
        } finally {
            reuse(null)
            scene.paintTrace = old
            if (writable != null) canvas.restore()
        }
    }

    fun end(success: Boolean): Boolean {
        val frame = painting
        last = if (success && frame != null) candidate?.stats(frame, !retry) else null
        displayed = candidate?.takeIf { success && !retry && it.safe }
        painting = null
        candidate = null
        return needsRepair(success && retry)
    }

    private fun needsRepair(incomplete: Boolean): Boolean {
        // Another expose can arrive before the main loop delivers the queued request.
        // Suppress repetitions only after the host actually received one, to avoid spinning
        // while a native parent masks this view indefinitely.
        if (!incomplete) repair = Repair.NONE
        else if (repair != Repair.SENT) repair = Repair.QUEUED
        return repair == Repair.QUEUED
    }

    fun clear() {
        pending = null
        painting = null
        candidate = null
        displayed = null
        repair = Repair.NONE
        last = null
    }
}
