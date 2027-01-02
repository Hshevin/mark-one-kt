package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** Keep one per page. Show, replace and dismiss messages in UI-thread events. */
class ToastState internal constructor(internal val schedule: ((Int, () -> Unit) -> Cancellation)?) {
    constructor() : this(null)

    private companion object {
        var serial = 0L
    }

    internal class Message(
        val text: String, val label: String?, val duration: Int, val key: String?, var action: (() -> Unit)?,
    ) {
        var timer: ToastTimeout? = null
        var retired = false
        // Even an update of the same status must retire the previous action.
        val subject = (++serial).toString()
    }

    private var latest by stateOf<Message?>(null)
    internal val current get() = latest?.takeUnless { it.retired }

    /** A matching [key] preserves the status identity. Every call restarts the timeout. */
    fun show(
        message: String, actionLabel: String? = null, durationMs: Int = if (actionLabel == null) 3500 else 8000,
        key: String? = null, action: (() -> Unit)? = null,
    ) {
        require(message.isNotBlank() && durationMs > 0)
        require(actionLabel == null || actionLabel.isNotBlank())
        require((actionLabel == null) == (action == null)) { "Provide both an action label and an action" }
        replace(Message(message, actionLabel, durationMs, key, action))
    }

    fun dismiss() = replace(null)

    private fun replace(message: Message?) {
        val previous = current
        latest = message
        previous?.timer?.cancel()
    }

    internal fun activate(message: Message) {
        if (current !== message) return
        val action = message.action
        dismiss()
        action?.invoke()
    }
}

private val timeout = LocalKey("timeout", ToastTimeout::release)

/** One wakeup per uninterrupted interval. No animation frames are needed at rest. */
internal class ToastTimeout(private val message: ToastState.Message) {
    private var remaining = message.duration
    private var pending: Cancellation? = null
    private var started = 0L
    private var generation = 0

    fun release() {
        cancel()
        // A failed declaration releases its new locals without retiring the previous mount.
        if (message.timer === this) {
            message.timer = null
            message.retired = true
            message.action = null
        }
    }

    fun cancel() {
        generation++
        pending?.cancel()
        pending = null
    }

    fun update(now: Long, paused: Boolean, host: Surface, state: ToastState) {
        if (state.current !== message || host.closed) return
        message.timer = this
        if (paused) {
            if (pending == null) return
            remaining -= (now - started).coerceIn(0L, remaining.toLong()).toInt()
            cancel()
        } else if (pending == null) {
            started = now
            val ticket = ++generation
            pending = (state.schedule ?: host::after)(remaining) {
                if (ticket == generation) {
                    pending = null
                    if (state.current === message) state.dismiss()
                }
            }
        }
    }
}

/** 在视口底部显示一条非模态轻提示。悬停、聚焦、按住操作按钮或打开模态浮层时暂停计时。 */
fun Ui.toast(id: String, state: ToastState) {
    require(registry.toast == null) { "Declare one toast per UiState" }
    registry.recording?.restrict(RegionPolicy.REDRAW_ALL)
    val key = ids[id]
    reserve(key, "Toast")
    val root = Node(key, "Toast", theme, Size.Natural, Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0))
    val message = state.current
    child(root, stable = false).idScope(id) {
        val timer = message?.let { remember(timeout, it) { ToastTimeout(it) } }
        val actionId = ids["action"]
        val cardId = ids["card"]
        animatedVisibility("layer", message != null, fadeIn(140), fadeOut(120), animateInitially = true) {
            if (message == null) return@animatedVisibility
            val card = Node(cardId, "Panel", theme, Size.Natural,
                Group(Axis.HORIZONTAL, Align.CENTER, theme.space.md, theme.space.md, wrap = true, panel = true),
                draw = { _, box, _ -> scene.shield(cardId, box) })
            add(card)
            child(card).apply {
                copyText("message", "Text", message.text, theme.type.body, Tone.NORMAL, Overflow.WRAP, Size.Natural,
                    Role.STATUS, message.key?.let { "key/$it" } ?: message.subject)
                if (message.label != null) button("action", message.label, ButtonStyle.PRIMARY, subject = message.subject) {
                    state.activate(message)
                }
            }
        }
        registry.toast = { page, covered ->
            if (!covered && root.childCount > 0) page.paintToast(root)
            val host = page.state.host
            if (timer != null && host != null) {
                val focus = host.visualFocus?.info
                val paused = covered || page.scene.active(cardId) || page.scene.active(actionId) ||
                    host.pressedId == actionId || focus?.id == actionId && focus.subject == page.scene.scoped(message.subject)
                val now = page.state.transitions?.now ?: MotionClock.System.nowMillis()
                if (!host.onLayoutResult { if (it) timer.update(now, paused, host, state) }) {
                    timer.update(now, paused, host, state)
                }
            }
        }
    }
}

private fun Frame.paintToast(root: Node) {
    val theme = root.theme
    val margin = minOf(theme.space.lg, viewport.w / 8, viewport.h / 8)
    root.measureTree(scene)
    val width = minOf(root.preferred, viewport.w - 2 * margin, 480.0)
    root.reflow(scene, width)
    val height = minOf(root.height, viewport.h - 2 * margin)
    var box = Rect((viewport.w - width) / 2, viewport.h - margin - height, width, height)
    // A native editor is always above drawn content, so a composer at the bottom would hide the notice.
    val origin = scene.offset
    val editor = state.host?.focusedFieldBounds?.translate(-origin.x, -origin.y)
    if (editor != null && editor.intersects(box)) {
        box = box.copy(y = (editor.y - theme.space.md - height).coerceAtLeast(margin))
    }
    root.arrange(box)
    scene.clippedGroup(box) {
        Frame(scene, state, area, observer, overlay = box, scroll = ScrollState()).paint(root, null, theme.palette.background)
    }
}
