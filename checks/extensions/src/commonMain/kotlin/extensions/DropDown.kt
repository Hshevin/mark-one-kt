package extensions

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*

data class Choice(val id: String, val label: String, val enabled: Boolean = true)

/** The application decides selection and navigation. The framework places the popup
 * and handles focus, hit testing, clipping, dismissal and accessibility actions. */
fun Ui.dropDown(
    id: String, label: String, choices: List<Choice>, value: String, subject: String,
    enabled: Boolean = true, select: (String) -> Unit,
) {
    require(label.isNotBlank() && choices.all { it.id.isNotBlank() && it.label.isNotBlank() })
    require(choices.distinctBy { it.id }.size == choices.size)
    val current = choices.single { it.id == value }
    val enabledChoices = choices.filter { it.enabled }
    val prefix = ids[id]
    fun entries() = choices.map { choice ->
        MenuEntry("$prefix/${choice.id}", choice.label, checked = choice.id == value, enabled = choice.enabled) {
            select(choice.id)
        }
    }

    control(id, "$label · ${current.label}", subject = subject, enabled = enabled && enabledChoices.isNotEmpty(),
        measure = {
            val natural = textWidth(label, theme.type.caption) +
                choices.maxOf { textWidth(it.label, theme.type.label) } + theme.icons.size + theme.space.md * 4
            val height = if ((width ?: natural) < natural)
                theme.type.caption.lineHeight + theme.type.label.lineHeight + 2 * theme.space.sm
            else theme.sizes.row
            ControlSize(natural, height, minOf(natural, 104.0))
        },
        onPress = { openMenu(entries()) },
        onKey = { key ->
            when {
                key.command || key.control || key.alt || key.shift -> false
                key.name == "down" || key.name == "up" -> { openMenu(entries()); true }
                key.name == "home" -> { select(enabledChoices.first().id); true }
                key.name == "end" -> { select(enabledChoices.last().id); true }
                else -> false
            }
        },
    ) {
        val colors = theme.palette
        val paint = colors.button(ButtonStyle.SECONDARY, state.copy(selected = menuOpen))
        val fill = paint.fill ?: background
        panel(bounds, fill, paint.focus ?: paint.border,
            width = if (state.focused) theme.shape.focus else theme.shape.border)
        val pad = theme.space.md
        val arrow = theme.icons.size
        val w = (bounds.w - 3 * pad - arrow).coerceAtLeast(0.0)
        val twoLines = bounds.h > theme.sizes.row
        val caption = if (twoLines) Rect(pad, theme.space.sm, w, theme.type.caption.lineHeight)
            else Rect(pad, 0.0, .42 * w, bounds.h)
        val option = if (twoLines) Rect(pad, caption.bottom, w, theme.type.label.lineHeight)
            else Rect(caption.right + pad, 0.0, (w - caption.w - pad).coerceAtLeast(0.0), bounds.h)
        text(label, caption, theme.type.caption, if (state.enabled) colors.muted else colors.disabled, fill)
        text(current.label, option, theme.type.label, paint.ink, fill)
        icon(Icon.DOWN, Rect(bounds.right - pad - arrow, 0.0, arrow, bounds.h), paint.ink)
    }
}
