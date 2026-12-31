package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*
import kotlin.math.round
import kotlin.math.roundToInt

private const val PICKER_HEIGHT = 344.0
private val channels = ColorInput.entries.drop(1)
private val white = Rgba(255, 255, 255)
private val shade = Rgba(190, 195, 201)

private class PickerCommands(private val host: Surface, private val picker: ColorPickerState) : InputTarget {
    override fun fieldKey(field: TextField, event: Key) = picker.fieldKey(host, field, event)
    override fun owns(field: TextField) = ColorInput.entries.any { picker.field(it) === field }
}

/** 可嵌入的 RGBA 选择器。状态保存在声明块外，确认后读取 value，取消还原草稿。 */
fun Ui.colorPicker(id: String, picker: ColorPickerState, size: Size = Size.Natural) {
    val key = ids[id]
    for (input in ColorInput.entries) {
        val name = "$key/$input"
        reserve(name, "TextField")
        registry.field(picker.field(input), name)
        if (input != ColorInput.HEX) reserve("$name.track", "Channel")
    }
    for (name in listOf("cancel", "confirm", "preview", "error")) reserve("$key/$name", "ColorPicker")
    add(Node(key, "ColorPicker", theme, size, measure = {
        Extent(356.0, PICKER_HEIGHT, 212.0)
    }, draw = { _, at, _ ->
        if (scene.acceptsInput && state.host != null) {
            val commands = PickerCommands(state.host, picker)
            bind(key, at, commands)
            for (input in ColorInput.entries) state.input.field(picker.field(input), key)
        }
        scene.paintPicker(key, at, picker, theme.palette.colors(), theme.dark, state.host, null)
    }))
}

/**
 * Paint inside the given local rectangle (recommended 356 × 344). When [onEdit] is supplied,
 * it receives the input and its clipped rectangle in host coordinates. The host owns composition,
 * selection and focus, and forwards committed text to [ColorPickerState.edit]. Otherwise a
 * Surface supplies its native editor. A plain Canvas needs no window or clipboard.
 */
fun Scene.colorPicker(
    id: String, area: Rect, picker: ColorPickerState, onEdit: ((ColorInput, Rect) -> Unit)? = null,
) {
    require(id.isNotBlank())
    paintPicker(id, area, picker, colors, colors.paper.luminance() < .5,
        if (onEdit == null) contentSurface else null, onEdit)
}

private fun Scene.paintPicker(
    id: String, area: Rect, picker: ColorPickerState, ink: Colors, dark: Boolean, host: Surface?,
    onEdit: ((ColorInput, Rect) -> Unit)?,
) {
    val session = picker.session
    val width = minOf(area.w, 480.0)
    val height = minOf(area.h, PICKER_HEIGHT)
    if (width < 1 || height < 1) return
    inside(Rect(area.x, area.y, width, height)) {
        scope("picker-$session") {
            val box = Rect(0.0, 0.0, width, height)
            shield("$id.background", box)
            if (!measuringLayout) { outlined(box, ink.paper, ink.hairline, 12.0, 1.0) }
            if (width < 150 || height < 230) {
                if (!measuringLayout) { label(DesignStrings.tooSmall.text, box, color = ink.secondary, center = true) }
                return@scope
            }
            val inset = if (width < 225) 8.0 else 14.0
            val inner = width - inset * 2
            val line = (height - 104.0) / 6
            val fieldHeight = minOf(line - 4, 32.0)
            val swatch = (inner - 10.0) / 2
            if (!measuringLayout) {
                label(DesignStrings.current.text, Rect(inset, 7.0, swatch, 20.0), 12.0, ink.secondary)
                label(DesignStrings.preview.text, Rect(inset + swatch + 10, 7.0, swatch, 20.0), 12.0, ink.secondary)
                swatch(Rect(inset, 30.0, swatch, 30.0), picker.value, ink)
                swatch(Rect(inset + swatch + 10, 30.0, swatch, 30.0), picker.draft, ink)
            }
            if (describing) describe(ControlInfo("$id/preview", Rect(inset, 7.0, inner, 53.0), DesignStrings.colorPreview.text,
                Role.STATUS, value = "RGBA " + picker.draft.toList().joinToString()))
            val hexLeft = if (inner >= 225) 96.0 else 34.0
            val hexLabel = if (inner >= 225) "#AARRGGBB" else "HEX"
            if (!measuringLayout) { label(hexLabel, Rect(inset, 68.0, hexLeft, line), 12.0, ink.secondary, strong = true) }
            val first = 68 + (line - fieldHeight) / 2
            pickerField(id, picker, ColorInput.HEX, Rect(inset + hexLeft, first, inner - hexLeft, fieldHeight),
                ink, dark, host, onEdit)
            val digits = minOf(60.0, inner * .33)
            for ((i, channel) in channels.withIndex()) {
                val y = first + line * (i + 1)
                if (!measuringLayout) { label("RGBA"[i].toString(), Rect(inset, y, 20.0, fieldHeight), 13.0, ink.text, strong = true) }
                val track = Rect(inset + 22, y, inner - digits - 32, fieldHeight)
                pickerTrack("$id/$channel.track", picker, channel, track, ink, host)
                pickerField(id, picker, channel, Rect(width - inset - digits, y, digits, fieldHeight),
                    ink, dark, host, onEdit)
            }
            val warning = when {
                picker.invalid(ColorInput.HEX) -> DesignStrings.invalidHex.text
                !picker.valid -> DesignStrings.invalidChannel.text
                else -> null
            }
            if (warning != null) {
                val at = Rect(inset, 68 + line * 5, inner, 22.0)
                if (!measuringLayout) { label(warning, at, 12.0, ink.danger) }
                if (describing) describe(ControlInfo("$id/error", at, warning, Role.STATUS))
            }
            val buttons = (inner - 8) / 2
            val row = Rect(inset, height - 10 - line, buttons, line)
            pickerButton("$id/cancel", MarkIStrings.cancel.text, row, ink, primary = false, enabled = true) {
                if (picker.session == session) picker.cancel()
            }
            pickerButton("$id/confirm", DesignStrings.confirm.text, row.translate(buttons + 8, 0.0), ink, true, picker.valid) {
                if (picker.session == session) picker.confirm()
            }
        }
    }
}

