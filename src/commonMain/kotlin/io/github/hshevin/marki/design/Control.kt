package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** Logical content dimensions. The parent applies [Size] and chooses the final width. */
data class ControlSize(val width: Double, val height: Double, val minimumWidth: Double = width) {
    init {
        require(width.isFinite() && minimumWidth in 0.0..width && height.isFinite() && height >= 0.0)
    }
}

/** [width] is null for intrinsic sizing. With an assigned width only the returned height is used.
 * Measurement can run more than once. Do not install handlers or change models here. */
@UiDsl
class ControlMeasure internal constructor(private var scene: Scene?, val theme: Theme, val width: Double?) {
    fun textWidth(text: String, style: TextStyle = theme.type.body): Double =
        checkNotNull(scene) { "Measurement has ended" }.measure(text, style)

    internal fun run(block: ControlMeasure.() -> ControlSize): ControlSize =
        try { block() } finally { scene = null }
}

/** Logical coordinates start at (0, 0). The clip applies to every operation, including images.
 * The scope drops its drawing context on return, also when a painter throws. */
@UiDsl
class ControlDraw internal constructor(
    private var borrowed: Frame?, private val id: String, at: Rect, val theme: Theme,
    val background: Rgba, val state: ControlState, val menuOpen: Boolean,
) {
    val bounds = Rect(0.0, 0.0, at.w, at.h)
    private val origin = at.topLeft
    private val frame get() = checkNotNull(borrowed) { "Control painter has ended" }

    fun fill(box: Rect, color: Rgba, radius: Double = 0.0) {
        if (radius == 0.0) frame.scene.fill(box, color) else frame.scene.rounded(box, color, radius)
    }

    fun panel(
        box: Rect, fill: Rgba, border: Rgba?, radius: Double = theme.shape.corner,
        width: Double = theme.shape.border,
    ) = frame.scene.outlined(box, fill, border, radius, width)

    fun text(
        value: String, box: Rect = bounds, style: TextStyle = theme.type.body,
        color: Rgba = if (state.enabled) theme.palette.text else theme.palette.disabled,
        on: Rgba = background, overflow: Overflow = Overflow.ELLIPSIS, center: Boolean = false,
    ) = frame.label(id, value, box, style, color, on, overflow, state.enabled, center, origin)

    fun icon(icon: Icon, box: Rect, color: Rgba, style: IconStyle = theme.icons) =
        frame.scene.icon(icon, box, color, style)

    fun segment(from: Pt, to: Pt, color: Rgba, width: Double = 1.5) =
        frame.scene.segment(from, to, color, width)

    fun image(
        image: RasterImage, destination: Rect = bounds, source: Rect = image.bounds,
        opacity: Double = 1.0, sampling: ImageSampling = ImageSampling.LINEAR,
    ) = frame.scene.image(image, destination, source, opacity, sampling)

    internal fun run(block: ControlDraw.() -> Unit) {
        try { block() } finally { borrowed = null }
    }
}

/** A synchronous action on the current target. [openMenu] borrows the host's popup layer,
 * keyboard routing and reader actions. The entries describe one opening. */
@UiDsl
class ControlAction internal constructor(private var open: ((List<MenuEntry>) -> Unit)?) {
    fun openMenu(entries: List<MenuEntry>) {
        val show = checkNotNull(open) { "Control action has ended or already opened a menu" }
        val snapshot = entries.toList()
        require(snapshot.isNotEmpty() && snapshot.all { it.id.isNotBlank() && it.label.isNotBlank() } &&
            snapshot.distinctBy { it.id }.size == snapshot.size) { "Give menu items distinct IDs and names" }
        open = null
        show(snapshot)
    }

    internal fun finish() { open = null }
}

private class ControlInput(
    private val owner: UiState, private val id: String, private val subject: String?, private val name: String,
    override val identity: Role, private val onPress: ControlAction.() -> Unit,
    private val onKey: (ControlAction.(Key) -> Boolean)?, private val onWheel: ((Double, Double) -> Boolean)?,
) : InputTarget {
    override val keyboard get() = true
    override val scrollable get() = onWheel != null

    private fun live() = owner.liveInputs && owner.input[id] === this && owner.popup == null &&
        owner.host?.staleModel != true

    fun focus() {
        if (live()) owner.input.activate(id)
    }

    private inline fun dispatch(block: ControlAction.() -> Boolean): Boolean {
        if (!live()) return false
        val action = ControlAction { if (live()) owner.open(id, name, subject, it) }
        val used = try { action.block() } finally { action.finish() }
        if (used && owner.input[id] === this) owner.invalidate()
        return used
    }

    fun press() {
        dispatch { onPress(); true }
    }

    override fun key(event: Key, focus: KeyFocus): Boolean {
        // Pointer activation or wheel ownership is not keyboard focus.
        if (!focus.focused) return false
        if ((event.name == "space" || event.name == "enter") && !event.command && !event.control &&
            !event.alt && !event.shift) {
            press()
            return true
        }
        val handler = onKey ?: return false
        return dispatch { handler(event) }
    }

    override fun wheel(dx: Double, dy: Double) = live() && onWheel?.invoke(dx, dy) == true
}

/** 自定义可操作控件。按分配宽度测高，在局部坐标绘制，点击、回车、空格和读屏使用同一个 onPress。 */
fun Ui.control(
    id: String, name: String, role: Role = Role.BUTTON, enabled: Boolean = true, selected: Boolean = false,
    hint: String? = null, subject: String? = null, size: Size = Size.Natural,
    measure: ControlMeasure.() -> ControlSize, onPress: ControlAction.() -> Unit,
    onKey: (ControlAction.(Key) -> Boolean)? = null, onWheel: ((dx: Double, dy: Double) -> Boolean)? = null,
    draw: ControlDraw.() -> Unit,
) {
    require(name.isNotBlank()) { "Give the control a readable name" }
    require(role == Role.BUTTON || role == Role.ITEM || role == Role.CHECK_BOX || role == Role.MENU_ITEM) {
        "Use a role with a press action"
    }
    val key = ids[id]
    val style = theme
    add(Node(key, "Control", style, size, ink = InkBounds.box, measure = { scene ->
        val natural = ControlMeasure(scene, style, null).run(measure)
        Extent(natural.width, natural.height, natural.minimumWidth)
    }, heightAt = { scene, width -> ControlMeasure(scene, style, width).run(measure).height },
        draw = { _, at, background ->
            val scope = scene.scoped(subject)
            val open = enabled && state.popup?.let { it.id == key && it.subject == scope } == true
            if (open) anchorPopup(at)
            val status = control(key, enabled, selected, role, subject)
            val input = if (enabled && scene.acceptsInput && scene.nativeClip(at) != null)
                ControlInput(state, key, scope, name, role, onPress, onKey, onWheel) else null
            if (input != null) bind(key, at, input, subject)
            scene.inside(at) {
                ControlDraw(this, key, at, style, background, status, open).run(draw)
            }
            scene.item(key, at, name, selected, enabled, subject = subject, role = role, hint = hint,
                onFocus = input?.let { it::focus }) { input?.press() }
        }))
}
