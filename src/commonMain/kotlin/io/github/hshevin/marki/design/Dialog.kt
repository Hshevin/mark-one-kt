package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** 在页面之上展示一个模态对话框。保留声明并切换 open，遮罩持续到退出动画结束。 */
fun Ui.dialog(
    id: String, open: Boolean, title: String, width: Double = 440.0, subject: String? = null,
    initialFocus: TextField? = null, restoreFocus: TextField? = null, dismissOnOutside: Boolean = false,
    enter: MotionEffect = fadeIn(160) + slideIn(12, tween(160)), exit: MotionEffect = fadeOut(120),
    onDismiss: () -> Unit, content: Ui.() -> Unit,
) {
    require(title.isNotBlank() && width.isFinite() && width > 0)
    val key = ids[id]
    registry.recording?.restrict(RegionPolicy.REDRAW_ALL)
    reserve(key, "Dialog")
    val root = Node(key, "Dialog", theme, Size.Natural, Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0))
    val action = DialogAction(key, subject, open, title, initialFocus, restoreFocus, dismissOnOutside, onDismiss)
    val start = registry.scrollCount
    child(root, stable = false).idScope(id) {
        animatedVisibility("layer", open, enter, exit, animateInitially = true, subject = subject) {
            panel("panel") {
                row("heading") {
                    title("title", title, style = theme.type.heading, size = Size.Grow)
                    iconButton("dismiss", Icon.CLOSE, MarkIStrings.closeNamed(title), action = action::dismiss)
                }
                idScope("body", content)
            }
        }
    }
    val scrolls = registry.dialogScrolls(start)
    if (root.children.isEmpty()) return
    val previous = registry.dialog
    require(!open || previous?.action?.open != true) {
        "Only one dialog may be open in a region. Found '${previous?.action?.id}' and '$key'"
    }
    if (open || previous == null) registry.dialog = DialogPlan(action, root, width, scrolls)
}

internal data class DialogPlan(
    val action: DialogAction, val root: Node, val width: Double, val scrolls: ((Scene, UiState) -> Unit)?,
    val placement: PopupPlacement? = null,
)

internal class DialogAction(
    val id: String, val subject: String?, val open: Boolean, val title: String,
    val initial: TextField?, val restore: TextField?, val outside: Boolean, val onDismiss: () -> Unit,
) {
    val key = "${id.length}:$id" + (subject?.let { "${it.length}:$it" } ?: "-")
    var owner: Dialogs? = null
    fun dismiss() { owner?.dismiss(this) }
    fun shade() { if (outside) dismiss() }
}

/** Retain routing and a scroll offset, never a layout node or scene. */
internal class Dialogs(private val state: UiState) : InputLayer {
    private var active: DialogAction? = null
    private var generation = 0
    private var pending: TextField? = null
    private var previous: TextField? = null
    private var previousAction: ControlInfo? = null
    private val scroll = ScrollState()
    val present get() = active != null
    override val exiting get() = active?.open == false

    fun checkpoint(): () -> Unit {
        val old = active
        val request = pending
        val restoreField = previous
        val restoreAction = previousAction
        val restoreScroll = scroll.checkpoint()
        return {
            generation++ // Revoke focus requests posted by the failed pass.
            if (active !== old) active?.owner = null
            active = old
            pending = request
            previous = restoreField
            previousAction = restoreAction
            restoreScroll()
        }
    }

