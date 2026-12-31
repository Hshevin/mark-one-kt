package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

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
    private var borrowed: Frame?, private val id: String, private val at: Rect, val theme: Theme,
    val background: Rgba, val state: ControlState, val menuOpen: Boolean, clipped: Boolean,
) {
    val bounds = Rect(0.0, 0.0, at.w, at.h)
    // Declared painters borrow a translated clip. The framework's fixed-height skins
    // already have conservative ink bounds for font and icon overhang, so move their
    // primitives instead. Both paint in the identical zero-based local coordinates.
    private val origin = if (clipped) at.topLeft else Pt.ZERO
    private val offset = if (clipped) Pt.ZERO else at.topLeft
    private fun map(box: Rect) = if (offset == Pt.ZERO) box else box.translate(offset.x, offset.y)
    private val frame get() = checkNotNull(borrowed) { "Control painter has ended" }

    fun fill(box: Rect, color: Rgba, radius: Double = 0.0) {
        if (radius == 0.0) frame.scene.fill(map(box), color) else frame.scene.rounded(map(box), color, radius)
    }

    fun panel(
        box: Rect, fill: Rgba, border: Rgba?, radius: Double = theme.shape.corner,
        width: Double = theme.shape.border,
    ) = frame.scene.outlined(map(box), fill, border, radius, width)

    fun text(
        value: String, box: Rect = bounds, style: TextStyle = theme.type.body,
        color: Rgba = if (state.enabled) theme.palette.text else theme.palette.disabled,
        on: Rgba = background, overflow: Overflow = Overflow.ELLIPSIS, center: Boolean = false,
    ) = frame.label(id, value, map(box), style, color, on, overflow, state.enabled, center, origin)

    fun icon(icon: Icon, box: Rect, color: Rgba, style: IconStyle = theme.icons) =
        frame.scene.icon(icon, map(box), color, style)

    fun segment(from: Pt, to: Pt, color: Rgba, width: Double = 1.5) =
        frame.scene.segment(from + offset, to + offset, color, width)

    fun image(
        image: RasterImage, destination: Rect = bounds, source: Rect = image.bounds,
        opacity: Double = 1.0, sampling: ImageSampling = ImageSampling.LINEAR,
    ) = frame.scene.image(image, map(destination), source, opacity, sampling)

    /** Use the same theme and hover transition as the built-in action buttons. */
    fun buttonPaint(style: ButtonStyle = ButtonStyle.SECONDARY, selected: Boolean = state.selected): ControlPaint =
        frame.animatedPaint(id, theme, style, state.copy(selected = selected), background)

    internal fun fraction(value: Boolean, duration: Int) =
        frame.state.transitions?.fraction("$id/toggle", value, duration) ?: if (value) 1.0 else 0.0

    internal fun visual(saved: RegionInk?, paint: ControlPaint, value: Double, draw: () -> Unit) =
        frame.visual(saved, at, background, paint, value, draw)

    internal fun run(block: ControlDraw.() -> Unit) {
        try { paintObserved(block) } finally { borrowed = null }
    }
}

/** A synchronous action on the current target. [openMenu] borrows the host's popup layer,
 * keyboard routing and reader actions. The entries describe one opening. */
@UiDsl
class ControlAction internal constructor(private var open: ((List<MenuEntry>) -> Unit)?) {
    fun openMenu(entries: List<MenuEntry>) {
        val show = checkNotNull(open) { "Control action has ended or already opened a menu" }
        val snapshot = entries.menuSnapshot()
        open = null
        show(snapshot)
    }

    internal fun finish() { open = null }
}

