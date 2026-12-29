package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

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
) {
    var scope: String? = null
    var owner: UiState? = null
    fun compatible(other: FormAction) = scope == other.scope && inputs.size == other.inputs.size &&
        inputs.indices.all { inputs[it].editor === other.inputs[it].editor }
    fun invoke() { owner?.forms?.submit(this) }
}

internal class Forms(private val state: UiState) {
    private val actions = mutableMapOf<String, FormAction>()
    val present get() = actions.isNotEmpty()

    fun bind(action: FormAction, scope: String?) {
        actions[action.id] = action
        action.scope = scope
        action.owner = state
    }

    fun clear() {
        if (actions.isEmpty()) return
        for (action in actions.values) action.owner = null
        actions.clear()
    }

    private fun owner(field: TextField) = actions.values.firstOrNull { form -> form.inputs.any { it.editor === field } }

    fun contains(field: TextField) = owner(field) != null

    fun enter(field: TextField): Boolean {
        val action = owner(field) ?: return false
        submit(action)
        return true
    }

    fun submit(action: FormAction) {
        val host = state.host
        if (host?.closed == true || host?.staleModel == true || !action.enabled || state.popup != null) return
        val invalid = action.inputs.firstOrNull { it.error() != null }
        if (invalid != null) {
            host?.focus(invalid.editor, selectAll = true)
            return
        }
        if (host?.focused != null) host.finishText()
        // A field's onEnd may replace the entire form or open a different dialog.
        if (host?.closed == true || host?.focused != null || host?.staleModel == true) return
        if (host?.relayout != null) host.refreshActions()
        // A synchronous input layout may have committed a different set of form actions.
        val current = state.forms.actions[action.id] ?: return
        if (current.enabled && current.compatible(action) && state.popup == null &&
            current.inputs.none { it.error() != null }) {
            current.submit()
            state.invalidate()
        }
    }
}

/** 把已有的单行原生字段组成表单。显示校验提示，提交按钮和字段回车都重新检查当前对象。 */
fun Ui.form(
    id: String, title: String, submitLabel: String = "保存", enabled: Boolean = true, subject: String? = null,
    size: Size = Size.Natural, onSubmit: () -> Unit, content: FormScope.() -> Unit,
) {
    require(title.isNotBlank() && submitLabel.isNotBlank())
    registry.recording?.restrict(RegionPolicy.REDECLARE)
    val form = FormScope().apply(content)
    val action = FormAction(ids[id], form.inputs, enabled, onSubmit)
    val node = Node(action.id, "Form", theme, size,
        Group(Axis.VERTICAL, Align.STRETCH, theme.space.sm, theme.space.md, panel = true))
    node.form = action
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
