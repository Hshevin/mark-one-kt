package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

internal fun List<MenuEntry>.menuSnapshot() = toList().also { items ->
    require(items.isNotEmpty() && items.all { it.id.isNotBlank() && it.label.isNotBlank() } &&
        items.distinctBy { it.id }.size == items.size) { "Give menu items distinct IDs and names" }
}

/** A context click can be a point. Rect.intersection intentionally excludes zero area. */
internal fun Rect.popupAnchorIn(area: Rect): Rect? {
    if (w < 0 || h < 0 || !x.isFinite() || !y.isFinite() || !right.isFinite() || !bottom.isFinite()) return null
    return if (w == 0.0 && h == 0.0) takeIf { area.contains(topLeft) } else intersection(area)
}

internal class Popup(
    private val state: UiState, val id: String, var name: String, val subject: String?,
    entries: List<MenuEntry>, val surfaceAnchor: Rect? = null,
) : InputLayer {
    val scope = state.input.scope
    val menu = state.binding.menu(entries) { state.choose(this, it) }
    var anchor: Rect? = null
    fun dismiss() = state.dismiss(this)
    override fun escape(): Boolean {
        dismiss()
        state.invalidate()
        return true
    }
    override fun key(event: Key): Boolean {
        if (event.name != "escape" && (event.command || event.control || event.alt)) {
            escape()
            return false
        }
        if (!state.menuOpen) return if (event.name == "escape") escape() else true
        return menu.key(event, ::dismiss, state::invalidate)
    }
    override fun wheel(delta: Double) { if (menu.scroll(delta)) state.invalidate() }
}

internal fun Frame.anchorPopup(at: Rect) {
    val clip = scene.nativeClip(at) ?: return
    val offset = scene.offset
    val mapping = scene.inputProjection
    val anchor = if (mapping == null) clip else mapping.project(clip) ?: return
    state.popup?.anchor = anchor.translate(-offset.x, -offset.y)
}

/** 普通操作默认次按钮。主要操作用 PRIMARY，破坏性操作用 DANGER 并传 subject 绑定目标。 */
fun Ui.button(
    id: String, label: String, style: ButtonStyle = ButtonStyle.SECONDARY, enabled: Boolean = true,
    selected: Boolean = false, icon: Icon? = null, hint: String? = null, subject: String? = null,
    size: Size = Size.Natural, action: () -> Unit,
) = actionButton(id, "Button", label, label, icon, style, enabled, selected, hint, subject, size, action)

/** 纯图标操作必须有可读名称，默认也将名称用作悬停提示。 */
fun Ui.iconButton(
    id: String, icon: Icon, name: String, style: ButtonStyle = ButtonStyle.QUIET, enabled: Boolean = true,
    selected: Boolean = false, hint: String? = name, subject: String? = null, size: Size = Size.Natural,
    action: () -> Unit,
) = actionButton(id, "IconButton", "", name, icon, style, enabled, selected, hint, subject, size, action)

/** 每次打开时创建菜单项。菜单沿用 MenuState 的方向键、Esc、焦点与滚动。 */
fun Ui.menuButton(
    id: String, label: String, enabled: Boolean = true, size: Size = Size.Natural, entries: () -> List<MenuEntry>,
) = actionButton(id, "MenuButton", label, label, Icon.DOWN, ButtonStyle.SECONDARY, enabled, false,
    null, null, size, {}, entries)

