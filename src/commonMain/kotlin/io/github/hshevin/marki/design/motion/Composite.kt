package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.math.ceil
import kotlin.math.sqrt

internal fun Frame.composite(node: Node, layer: GroupLayer, draw: () -> Unit) {
    if (layer.pose.hidden || node.bounds.w <= 0 || node.bounds.h <= 0) return
    val editor = state.host?.focused
    // A native editor and its candidate window are separate surfaces. Keep the live
    // field attached and preserve its IME session. Translation still moves its real box.
    val pose = if (!layer.exiting && editor != null && node.ownsEditor(editor, state))
        MotionPose(x = layer.pose.x, y = layer.pose.y) else layer.pose
    if (pose.x != 0.0 || pose.y != 0.0) node.arrange(node.bounds.translate(pose.x, pose.y))
    val box = node.bounds
    val transform = pose.around(box)
    val slot = layer.slot
    if (layer.exiting) {
        val image = slot?.pixels ?: return
        if (!scene.layoutOnly && scene.supportsDrawing)
            scene.compositeImage(image, box, checkNotNull(slot.sourceRect), pose.opacity, transform)
        return
    }
    fun content() {
        val suspended = scene.suspendNative
        val captured = scene.capturesLayer
        scene.suspendNative = suspended || transform != null || pose.opacity != 1.0
        scene.capturesLayer = captured || slot != null
        try {
            if (layer.subject == null) draw() else scene.scope(layer.subject, draw)
        } finally {
            scene.suspendNative = suspended
            scene.capturesLayer = captured
        }
    }
    if (scene.layoutOnly || !scene.supportsDrawing || (slot == null && transform == null && pose.opacity == 1.0)) {
        // Input-only passes update geometry but never overwrite the last completed image.
        scene.canvas.save()
        try {
            scene.canvas.clip(box)
            scene.groupLayer(box, if (scene.layoutOnly) transform else null, null, ::content)
        } finally { scene.canvas.restore() }
        return
    }

    // Cap each opt-in layer independently. Very large logical panels use fewer backing
    // pixels per unit, while layout, pointer and accessibility coordinates stay logical.
    val density = minOf(scene.density, MAX_IMAGE_SIDE / maxOf(box.w, box.h),
        sqrt((MAX_IMAGE_PIXELS / 4.0) / box.w / box.h))
    val width = ceil(box.w * density).toInt().coerceAtMost(MAX_IMAGE_SIDE)
    val height = ceil(box.h * density).toInt().coerceAtMost(MAX_IMAGE_SIDE)
    if (!validImageSize(width, height) || density.toFloat() <= 0f) return
    val source = Rect(0.0, 0.0, minOf(width.toDouble(), box.w * density), minOf(height.toDouble(), box.h * density))
    val next = offscreen(width, height, density) { canvas ->
        canvas.translate(-box.x, -box.y)
        scene.groupLayer(box, transform, canvas, ::content)
    }
    var retained = false
    try {
        scene.compositeImage(next, box, source, pose.opacity, transform)
        if (slot != null && state.host?.closed != true) {
            slot.publish(node, next, source)
            retained = true
        }
    } finally { if (!retained) next.close() }
}

private fun Scene.compositeImage(
    bitmap: RasterImage, box: Rect, source: Rect, opacity: Double, transform: Affine?,
) {
    if (transform == null) image(bitmap, box, source, opacity)
    else transformed(transform) { image(bitmap, box, source, opacity) }
}
