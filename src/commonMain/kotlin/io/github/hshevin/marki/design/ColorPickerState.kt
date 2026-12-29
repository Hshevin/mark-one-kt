package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** The five editable values in a [ColorPickerState]. */
enum class ColorInput(private val resource: LocalizedString) {
    HEX(DesignStrings.hex), RED(DesignStrings.red), GREEN(DesignStrings.green),
    BLUE(DesignStrings.blue), ALPHA(DesignStrings.alpha);
    internal val title get() = resource.text
}

/**
 * Keep one per mounted picker, on the UI thread. [value] is committed, [draft] is the last
 * valid preview. Invalid input stays editable and disables [confirm]. Call [reset] for a new
 * subject. No drawing, focus change or pointer release commits a color.
 */
class ColorPickerState(
    initial: Rgba,
    private val onPreview: (Rgba) -> Unit = {},
    private val onCancel: () -> Unit = {},
    private val onConfirm: (Rgba) -> Unit = {},
) {
    companion object {
        private var serial = 0L
    }

    var value = initial.checked()
        private set
    var draft = value
        private set
    internal var session = ++serial
        private set
    private var writing = false
    private var editors = fields()
    private val errors = mutableSetOf<ColorInput>()
    val valid get() = errors.isEmpty()
    fun invalid(input: ColorInput) = input in errors
    fun text(input: ColorInput) = field(input).text
    internal fun field(input: ColorInput) = editors[input.ordinal]

    private fun fields() = ColorInput.entries.map { input ->
        val token = session
        TextField("picker.$token.$input", input.title, draft.display(input),
            onSubmit = { if (token == session) confirm() }) {
            if (!writing && token == session) changed(input, it)
        }.withLabel { input.title }
    }

    /** Start a new edit, retiring callbacks of the previous subject without emitting events. */
    fun reset(color: Rgba) {
        value = color.checked()
        draft = color
        session = ++serial
        errors.clear()
        editors = fields()
    }

    /** Replace the whole draft, for example when the host chooses one of its own swatches. */
    fun preview(color: Rgba) {
        color.checked()
        errors.clear()
        publish(color)
    }

    /** Feed confirmed single-line text from a host editor. RGB preserves alpha, eight digits
     * follow [Rgba.fromHex] (#AARRGGBB). A false result leaves the invalid text in the field. */
    fun edit(input: ColorInput, text: String): Boolean {
        field(input).update(text)
        return !invalid(input)
    }

    private fun changed(input: ColorInput, text: String) {
        val raw = text.trim()
        val next = if (input == ColorInput.HEX) {
            val digits = raw.removePrefix("#")
            val rgb = if ((digits.length == 6 || digits.length == 8) && digits.all {
                    it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
                }) Rgba.fromHex(digits) else null
            if (rgb != null) errors.removeAll { it != ColorInput.ALPHA || digits.length == 8 }
            if (digits.length == 6) rgb?.withAlpha(draft.a) else rgb
        } else {
            raw.takeIf { it.length in 1..3 && it.all { digit -> digit in '0'..'9' } }
                ?.toIntOrNull()?.takeIf { it <= 255 }?.let { draft.channel(input, it) }
        }
        if (next == null) {
            errors += input
            return
        }
        errors -= input
        publish(next, input)
    }

    private fun publish(next: Rgba, source: ColorInput? = null, restore: List<String>? = null) {
        val changed = next != draft
        draft = next
        writing = true
        try {
            for (input in ColorInput.entries) {
                if (restore != null) field(input).update(restore[input.ordinal])
                else if (input != source && input !in errors) field(input).update(next.display(input))
            }
        } finally { writing = false }
        if (changed) onPreview(next)
    }

    /** Stop a channel gesture without discarding earlier edits (including incomplete text). */
    internal fun checkpoint(): () -> Unit {
        val token = session
        val before = draft
        val fields = editors.map { it.text }
        val invalid = errors.toList()
        return {
            if (token == session) {
                errors.clear()
                errors.addAll(invalid)
                publish(before, restore = fields)
            }
        }
    }

    fun confirm(): Boolean {
        if (!valid) return false
        reset(draft)
        onConfirm(value)
        return true
    }

    fun cancel() {
        val changed = draft != value
        reset(value)
        if (changed) onPreview(value)
        onCancel()
    }

    /** For a raw Scene attached to a Surface. A UiState already forwards this command. */
    fun fieldKey(host: Surface, field: TextField, event: Key): Boolean {
        if (event.name != "escape" || host.editing !== field || field !in editors) return false
        if (host.inputValidity.staleModel) return true
        val token = session
        host.finishText()
        if (!host.closed && !host.inputValidity.staleModel && token == session) cancel()
        return true
    }

    /** Forward only while the picker owns keyboard input, after composition and drag handling. */
    fun key(event: Key): Boolean {
        if (event.command || event.alt || event.control || event.shift) return false
        when (event.name) {
            "escape" -> cancel()
            "enter" -> confirm()
            else -> return false
        }
        return true
    }
}

private fun Rgba.checked() = apply { require(toList().all { it in 0..255 }) { "Expected RGBA channels in 0..255" } }

internal fun Rgba.channel(input: ColorInput) = when (input) {
    ColorInput.RED -> r
    ColorInput.GREEN -> g
    ColorInput.BLUE -> b
    ColorInput.ALPHA -> a
    ColorInput.HEX -> error("HEX is not a single channel")
}

internal fun Rgba.channel(input: ColorInput, n: Int) = when (input) {
    ColorInput.RED -> copy(r = n)
    ColorInput.GREEN -> copy(g = n)
    ColorInput.BLUE -> copy(b = n)
    ColorInput.ALPHA -> copy(a = n)
    ColorInput.HEX -> error("HEX is not a single channel")
}

private fun Rgba.display(input: ColorInput) = if (input == ColorInput.HEX)
    "#" + toArgb().toUInt().toString(16).padStart(8, '0').uppercase() else channel(input).toString()