private fun Scene.pickerButton(
    id: String, name: String, at: Rect, ink: Colors, primary: Boolean, enabled: Boolean, action: () -> Unit,
) {
    if (!measuringLayout) {
        val fill = when {
            !enabled -> ink.hover
            primary -> if (active(id)) ink.strong.mix(ink.text, .1) else ink.strong
            active(id) -> ink.hover
            else -> ink.paper
        }
        outlined(at, fill, if (primary) null else ink.outline, 7.0, 1.0)
        val color = if (!enabled) ink.disabled else if (primary) ink.onStrong else ink.text
        label(name, at, 13.0, color, strong = primary, center = true)
    }
    item(id, at, name, enabled = enabled, role = Role.BUTTON, action = action)
}

private fun Scene.pickerField(
    prefix: String, picker: ColorPickerState, input: ColorInput, box: Rect, ink: Colors, dark: Boolean,
    host: Surface?, onEdit: ((ColorInput, Rect) -> Unit)?,
) {
    val id = "$prefix/$input"
    val field = picker.field(input)
    if (!measuringLayout) {
        val focus = host?.focused === field
        val edge = when {
            picker.invalid(input) -> ink.danger
            focus || active(id) -> ink.strong
            else -> ink.outline
        }
        outlined(box, ink.paper, edge, 6.0, if (focus) 2.0 else 1.0)
    }
    val edit = Rect(box.x + 6, box.y + 2, box.w - 12, box.h - 4)
    val session = picker.session
    if (host != null) {
        host.placeField(this, id, field, box, edit, FieldStyle(dark, ink.paper, ink.text)) {
            if (session == picker.session) host.focus(field, selectAll = true)
        }
    } else {
        val at = nativeClip(edit) ?: return
        if (onEdit != null && inputProjection == null) shield(id, box) {
            if (session == picker.session) onEdit(input, at)
        }
        if (describing) describe(ControlInfo(id, edit, input.title, Role.FIELD, value = field.text,
            enabled = onEdit != null && inputProjection == null)) { act, text ->
            if (session != picker.session || onEdit == null) false else when (act) {
                Act.FOCUS, Act.PRESS -> { onEdit(input, at); true }
                Act.SET_TEXT -> { if (text == null) false else { picker.edit(input, text); true } }
                else -> false
            }
        }
    }
    if (!measuringLayout) { if (host?.editing !== field) fixed(field.text, edit, 13.0, ink.text, center = input != ColorInput.HEX) }
}

private fun Scene.pickerTrack(
    id: String, picker: ColorPickerState, input: ColorInput, box: Rect, ink: Colors, host: Surface?,
) {
    val session = picker.session
    val color = picker.draft
    val rail = Rect(box.x + 8, box.centerY - 5, box.w - 16, 10.0)
    if (rail.w < 1) return
    if (!measuringLayout) {
        fill(rail.outset(1.0), ink.hairline)
        if (input == ColorInput.ALPHA) checker(rail)
        val count = (rail.w * density).roundToInt().coerceIn(2, 96)
        var x = rail.left
        for (index in 1..count) {
            val next = if (index == count) rail.right else snap(rail.left + rail.w * index / count)
            val value = (index - 1) * 255 / (count - 1)
            val tint = color.withAlpha(255).channel(input, value)
            fill(Rect(x, rail.y, next - x, rail.h), tint)
            x = next
        }
        val center = Pt(rail.x + rail.w * color.channel(input) / 255, box.centerY)
        circle(center, 8.0, if (active(id)) ink.strong else ink.text)
        circle(center, 6.5, ink.paper)
        circle(center, 4.5, color.withAlpha(255))
    }
    var undo: (() -> Unit)? = null
    val range = ControlRange(0.0, 255.0, color.channel(input).toDouble(), 1.0, Axis.HORIZONTAL)
    rangeInput(id, input.title, box, RangeInput(range,
        valueAt = { point, _ -> (((point.x - 8.0) / rail.w).coerceIn(0.0, 1.0) * 255).roundToInt().toDouble() },
        onBegin = { if (session == picker.session) undo = picker.checkpoint() },
        onCancel = {
            if (session == picker.session) undo?.invoke()
            undo = null
        },
        onCommit = { undo = null },
        onChange = { value ->
            if (session == picker.session) {
                if (host?.focused != null) host.finishText()
                if (session == picker.session && host?.closed != true)
                    picker.edit(input, value.roundToInt().toString())
            }
        },
    ))
}

private fun Scene.swatch(at: Rect, color: Rgba, ink: Colors) {
    if (measuringLayout) return
    fill(at.outset(1.0), ink.outline)
    if (color.a < 255) checker(at)
    fill(at, color)
}

private fun Scene.snap(x: Double) = if (density > 0) round((x + offset.x) * density) / density - offset.x else x

private fun Scene.checker(at: Rect) {
    fill(at, white)
    val step = if (at.h > 10) 7.5 else 5.0
    for (row in 0 until (at.h / step).roundToInt()) {
        var x = at.x + row % 2 * step
        while (x < at.right) {
            fill(Rect(x, at.y + row * step, minOf(at.right - x, step), step), shade)
            x += step * 2
        }
    }
}