internal class ControlInput(
    private val owner: UiState, private val id: String, private val subject: String?, private val name: String,
    override val identity: Role, private val onPress: ControlAction.() -> Unit,
    private val onKey: (ControlAction.(Key) -> Boolean)?, private val onWheel: ((Double, Double) -> Boolean)?,
) : InputTarget {
    override val keyboard get() = onKey != null
    override val scrollable get() = onWheel != null

    private fun live() = owner.liveInputs && owner.input[id] === this && owner.popup == null &&
        owner.host?.inputValidity?.staleModel != true

    fun focus(port: ScrollPort?, at: Rect) {
        if (!live()) return
        owner.input.activate(id)
        if (port?.reveal(at.top, at.bottom) == true) owner.invalidate()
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
        // The same navigation and reader dispatcher that activates built-in buttons
        // owns Enter and Space. Reader focus alone does not opt into F6 navigation.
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
    control(null, id, name, role, enabled, selected, hint, subject, size, measure, onPress, onKey, onWheel, draw = draw)
}

/** Only owned, fixed-height painters can prove ink outside their boxes and use retained drawing. */
internal class ControlSkin(
    val component: String, val ink: InkBounds, private val label: String, private val face: TextStyle,
    private val reserve: Double, private val height: Double, private val minWidth: Double = 0.0,
    private val shrinkTo: Double? = null,
) : (Scene) -> Extent {
    var advance = 0.0
        private set
    val unbounded get() = label.hasUnboundedInk()

    override fun invoke(scene: Scene): Extent {
        advance = scene.measure(label, face)
        val width = maxOf(minWidth, advance + reserve)
        return Extent(width, height, shrinkTo?.coerceAtMost(width) ?: width)
    }
}

internal fun Ui.control(
    skin: ControlSkin?, id: String, name: String, role: Role, enabled: Boolean, selected: Boolean,
    hint: String?, subject: String?, size: Size, measure: (ControlMeasure.() -> ControlSize)? = null,
    onPress: ControlAction.() -> Unit, onKey: (ControlAction.(Key) -> Boolean)? = null,
    onWheel: ((Double, Double) -> Boolean)? = null, member: CollectionMember? = null,
    draw: ControlDraw.() -> Unit,
) {
    val component = if (member == null) "Control" else "CollectionItem"
    measuredControl(id, component, name, skin, role, enabled, selected, subject, size, measure, draw, member) { entry, at ->
        action(entry, at, name, selected, hint, member, onPress, onKey, onWheel)
    }
}

/** 自定义可拖动数值控件。按起始局部坐标预览，松开提交，Esc 取消。提供键盘与读屏调节。 */
fun Ui.rangeControl(
    id: String, name: String, input: RangeInput, enabled: Boolean = true, subject: String? = null,
    hint: String? = null, size: Size = Size.Natural, measure: ControlMeasure.() -> ControlSize,
    draw: ControlDraw.() -> Unit,
) {
    require(name.isNotBlank()) { "Give the control a readable name" }
    measuredControl(id, "RangeControl", name, null, Role.DRAG_HANDLE, enabled, false, subject, size, measure, draw) { entry, at ->
        range(entry.id, name, at, input, enabled, subject, hint)
    }
}

internal inline fun Ui.measuredControl(
    id: String, type: String, name: String, skin: ControlSkin?, role: Role, enabled: Boolean, selected: Boolean,
    subject: String?, size: Size, noinline measure: (ControlMeasure.() -> ControlSize)?, noinline draw: ControlDraw.() -> Unit,
    member: CollectionMember? = null, noinline custom: (Scene.(Rect) -> Unit)? = null,
    crossinline register: ControlRegistration.(ControlEntry, Rect) -> Unit,
) {
    val key = member?.id ?: ids[id]
    val entry = member ?: ControlEntry(key, role, subject, enabled = enabled)
    val style = theme
    val clipped = skin == null
    add(Node(key, skin?.component ?: type, style, size, customDrawing = custom != null, ink = skin?.ink ?: InkBounds.box,
        unboundedInk = skin?.unbounded == true, measure = skin ?: { scene ->
            val natural = ControlMeasure(scene, style, null).run(checkNotNull(measure))
            Extent(natural.width, natural.height, natural.minimumWidth)
        }, heightAt = if (skin != null) null else { scene, width ->
            ControlMeasure(scene, style, width).run(checkNotNull(measure)).height
        }, draw = { _, at, background ->
            val scope = scene.scoped(entry.subject)
            val open = entry.enabled && state.popup?.let {
                it.surfaceAnchor == null && it.id == key && it.subject == scope
            } == true
            if (open) {
                anchorPopup(entry.box)
                state.popup?.name = name
            }
            register(inputs, entry, entry.box)
            val status = control(key, entry.enabled, selected, role, entry.subject, entry.parent)
            ink {
                control(key, at, style, background, status, open, clipped, draw)
            }
            // Like Ui.custom, host artwork may include native drawing and additional hits.
            if (custom != null) scene.inside(at) { scene.custom(Rect(0.0, 0.0, at.w, at.h)) }
        }).also { it.controls = entry })
}
