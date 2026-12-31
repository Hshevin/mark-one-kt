package io.github.hshevin.marki.spi

import io.github.hshevin.marki.*

/** Live view of one surface's input timeline. Only Core can advance it. */
@FrameworkApi
interface InputValidity {
    val needsLayout: Boolean
    val staleBindings: Boolean
    val staleModel: Boolean
}

@FrameworkApi val Surface.inputValidity: InputValidity get() = versions
@FrameworkApi val Surface.navigationFocus get() = keyFocus
@FrameworkApi val Surface.navigationRevision get() = keyFocusVersion
@FrameworkApi val Surface.visualFocus get() = focusedNode

/** A request can end and restart on the same field in one callback. */
@FrameworkApi interface EditIdentity
@FrameworkApi fun Surface.editIdentity(field: TextField): EditIdentity? = requestFor(field)

/** Register the native editor, padding and accessible pointer target as one operation.
 * An intersecting modal, hidden field or active native editor does not get a second hit. */
@FrameworkApi
fun Surface.placeField(
    scene: Scene, id: String, field: TextField, box: Rect, editor: Rect, style: FieldStyle, focus: () -> Unit,
) {
    val visible = namedField(scene, field, editor, style, id) ?: return
    if (editing !== field) {
        scene.shield("$id.focus", box, focus)
        scene.controls.fieldHit(field, visible, id, focus)
    }
}

/** An immutable transform and clip, safe to retain for later wheel hit testing. */
@FrameworkApi
interface InputProjection {
    fun inside(point: Pt, area: Rect): Boolean
    fun project(area: Rect, visibleOnly: Boolean = true): Rect?
}

@FrameworkApi val Scene.inputProjection: InputProjection? get() = layer
@FrameworkApi val Scene.contentSurface: Surface? get() = nativeSurface
@FrameworkApi val Scene.measuringLayout get() = layoutOnly
@FrameworkApi val Scene.recordingLayer get() = capturesLayer
@FrameworkApi val Scene.directDrawing get() = layer == null && !capturesLayer && !suspendNative
