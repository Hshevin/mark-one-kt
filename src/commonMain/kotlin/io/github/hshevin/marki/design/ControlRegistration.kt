package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** A control registers its input before a painter can run. Neither callback
 * can get the other's capabilities or keep a borrowed scene. */
@FrameDsl
internal class ControlRegistration(private val frame: Frame) {
    private val scene get() = frame.scene
    val state get() = frame.state
    val port get() = frame.port
    val describing get() = scene.describing
    fun scoped(subject: String?) = scene.scoped(subject)
    fun bind(id: String, at: Rect, target: InputTarget, subject: String? = null) = frame.bind(id, at, target, subject)
    fun describe(info: ControlInfo) = scene.describe(info)

    fun action(
        entry: ControlEntry, at: Rect, name: String, selected: Boolean,
        hint: String?, member: CollectionMember?, onPress: ControlAction.() -> Unit,
        onKey: (ControlAction.(Key) -> Boolean)?, onWheel: ((Double, Double) -> Boolean)?,
    ) {
        if (!scene.acceptsInput || scene.nativeClip(at) == null) return
        val key = entry.id
        val subject = entry.subject
        val role = checkNotNull(entry.role)
        val enabled = entry.enabled
        val input = if (enabled && state.input.collecting)
            ControlInput(state, key, scoped(subject), name, role, onPress, onKey, onWheel) else null
        if (input != null) bind(key, at, input, subject)
        val viewport = port.takeIf { it.outer != null && scene.inputProjection == null }
        scene.item(key, at, name, selected, enabled, member?.parent, member?.index ?: -1, member?.count ?: 0,
            subject = subject, role = role, hint = hint,
            onFocus = input?.let { target -> { target.focus(viewport, at) } }) { input?.press() }
    }

    fun range(key: String, name: String, at: Rect, input: RangeInput, enabled: Boolean, subject: String?, hint: String?) =
        scene.rangeInput(key, name, at, input, enabled, subject, hint)

    val origin get() = scene.offset

    fun preview(
        id: String, name: String, at: Rect, subject: String, cancel: () -> Unit, finish: () -> Unit,
        resizeAxis: Axis? = null, reset: (() -> Unit)? = null, move: (Pt) -> Unit,
    ) = scene.scope(subject) {
        scene.previewGesture(id, at, name, cancel, finish, resizeAxis, reset, move)
    }

    fun splitter(
        id: String, name: String, at: Rect, subject: String, values: ControlRange,
        position: () -> Double, change: (Double) -> Unit,
    ) = scene.scope(subject) {
        scene.focusableSplitter(id, name, at, values, position, change)
    }

    fun editor(id: String, field: TextField, at: Rect, edit: Rect, style: FieldStyle) {
        val host = state.host
        if (host != null) host.placeField(scene, id, field, at, edit, style) { host.focus(field) }
        else if (describing) describe(ControlInfo(id, edit, field.label, Role.FIELD,
            readOnly = field.readOnly, password = field.password, multiline = field.multiline))
    }
}
