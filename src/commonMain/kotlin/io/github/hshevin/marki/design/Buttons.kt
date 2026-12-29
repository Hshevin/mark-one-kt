package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

internal class Popup(
    val id: String, val name: String, val subject: String?, val menu: MenuState,
    private val dismiss: () -> Unit, private val invalidate: () -> Unit,
) : InputLayer {
    var anchor: Rect? = null
    override fun escape(): Boolean {
        dismiss()
        invalidate()
        return true
    }
    override fun key(event: Key): Boolean {
        if (event.name != "escape" && (event.command || event.control || event.alt)) {
            escape()
            return false
        }
        return menu.key(event, dismiss, invalidate)
    }
    override fun wheel(delta: Double) { if (menu.scroll(delta)) invalidate() }
}

internal fun Frame.anchorPopup(at: Rect) {
    val clip = scene.nativeClip(at) ?: return
    val offset = scene.offset
    val mapping = scene.layer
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
    val id = ids[local]
    val face = theme.type.label
    val glyph = if (icon == null) 0.0 else theme.icons.size
    val pad = if (label.isEmpty()) 0.0 else theme.space.md
    val gap = if (icon != null && label.isNotEmpty()) theme.space.sm else 0.0
    var advance = 0.0
    val saved = rememberInk()
    add(Node(id, component, theme, size, ink = if (label.isEmpty()) InkBounds.icon else InkBounds.button,
        unboundedInk = label.hasUnboundedInk(), measure = { scene ->
        advance = scene.measure(label, face)
        Extent(maxOf(theme.sizes.control, advance + 2 * pad + glyph + gap),
            maxOf(theme.sizes.control, face.lineHeight, glyph))
    }, draw = { _, at, background ->
        val owner = state
        val menuScope = if (menu == null) null else scene.scoped(subject)
        val open = menu != null && owner.popup?.let { it.id == id && it.subject == menuScope } == true
        if (open && enabled) anchorPopup(at)
        val control = control(id, enabled, selected || open, Role.BUTTON, subject)
        val paint = animatedPaint(id, theme, style, control, background)
        visual(saved, at, background, paint, advance) {
            val fill = paint.fill ?: background
            if (paint.fill != null || paint.border != null || paint.focus != null) {
                val shape = theme.shape
                scene.outlined(at, fill, paint.border, shape.corner, shape.border)
                if (paint.focus != null) {
                    // Leave room for the existing Controls ring, even on an accent-filled button.
                    val inset = maxOf(1.0, shape.focus)
                    scene.outlined(at.outset(-inset), fill, paint.focus, (shape.corner - inset).coerceAtLeast(0.0), shape.focus)
                }
            }
            val width = (at.w - 2 * pad - glyph - gap).coerceAtLeast(0.0)
            val textWidth = minOf(advance, width)
            val start = at.centerX - (textWidth + glyph + gap) / 2
            val trailing = menu != null
            if (icon != null) {
                val left = if (trailing) start + textWidth + gap else start
                scene.icon(icon, Rect(left, at.y, glyph, at.h), paint.ink, theme.icons)
            }
            if (label.isNotEmpty()) {
                val left = if (trailing) start else start + glyph + gap
                label(id, label, Rect(left, at.y, textWidth, at.h), face, paint.ink, fill, enabled = enabled, center = true)
            }
        }
        scene.item(id, at, name, selected, enabled, role = Role.BUTTON, hint = hint, subject = subject) {
            if (menu != null) owner.open(id, name, menuScope, menu())
            else {
                action()
                owner.invalidate()
            }
        }
    }))
}

/** 开关使用 CHECK_BOX 语义。checked 由宿主提供，回调只提交下一值。 */
fun Ui.switch(
    id: String, label: String, checked: Boolean, enabled: Boolean = true, subject: String? = null,
    size: Size = Size.Natural, onChange: (Boolean) -> Unit,
) {
    val key = ids[id]
    val sizes = theme.sizes
    val face = theme.type.body
    val gap = theme.space.md
    val pad = theme.space.sm
    val reserve = 2 * pad + sizes.track + gap
    val saved = rememberInk()
    add(Node(key, "Switch", theme, size, ink = InkBounds.toggle,
        unboundedInk = label.hasUnboundedInk(), measure = { scene ->
        Extent(scene.measure(label, face) + reserve, maxOf(sizes.row, face.lineHeight), reserve + face.size * 3)
    }, draw = { _, at, background ->
        val owner = state
        val control = control(key, enabled, checked, Role.CHECK_BOX, subject)
        val colors = theme.palette
        val paint = animatedPaint(key, theme, ButtonStyle.QUIET, control.copy(selected = false), background)
        val duration = if (theme.motion.reduced || !enabled) 0 else theme.motion.toggleMs
        val progress = owner.transitions?.fraction("$key/toggle", checked, duration) ?: if (checked) 1.0 else 0.0
        visual(saved, at, background, paint, progress) {
            val fill = paint.fill ?: background
            if (paint.fill != null || paint.focus != null) {
                scene.outlined(at, fill, paint.focus, theme.shape.corner, theme.shape.focus)
            }
            val box = Rect(at.x + pad, at.y, (at.w - reserve).coerceAtLeast(0.0), at.h)
            label(key, label, box, face, paint.ink, fill, Overflow.ELLIPSIS, enabled)
            val h = sizes.thumb + 4
            val track = Rect(at.right - pad - sizes.track, at.centerY - h / 2, sizes.track, h)
            val rail = if (enabled) colors.muted.mix(colors.accent, progress) else colors.divider
            val knob = if (enabled) colors.surface.mix(colors.onAccent, progress) else colors.surface
            scene.rounded(track, rail, h / 2)
            val x = track.x + 2 + (track.w - sizes.thumb - 4) * progress
            scene.rounded(Rect(x, track.y + 2, sizes.thumb, sizes.thumb), knob, sizes.thumb / 2)
        }
        scene.item(key, at, label, checked, enabled, role = Role.CHECK_BOX, subject = subject, hint = label) {
            onChange(!checked)
            owner.invalidate()
        }
    }))
}
