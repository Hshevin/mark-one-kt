package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** Shorthand for one standalone window. Use UiState directly to share a window with existing content. */
fun DesignSystem.content(window: Window, body: Ui.() -> Unit): WindowContent {
    val ui = UiState(window)
    return object : WindowContent {
        override fun paint(scene: Scene, bounds: Rect) = ui.paint(scene, bounds, theme(window.dark), body = body)
        override fun key(event: Key) = ui.key(event)
        override fun fieldKey(field: TextField, event: Key) = ui.fieldKey(field, event)
        override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = ui.wheel(at, dx, dy, zoom)
        override fun blur() = ui.blur()
        override fun closed() = ui.clear()
    }
}

/** Retain one per content region. [regionId] names the root and its optional scroll bar.
 * Set [animate] to false for snapshots, including nested themes, without changing theme values.
 * With no Surface, paint is a read-only preview for native fields. */
class UiState(
    internal val host: Surface? = null, private val regionId: String = "ui", animate: Boolean = true,
) : SurfaceContent {
    constructor(window: Window, regionId: String = "ui", animate: Boolean = true) :
        this(window.surface, regionId, animate)

    /** Manual playback. Advance [clock] and paint explicitly. No automatic frame requests. */
    constructor(clock: MotionClock, host: Surface? = null, regionId: String = "ui") :
        this(host, regionId, animate = false) {
        transitions = Transitions({ Cancellation {} }) {}.also { it.clock = clock }
        if (timeline == null) timeline = Timeline {}
    }

    init { require(regionId.isNotBlank()) }

    val scroll = ScrollState()
    internal val textMeasurements = TextMeasurements()
    internal val input = InputRouter(this) { popup }
    private val rollback = mutableListOf<() -> Unit>()
    internal fun onRollback(restore: () -> Unit) { rollback += restore }
    private var collecting = false
    private val dialogs = Dialogs(this)
    internal val observation = host?.let(::UiObservation)
    private val regions = RegionStore()
    private val locals = LocalStore()
    internal var transitions = if (host != null && animate) Transitions(host::nextFrame) {} else null
        private set
    private var timeline = host?.let { Timeline(it::invalidateObserved) }
    private var lifetime: Cancellation? = null
    private var inputOwner: InputOwner? = null
    private var generation: Long? = null
    internal val liveInputs get() = inputOwner?.live == true && host?.closed != true &&
        (host?.hasModal != true || host.modalInput === inputOwner) &&
        host?.frameRecovery?.failed != true && generation == host?.frameRecovery?.generation
    internal var popup: Popup? = null
        private set

    internal fun invalidate() { host?.invalidateContent() }

    /** True from the opening action until dismissal, including the interval before the first menu paint. */
    val menuOpen: Boolean get() = popup != null && liveInputs

    /** Rebuild declarations on every pass except for explicitly keyed [Ui.region] subtrees. */
    fun paint(
        scene: Scene, bounds: Rect, theme: Theme, observer: LayoutObserver? = null, body: Ui.() -> Unit,
    ) = paintLayer(scene, bounds, null, theme, observer, body)

    /** Lay out controls over an existing drawing without filling the root background.
     * Both bounds use the incoming Scene's local coordinates. Only the popup can escape
     * [bounds], within [popupBounds] and the caller's clip. Paint after underlying content. */
    fun paintOverlay(
        scene: Scene, bounds: Rect, popupBounds: Rect, theme: Theme,
        observer: LayoutObserver? = null, body: Ui.() -> Unit,
    ) = paintLayer(scene, bounds, popupBounds, theme, observer, body)

    private fun paintLayer(
        scene: Scene, bounds: Rect, popupBounds: Rect?, theme: Theme,
        observer: LayoutObserver?, body: Ui.() -> Unit,
    ) {
        if (host?.closed == true || host?.frameRecovery?.failed == true) return
        if (generation != null && generation != host?.frameRecovery?.generation) {
            // A failed native presentation withdraws actions, not the mount. A still
            // declared field can resume its own editor and IME session on retry.
            input.clear()
            dialogs.clear()
            dismiss()
        }
        textMeasurements.within(scene, host) {
            if (observation != null) {
                observation.layout { render(scene, bounds, popupBounds, theme, observer, body) }
                observation.compareInk = scene.nativeSurface === host && scene.layer == null &&
                    !scene.capturesLayer && !scene.suspendNative
            } else previewReads { render(scene, bounds, popupBounds, theme, observer, body) }
        }
    }

    private fun render(
        scene: Scene, bounds: Rect, popupBounds: Rect?, theme: Theme, observer: LayoutObserver?, body: Ui.() -> Unit,
    ) {
        if (bounds.w <= 0 || bounds.h <= 0) return clear()
        check(!collecting) { "A UiState cannot paint itself recursively" }
        val surface = scene.nativeSurface ?: host
        val current = inputOwner?.takeIf { it.matches(scene.inputOwner, surface) }
            ?: InputOwner(scene.inputOwner, surface)
        val subject = scene.scoped(null)
        val pass = RegionPass(regions, textMeasurements.environment, subject, current === inputOwner)
        val local = locals.Pass(current, subject)
        val previousPopup = popup
        val previousAnchor = previousPopup?.anchor
        val previousViewport = scroll.viewport
        val previousContent = scroll.maximum + previousViewport
        val previousOffset = scroll.offset
        val reduced = transitions == null || theme.motion.reduced
        transitions?.begin(reduced = reduced)
        val effects = timeline
        effects?.begin(transitions?.now ?: 0L)
        val registry = IdRegistry(regionId, effects, reduced, pass)
        registry.locals = local
        val registration = scene.Registration(current)
        var staged = false
        var published = false
        collecting = true
        input.begin()
        try {
            // Reserve the parent before children paint. Registration rollback also withdraws
            // a failed subtree, and the table is published only after the entire layout.
            if (host != null && scene.nativeSurface === host && !scene.delegatedInput)
                host.regions.mount(current, input, opaque = popupBounds == null)
            contents(scene, bounds, popupBounds, theme, observer, body, registry)
            effects?.end()
            if (host?.closed == true || pass.cancelled) return clear()
            transitions?.end(effects?.running == true)
            pass.commit(textMeasurements.environment)
            input.publish(scene, bounds, popupBounds)
            if (local.needed || effects?.retained == true || regions.entries.isNotEmpty() || input.retained ||
                dialogs.present || popup != null) {
                if (lifetime == null && host != null) lifetime = host.whenClosed(::clear)
            } else endLifetime()
            published = true
            val previous = inputOwner
            inputOwner = current
            generation = host?.frameRecovery?.generation
            if (previous !== current) previous?.retire()
            if (local.needed && host != null && scene.nativeSurface === host) {
                local.stage()
                staged = host.onLayoutResult { success ->
                    if (!success && inputOwner === current) {
                        // The failed declaration may have captured a value we are about to
                        // dispose. Rebuild its routes and measurements on the next attempt.
                        regions.clear()
                        input.clear()
                        dialogs.clear()
                        dismiss()
                    }
                    local.finish(success)
                }
            }
        } catch (failure: Throwable) {
            pass.abort()
            if (!pass.cancelled) {
                for (i in rollback.indices.reversed()) rollback[i]()
                popup = previousPopup
                previousPopup?.anchor = previousAnchor
                scroll.layout(previousContent, previousViewport)
                scroll.scrollTo(previousOffset)
            }
            effects?.clear()
            transitions?.clear()
            throw failure
        } finally {
            registration.finish(published)
            collecting = false
            input.finish()
            rollback.clear()
            registry.finish()
            if (!staged) local.finish(published)
        }
    }

    private fun endLifetime() {
        lifetime?.cancel()
        lifetime = null
    }

    private fun contents(
        scene: Scene, bounds: Rect, popupBounds: Rect?, theme: Theme, observer: LayoutObserver?,
        body: Ui.() -> Unit, registry: IdRegistry,
    ) {
        val root = Node(regionId, "Root", theme, Size.Natural, Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0))
        val barId = "$regionId.scroll"
        Ui(root, theme, registry).body()
        val bar = root.measurePage(scene, bounds.w, bounds.h)
        val width = bounds.w - bar
        val height = maxOf(bounds.h, root.minHeight)
        scroll.layout(height, bounds.h)
        root.arrange(Rect(0.0, -scroll.offset, width, height))
        registry.regions?.placed(scene, bounds, theme, host, registry.dialog != null || popup != null)
        popup?.anchor = null
        scene.inside(bounds) {
            val frame = Frame(scene, this, bounds, observer)
            if (popupBounds == null) scene.fill(frame.viewport, theme.palette.background)
            frame.paint(root, null, theme.palette.background)
            if (bar > 0) scroll.bar(scene, barId, "页面滚动条", Rect(width, 0.0, bar, bounds.h), ::invalidate)
            if (registry.dialog != null) {
                input.modal(dialogs)
                popup?.anchor = null
            }
            if (dialogs.present || registry.dialog != null) rollback += dialogs.checkpoint()
            val plan = registry.dialog
            if (plan == null) dialogs.paint(null, frame)
            else scene.foreground { dialogs.paint(plan, frame) }
        }
        val popup = popup ?: return
        val limit = popupBounds ?: bounds
        val anchor = popup.anchor?.translate(bounds.x, bounds.y)?.intersection(bounds)
        if (anchor == null || scene.nativeClip(limit) == null) return dismiss()
        // Restore the incoming clip before applying the popup's viewport. A toolbar
        // may occupy only one row at the bottom of a much larger drawing.
        scene.inside(limit) {
            scene.foreground {
                popup.menu.paint(scene, "${popup.id}.menu", popup.name,
                    anchor.translate(-limit.x, -limit.y), Rect(0.0, 0.0, limit.w, limit.h), ::dismiss, ::invalidate)
            }
        }
    }

    internal fun open(id: String, name: String, subject: String?, entries: List<MenuEntry>) {
        host?.cancelPointer()
        host?.finishText()
        popup = Popup(id, name, subject, MenuState(entries), ::dismiss, ::invalidate)
        invalidate()
    }

    private fun dismiss() { popup = null }

    internal fun selectRegion(wheel: Boolean = false) { host?.regions?.select(inputOwner, wheel) }
    internal fun unmount(owner: InputOwner) { if (owner === inputOwner) clear() }

    private fun offered() = host?.regions?.offer(input) != false
    override fun fieldKey(field: TextField, event: Key) = offered() && input.fieldKey(field, event)
    override fun key(event: Key) = offered() && input.key(event)
    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {
        if (!zoom && offered()) input.scroll(at, dx, dy)
    }

    override fun blur() {
        if (popup != null) {
            dismiss()
            invalidate()
        }
    }

    /** Withdraw the region's live inputs and release its state, row providers and menu callbacks. */
    fun clear() {
        val owner = inputOwner
        inputOwner = null
        generation = null
        textMeasurements.clear()
        dialogs.clear()
        input.clear()
        rollback.clear()
        endLifetime()
        timeline?.clear()
        observation?.clear()
        regions.clear()
        dismiss()
        transitions?.clear()
        scroll.layout(0.0, 0.0)
        try { owner?.retire() } finally { locals.clear() }
    }
}
