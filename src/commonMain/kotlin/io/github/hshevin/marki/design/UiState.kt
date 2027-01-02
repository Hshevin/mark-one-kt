package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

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
    /** A standalone Controls owner can schedule a repaint for reader, key and wheel actions. */
    constructor(regionId: String = "ui", onRedraw: () -> Unit) : this(null, regionId, false) {
        standaloneRedraw = onRedraw
    }

    private var standaloneRedraw: (() -> Unit)? = null

    constructor(window: Window, regionId: String = "ui", animate: Boolean = true) :
        this(window.contentSurface, regionId, animate)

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
    internal var transitions = if (host != null && animate) Transitions(host::nextFrame) {}.also {
        it.scheduleArea = host::nextFrameIn
    } else null
        private set
    private var timeline = host?.let { Timeline(it::invalidateObserved) }
    private var lifetime: Cancellation? = null
    internal val binding = RegionBinding(host, input)
    internal val liveInputs get() = binding.active
    internal var popup: Popup? = null
        private set

    internal fun invalidate() { host?.invalidateContent() ?: standaloneRedraw?.invoke() }

    /** True from the opening action until dismissal, including the interval before the first menu paint. */
    val menuOpen: Boolean get() = popup != null && popup !== choosing && liveInputs

    private var openingMenu = false
    private var choosing: Popup? = null

    // The old menu is closed to the application, but reserves the input layer
    // until the command returns. Blur, Escape and unmount revoke that reservation.
    internal fun choose(source: Popup, entry: MenuEntry) {
        if (popup !== source || !liveInputs) return
        val previous = choosing
        choosing = source
        try { entry.choose() } finally {
            dismiss(source)
            choosing = previous
        }
    }

    /**
     * Open a snapshot of [entries] on the last mounted page. [anchor] is in Surface logical
     * coordinates, including a zero-size rectangle for a context click. Only an untransformed
     * host with a visible popup viewport can present it. A menu entry's synchronous
     * [MenuEntry.choose] can replace its own menu once. Call [blur] to dismiss without choosing.
     */
    fun showMenu(id: String, name: String, anchor: Rect, entries: List<MenuEntry>): Boolean {
        require(id.isNotBlank() && name.isNotBlank()) { "Give the menu an ID and a readable name" }
        if (openingMenu || collecting || entries.isEmpty() || !input.acceptsPopup(anchor)) return false
        fun available() = choosing?.let {
            popup === it && it.scope == input.scope && host?.focused == null && !dialogs.present
        } ?: true
        if (!available()) return false
        val mount = binding.popupOwner ?: return false
        val subject = input.scope
        fun current(): Boolean {
            if (host?.inputValidity?.staleModel == true && !host.refreshActions()) return false
            return available() && binding.popupOwner === mount && input.scope == subject && input.acceptsPopup(anchor)
        }
        openingMenu = true
        try {
            val snapshot = entries.menuSnapshot()
            if (!current()) return false
            if (host?.focused != null) {
                host.finishText()
                if (host.focused != null || !current()) return false
            }
            popup = Popup(this, id, name, subject, snapshot, anchor)
            invalidate()
            return menuOpen
        } finally { openingMenu = false }
    }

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
        if (binding.rejected) {
            // A failed native presentation withdraws actions, not the mount. A still
            // declared field can resume its own editor and IME session on retry.
            input.clear()
            dialogs.clear()
            dismiss()
        }
        textMeasurements.within(scene, host) {
            if (observation != null) {
                observation.layout(scene.measuringLayout) { render(scene, bounds, popupBounds, theme, observer, body) }
                observation.compareInk = scene.contentSurface === host && scene.directDrawing
            } else previewReads { render(scene, bounds, popupBounds, theme, observer, body) }
        }
    }

    private fun render(
        scene: Scene, bounds: Rect, popupBounds: Rect?, theme: Theme, observer: LayoutObserver?, body: Ui.() -> Unit,
    ) {
        if (bounds.w <= 0 || bounds.h <= 0) return clear()
        check(!collecting) { "A UiState cannot paint itself recursively" }
        binding.declare(scene, opaque = popupBounds == null) { owner, reuse ->
            declare(scene, bounds, popupBounds, theme, observer, body, owner, reuse)
        }
    }

    private fun declare(
        scene: Scene, bounds: Rect, popupBounds: Rect?, theme: Theme, observer: LayoutObserver?, body: Ui.() -> Unit,
        current: RegionLifetime, reuse: Boolean,
    ): Boolean {
        val subject = scene.scoped(null)
        val pass = RegionPass(regions, textMeasurements.environment, subject, reuse)
        val local = locals.Pass(current, subject)
        val previousPopup = popup
        val previousAnchor = previousPopup?.anchor
        val previousName = previousPopup?.name
        val previousViewport = scroll.viewport
        val previousContent = scroll.maximum + previousViewport
        val previousOffset = scroll.offset
        val reduced = transitions == null || theme.motion.reduced
        transitions?.begin(reduced = reduced)
        val effects = timeline
        effects?.begin(transitions?.now ?: 0L)
        val registry = IdRegistry(regionId, effects, reduced, pass)
        host?.fileHover(input)?.let { target ->
            registry.fileHover = { id, value -> target.id == id && target.subject == scopedSubject(subject, value) }
        }
        registry.locals = local
        var staged = false
        var published = false
        collecting = true
        input.begin()
        try {
            if (previousPopup?.surfaceAnchor != null && (!reuse || previousPopup.subject != subject)) dismiss()
            contents(scene, bounds, popupBounds, theme, observer, body, registry)
            effects?.end()
            if (host?.closed == true || pass.cancelled) {
                clear()
                return false
            }
            transitions?.end(effects?.running == true)
            pass.commit(textMeasurements.environment)
            input.publish(scene, bounds, popupBounds)
            if (local.needed || effects?.retained == true || regions.entries.isNotEmpty() || input.retained ||
                dialogs.present || popup != null) {
                if (lifetime == null && host != null) lifetime = host.whenClosed(::clear)
            } else endLifetime()
            if (local.needed && host != null && scene.contentSurface === host) {
                local.stage()
                staged = host.onLayoutResult { success ->
                    if (!success && binding.owns(current)) {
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
            published = true
            return true
        } catch (failure: Throwable) {
            pass.abort()
            if (!pass.cancelled) {
                for (i in rollback.indices.reversed()) rollback[i]()
                popup = previousPopup
                previousPopup?.anchor = previousAnchor
                if (previousName != null) previousPopup.name = previousName
                scroll.layout(previousContent, previousViewport)
                scroll.scrollTo(previousOffset)
            }
            effects?.clear()
            transitions?.clear()
            throw failure
        } finally {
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
        registry.arrangeScrolls(scene, this)
        registry.regions?.placed(scene, bounds, theme, host, registry.dialog != null || popup != null)
        popup?.anchor = null
        scene.inside(bounds) {
            val frame = Frame(scene, this, bounds, observer)
            if (popupBounds == null) frame.ink { fill(frame.viewport, theme.palette.background) }
            frame.paint(root, null, theme.palette.background)
            if (bar > 0) scroll.bar(scene, barId, DesignStrings.pageScroll.text, Rect(width, 0.0, bar, bounds.h), ::invalidate)
            registry.toast?.invoke(frame, registry.dialog != null || popup != null)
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
        var limit = popupBounds ?: bounds
        val clip = scene.nativeClip(limit) ?: return dismiss()
        val anchor = if (popup.surfaceAnchor != null) {
            // The surface anchor stays fixed even if a toolbar moves or scrolls. Convert
            // exactly once, after restoring the incoming scene origin and clip.
            if (registry.dialog != null || !scene.acceptsInput || scene.inputProjection != null ||
                scene.nativeClip(bounds) == null) return dismiss()
            val origin = scene.offset
            limit = clip.translate(-origin.x, -origin.y)
            popup.surfaceAnchor.popupAnchorIn(clip)?.translate(-origin.x, -origin.y)
        } else popup.anchor?.translate(bounds.x, bounds.y)?.intersection(bounds)
        if (anchor == null) return dismiss()
        // A synchronous refresh inside choose must not publish controls behind
        // the closed menu. The next layout will display its successor or the page.
        if (popup === choosing) {
            if (registry.dialog == null) scene.modal()
            return
        }
        // Restore the incoming clip before applying the popup's viewport. A toolbar
        // may occupy only one row at the bottom of a much larger drawing.
        scene.inside(limit) {
            scene.foreground {
                popup.menu.paint(scene, "${popup.id}.menu", popup.name,
                    anchor.translate(-limit.x, -limit.y), Rect(0.0, 0.0, limit.w, limit.h), popup::dismiss, ::invalidate)
            }
        }
    }

    internal fun open(id: String, name: String, subject: String?, entries: List<MenuEntry>) {
        host?.cancelPointer()
        host?.finishText()
        popup = Popup(this, id, name, subject, entries)
        invalidate()
    }

    private fun dismiss() { popup = null }
    internal fun dismiss(source: Popup) { if (popup === source) dismiss() }

    internal fun selectRegion(wheel: Boolean = false) = binding.select(wheel)
    override fun fieldKey(field: TextField, event: Key) = binding.offered() && input.fieldKey(field, event)
    override fun key(event: Key) = binding.offered() && input.key(event)
    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {
        if (!zoom && binding.offered()) input.scroll(at, dx, dy)
    }

    override fun blur() {
        if (popup != null) {
            dismiss()
            invalidate()
        }
    }

    /** Withdraw the region's live inputs and release its state, row providers and menu callbacks. */
    fun clear() {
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
        try { binding.clear() } finally { locals.clear() }
    }
}
