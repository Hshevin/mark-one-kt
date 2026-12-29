package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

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
        if (!scene.measuringLayout && scene.supportsDrawing)
            scene.paintBitmap(image, box, checkNotNull(slot.sourceRect), pose.opacity, transform)
        return
    }
    val retain: ((RasterImage, Rect) -> Boolean)? = if (slot == null) null else { image, source ->
        if (state.host?.closed == true) false
        else {
            slot.publish(node, image, source)
            true
        }
    }
    scene.paintGroup(box, transform, pose.opacity, retain) {
        if (layer.subject == null) draw() else scene.scope(layer.subject, draw)
    }
}