private fun Ui.actionButton(
    local: String, component: String, label: String, name: String, icon: Icon?, style: ButtonStyle,
    enabled: Boolean, selected: Boolean, hint: String?, subject: String?, size: Size, action: () -> Unit,
    menu: (() -> List<MenuEntry>)? = null,
) {
    val face = theme.type.label
    val glyph = if (icon == null) 0.0 else theme.icons.size
    val pad = if (label.isEmpty()) 0.0 else theme.space.md
    val gap = if (icon != null && label.isNotEmpty()) theme.space.sm else 0.0
    var advance = 0.0
    val saved = rememberInk()
    val skin = ControlSkin(component, if (label.isEmpty()) InkBounds.icon else InkBounds.button, label.hasUnboundedInk())
    control(skin, local, name, Role.BUTTON, enabled, selected, hint, subject, size, measure = {
        advance = textWidth(label, face)
        ControlSize(maxOf(theme.sizes.control, advance + 2 * pad + glyph + gap),
            maxOf(theme.sizes.control, face.lineHeight, glyph))
    }, onPress = {
        if (menu == null) action() else menu().takeUnless { it.isEmpty() }?.let(::openMenu)
    }) {
        val at = bounds
        val paint = buttonPaint(style, state.selected || menuOpen)
        visual(saved, paint, advance) {
            val fill = paint.fill ?: background
            if (paint.fill != null || paint.border != null || paint.focus != null) {
                val shape = theme.shape
                panel(at, fill, paint.border, shape.corner, shape.border)
                if (paint.focus != null) {
                    // Leave room for the existing Controls ring, even on an accent-filled button.
                    val inset = maxOf(1.0, shape.focus)
                    panel(at.outset(-inset), fill, paint.focus, (shape.corner - inset).coerceAtLeast(0.0), shape.focus)
                }
            }
            val width = (at.w - 2 * pad - glyph - gap).coerceAtLeast(0.0)
            val textWidth = minOf(advance, width)
            val start = at.centerX - (textWidth + glyph + gap) / 2
            val trailing = menu != null
            if (icon != null) {
                val left = if (trailing) start + textWidth + gap else start
                icon(icon, Rect(left, at.y, glyph, at.h), paint.ink, theme.icons)
            }
            if (label.isNotEmpty()) {
                val left = if (trailing) start else start + glyph + gap
                text(label, Rect(left, at.y, textWidth, at.h), face, paint.ink, fill, Overflow.ERROR, center = true)
            }
        }
    }
}

/** 开关使用 CHECK_BOX 语义。checked 由宿主提供，回调只提交下一值。 */
fun Ui.switch(
    id: String, label: String, checked: Boolean, enabled: Boolean = true, subject: String? = null,
    size: Size = Size.Natural, onChange: (Boolean) -> Unit,
) {
    val sizes = theme.sizes
    val face = theme.type.body
    val gap = theme.space.md
    val pad = theme.space.sm
    val reserve = 2 * pad + sizes.track + gap
    val saved = rememberInk()
    val skin = ControlSkin("Switch", InkBounds.toggle, label.hasUnboundedInk())
    control(skin, id, label, Role.CHECK_BOX, enabled, checked, label, subject, size, measure = {
        val preferred = textWidth(label, face) + reserve
        ControlSize(preferred, maxOf(sizes.row, face.lineHeight), minOf(preferred, reserve + face.size * 3))
    }, onPress = { onChange(!checked) }) {
        val at = bounds
        val colors = theme.palette
        val paint = buttonPaint(ButtonStyle.QUIET, selected = false)
        val duration = if (theme.motion.reduced || !enabled) 0 else theme.motion.toggleMs
        val progress = fraction(checked, duration)
        visual(saved, paint, progress) {
            val fill = paint.fill ?: background
            if (paint.fill != null || paint.focus != null) {
                panel(at, fill, paint.focus, theme.shape.corner, theme.shape.focus)
            }
            val box = Rect(at.x + pad, at.y, (at.w - reserve).coerceAtLeast(0.0), at.h)
            text(label, box, face, paint.ink, fill)
            val h = sizes.thumb + 4
            val track = Rect(at.right - pad - sizes.track, at.centerY - h / 2, sizes.track, h)
            val rail = if (enabled) colors.muted.mix(colors.accent, progress) else colors.divider
            val knob = if (enabled) colors.surface.mix(colors.onAccent, progress) else colors.surface
            fill(track, rail, h / 2)
            val x = track.x + 2 + (track.w - sizes.thumb - 4) * progress
            fill(Rect(x, track.y + 2, sizes.thumb, sizes.thumb), knob, sizes.thumb / 2)
        }
    }
}
