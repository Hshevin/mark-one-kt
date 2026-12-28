package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** Exit draws the last completed layer. Application callbacks and nodes live for one paint only. */
internal class Visibility : MotionTrack() {
    private var subject: String? = null
    private var shown: Boolean? = null
    private var start = 0L
    private var source = MotionPose.Identity
    private var effect: MotionEffect? = null
    var last: Extent? = null
        private set
    var pixels: RasterImage? = null
        private set
    var sourceRect: Rect? = null
        private set

    private fun sample(now: Long): MotionPose {
        val animation = effect ?: return MotionPose.Identity
        val elapsed = (now - start).coerceAtLeast(0L)
        if (elapsed >= animation.durationMs) effect = null
        return animation.pose(elapsed.toDouble(), source)
    }

    fun resolve(
        timeline: Timeline, visible: Boolean, enter: MotionEffect, exit: MotionEffect,
        initially: Boolean, subject: String?,
    ): MotionPose? {
        if (this.subject != subject) {
            dispose()
            this.subject = subject
        }
        var pose = sample(timeline.now)
        if (visible != shown) {
            if (visible && (shown != null || initially)) {
                source = if (effect == null) enter.outside else pose
                effect = enter
            } else if (!visible && last != null) {
                source = pose
                effect = exit
            } else effect = null
            shown = visible
            start = timeline.now
            pose = sample(start)
        }
        if (effect != null) timeline.running = true
        else if (!visible) {
            releasePixels()
            return null
        }
        return pose
    }

    fun publish(node: Node, image: RasterImage, source: Rect) {
        pixels?.close()
        pixels = image
        sourceRect = source
        last = Extent(node.preferred, node.bounds.h, node.minimum)
    }

    private fun releasePixels() {
        pixels?.close()
        pixels = null
        sourceRect = null
        last = null
    }

    override fun dispose() {
        releasePixels()
        shown = null
        effect = null
    }
}

internal class GroupLayer(
    val pose: MotionPose, val slot: Visibility? = null, val exiting: Boolean = false, val subject: String? = null,
)

internal class LayoutMotion(val timeline: Timeline, val spec: MotionSpec) {
    fun place(node: Node, scene: Scene, offset: Double) {
        // Page scrolling already moves each child. Animate in document, not viewport, coordinates.
        val target = node.bounds.translate(0.0, offset)
        val at = timeline.transition("layout/" + node.id, target, spec) { a, b, t ->
            fun mix(from: Double, to: Double) = from + (to - from) * t
            Rect(mix(a.x, b.x), mix(a.y, b.y), mix(a.w, b.w).coerceAtLeast(0.0), mix(a.h, b.h).coerceAtLeast(0.0))
        }
        if (at == target) return
        if (at.w != target.w) node.reflow(scene, at.w)
        node.arrange(at.translate(0.0, -offset))
    }
}
