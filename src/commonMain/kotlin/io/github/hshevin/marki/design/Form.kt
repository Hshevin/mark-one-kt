package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

internal class FormInput(
    val editor: TextField, val hint: String?, val validate: (String) -> String?,
) {
    fun error() = validate(editor.text)?.takeIf { it.isNotBlank() }
}

/** Field models belong to the caller. Validators are pure and return null for valid values. */
@UiDsl
class FormScope internal constructor() {
    internal val inputs = mutableListOf<FormInput>()
    internal val extras = mutableListOf<Ui.() -> Unit>()

    /** Declare the same persistent editor on each pass. Never echo passwords in a validation error. */
    fun field(editor: TextField, hint: String? = null, validate: (String) -> String? = { null }) {
        require(editor.label.isNotBlank() && !editor.multiline) { "A form needs a named single-line TextField" }
        inputs += FormInput(editor, hint, validate)
    }

    /** Insert ordinary controls after the fields, before the primary action. */
    fun content(body: Ui.() -> Unit) { extras += body }
}

internal class FormAction(
    val id: String, val inputs: List<FormInput>, val enabled: Boolean, val submit: () -> Unit,
) : InputTarget {
    private var scope: String? = null
    private var owner: UiState? = null

    fun register(frame: ControlRegistration, box: Rect) {
        val state = frame.state
        frame.bind(id, box, this)
        owner = state
        scope = frame.scoped(null)
        for (input in inputs) state.input.field(input.editor, id)
    }

    private fun compatible(other: FormAction) = scope == other.scope && inputs.size == other.inputs.size &&
        inputs.indices.all { inputs[it].editor === other.inputs[it].editor }

    override fun detach() { owner = null }

    override fun fieldKey(field: TextField, event: Key): Boolean {
        if (event.name != "enter" || event.alt || event.shift) return false
        invoke()
        return true
    }

    fun invoke() {
        val state = owner ?: return
        if (state.input[id] !== this) return
        val host = state.host
        if (host?.closed == true || host?.inputValidity?.staleModel == true || !enabled || state.popup != null) return
        val invalid = inputs.firstOrNull { it.error() != null }
        if (invalid != null) {
            host?.focus(invalid.editor, selectAll = true)
            return
        }
        if (host?.focused != null) host.finishText()
        // A field's onEnd may replace the entire form or open a different dialog.
        if (host?.closed == true || host?.focused != null || host?.inputValidity?.staleModel == true) return
        host?.refreshActions()
        // A synchronous input layout may have committed a different set of form actions.
        val current = state.input[id] as? FormAction ?: return
        if (current.enabled && current.compatible(this) && state.popup == null &&
            current.inputs.none { it.error() != null }) {
            current.submit()
            state.invalidate()
        }
    }
}

/** 把已有的单行原生字段组成表单。显示校验提示，提交按钮和字段回车都重新检查当前对象。 */
fun Ui.form(
    id: String, title: String, submitLabel: String = MarkIStrings.save.text, enabled: Boolean = true, subject: String? = null,
    size: Size = Size.Natural, onSubmit: () -> Unit, content: FormScope.() -> Unit,
) {
    require(title.isNotBlank() && submitLabel.isNotBlank())
    registry.recording?.restrict(RegionPolicy.REDECLARE)
    val form = FormScope().apply(content)
    val action = FormAction(ids[id], form.inputs, enabled, onSubmit)
    val node = Node(action.id, "Form", theme, size,
        Group(Axis.VERTICAL, Align.STRETCH, theme.space.sm, theme.space.md, panel = true))
    node.register = { _, box -> action.register(this, box) }
    if (subject != null) node.layer = GroupLayer(MotionPose.Identity, subject = subject)
    add(node)
    child(node).idScope(id) {
        title("title", title, style = theme.type.heading)
        var valid = true
        idScope("fields") {
            for (input in form.inputs) {
                val field = input.editor
                idScope(field.id) {
                    val error = input.error()
                    if (error != null) valid = false
                    text("label", field.label)
                    idScope("value") { textField(field) }
                    if (error != null) text("error", error, tone = Tone.DANGER)
                    else if (!input.hint.isNullOrBlank()) text("hint", input.hint, tone = Tone.MUTED)
                }
            }
        }
        if (form.extras.isNotEmpty()) idScope("extra") { for (extra in form.extras) extra() }
        button("submit", submitLabel, ButtonStyle.PRIMARY, enabled = enabled && valid, action = action::invoke)
    }
}