    fun paint(plan: DialogPlan?, page: Frame) {
        if (plan == null) {
            if (present) finish()
            return
        }
        val action = plan.action
        val scene = page.scene
        val host = state.host
        if (active?.key != action.key || active?.open != action.open) {
            if (!present) {
                previous = action.restore ?: host?.focused
                previousAction = host?.visualFocus?.info?.takeIf { it.role != Role.FIELD }
            }
            generation++
            pending = action.initial.takeIf { action.open }
            if (active?.key != action.key) scroll.scrollTo(0.0)
        }
        active = action
        action.owner = this
        val root = plan.root
        val theme = root.theme
        val area = page.viewport
        val margin = minOf(theme.space.md, area.w / 8, area.h / 8)
        val width = minOf(plan.width, area.w - 2 * margin)
        val available = minOf(area.h - 2 * margin, plan.placement?.maxHeight ?: area.h)
        val bar = root.measurePage(scene, width, available)
        val height = minOf(root.height, available)
        val box = plan.placement?.place(area, margin, theme.space.xs, width, height)
            ?: Rect((area.w - width) * .5, (area.h - height) * .5, width, height)
        scroll.layout(root.height, height)
        fun arrange() = root.arrange(Rect(box.x, box.y - scroll.offset, width - bar, root.height))
        arrange()
        val request = pending
        if (request != null && scroll.maximum > 0) root.fieldBox(request)?.let {
            val offset = scroll.offset - box.y
            if (scroll.reveal(offset + it.top, offset + it.bottom)) arrange()
        }
        plan.scrolls?.invoke(scene, state)
        val frame = Frame(scene, state, page.area, page.observer, overlay = box, scroll = scroll)
        scene.beginModal(action.key.takeIf { action.open })
        scene.scope(action.key) {
            if (plan.placement == null) frame.ink { fill(area, Rgba(0, 0, 0, if (theme.dark) 142 else 92)) }
            scene.shield("${action.id}.shade", area, action::shade)
            scene.shield("${action.id}.frame", box)
            if (action.open && scene.describing) {
                scene.describe(ControlInfo(action.id, box, action.title, Role.GROUP,
                    acts = setOf(Act.DISMISS))) { act, _ ->
                    if (act == Act.DISMISS) dismiss(action) else false
                }
            }
            if (bar == 0.0) frame.paint(root, null, theme.palette.background)
            else {
                // The thumb paints only a fraction of its track. Opaque backing keeps the
                // underlying document out of the gutter and the clipped panel corners.
                if (plan.placement != null) frame.ink {
                    outlined(box, theme.palette.surface, theme.palette.outline, 0.0, theme.shape.border)
                }
                val clip = box.copy(w = width - bar)
                scene.clippedGroup(clip) { frame.paint(root, null, theme.palette.background) }
                if (action.open) scroll.bar(scene, "${action.id}.scroll", action.title,
                    Rect(box.right - bar, box.y, bar, box.h), state::invalidate)
            }
        }
        if (request != null && host != null && host.includesField(request) && !scene.measuringLayout) {
            pending = null
            val ticket = generation
            host.post {
                if (ticket == generation && active?.open == true && host.includesField(request) &&
                    (host.focused == null || host.focused === request)) host.focus(request, selectAll = true)
            }
        }
    }

    private fun finish() {
        val host = state.host
        val field = previous
        val control = previousAction
        clear()
        if (host == null || (field == null && control == null)) return
        val ticket = generation
        host.post {
            if (ticket != generation || host.focused != null) return@post
            host.refreshActions()
            if (ticket != generation || present || host.focused != null) return@post
            if (field != null && host.includesField(field)) host.focus(field)
            else if (control != null) {
                host.semantics.nodes.singleOrNull {
                    it.info.id == control.id && it.info.role == control.role && it.info.subject == control.subject &&
                        !it.info.offscreen && Act.FOCUS in it.info.acts
                }?.let { host.perform(it.serial, Act.FOCUS) }
            }
        }
    }

    fun dismiss(action: DialogAction): Boolean {
        if (!action.open || active?.key != action.key) return false
        val host = state.host
        val ticket = generation
        host?.finishText()
        host?.refreshActions()
        val current = active ?: return false
        if (host?.closed == true || ticket != generation || !current.open || current.key != action.key) return false
        current.onDismiss()
        state.invalidate()
        return true
    }

    override fun escape(): Boolean {
        active?.dismiss()
        return true
    }

    override fun key(event: Key): Boolean {
        val delta = when (event.name) {
            "pageDown" -> scroll.viewport * .85
            "pageUp" -> -scroll.viewport * .85
            "down" -> 36.0
            "up" -> -36.0
            "home" -> -scroll.offset
            "end" -> scroll.maximum
            else -> return true
        }
        wheel(delta)
        return true
    }

    override fun wheel(delta: Double) {
        if (!exiting && scroll.scroll(delta)) state.invalidate()
    }

    fun clear() {
        generation++
        active = null
        previous = null
        previousAction = null
        pending = null
        scroll.layout(0.0, 0.0)
    }
}
