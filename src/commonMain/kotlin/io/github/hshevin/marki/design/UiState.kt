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

internal class ListBinding(
    val view: ListView, val bounds: Rect, val count: Int, val height: Double, val selected: Int,
    val row: (Int) -> ListRow, val layer: SceneLayer?,
)

internal class Popup(val id: String, val name: String, val menu: MenuState) {
    var anchor: Rect? = null
}

/** Build keyboard routes alongside the frame. A failed draw must never publish its providers. */
private class UiBindings(state: UiState) {
    val forms = Forms(state)
    val lists = mutableMapOf<String, ListBinding>()
    val data = mutableMapOf<String, DataBinding<*>>()
    var pickers: MutableMap<TextField, ColorPickerState>? = null
    val retained get() = !pickers.isNullOrEmpty() || forms.present || lists.isNotEmpty() || data.isNotEmpty()

    fun clear() {
        pickers?.clear()
        forms.clear()
        lists.clear()
        data.clear()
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
    private var bindings = UiBindings(this)
    private var pending = UiBindings(this)
    private var collecting = false
    private val rollback = mutableListOf<() -> Unit>()
    internal val forms get() = if (collecting) pending.forms else bindings.forms
    private val dialogs = Dialogs(this)
    internal val observation = host?.let(::UiObservation)
    private val regions = RegionStore()
    internal var transitions = if (host != null && animate) Transitions(host::nextFrame) {} else null
        private set
    private var timeline = host?.let { Timeline(it::invalidateObserved) }
    private var lifetime: Cancellation? = null
    private var inputOwner: InputOwner? = null
    private val lists get() = bindings.lists
    internal val data get() = bindings.data
    private var activeCollection: String? = null
    private var region: Rect? = null
    internal var popup: Popup? = null
        private set

    internal fun invalidate() { host?.invalidateContent() }

    /** Rebuild declarations on every pass except for explicitly keyed [Ui.region] subtrees. */
    fun paint(
        scene: Scene, bounds: Rect, theme: Theme, observer: LayoutObserver? = null, body: Ui.() -> Unit,
    ) {
        if (host?.closed == true) return
        textMeasurements.within(scene, host) {
            if (observation != null) {
                observation.observe { render(scene, bounds, theme, observer, body) }
                observation.compareInk = scene.nativeSurface === host && scene.layer == null &&
                    !scene.capturesLayer && !scene.suspendNative
            } else previewReads { render(scene, bounds, theme, observer, body) }
        }
    }

    private fun render(
        scene: Scene, bounds: Rect, theme: Theme, observer: LayoutObserver?, body: Ui.() -> Unit,
    ) {
        if (bounds.w <= 0 || bounds.h <= 0) return clear()
        check(!collecting) { "A UiState cannot paint itself recursively" }
        val pass = RegionPass(regions, textMeasurements.environment, scene.scoped(null))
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
        val surface = scene.nativeSurface ?: host
        val current = inputOwner?.takeIf { it.matches(scene.inputOwner, surface) }
            ?: InputOwner(scene.inputOwner, surface)
        val registration = scene.Registration(current)
        var published = false
        collecting = true
        try {
            contents(scene, bounds, theme, observer, body, registry)
            effects?.end()
            if (host?.closed == true || pass.cancelled) return clear()
            transitions?.end(effects?.running == true)
            pass.commit(textMeasurements.environment)
            region = bounds
            val old = bindings
            bindings = pending
            pending = old
            if (activeCollection !in lists && activeCollection !in data) activeCollection = null
            if (effects?.retained == true || regions.entries.isNotEmpty() || bindings.retained ||
                dialogs.present || popup != null) {
                if (lifetime == null && host != null) lifetime = host.whenClosed(::clear)
            } else endLifetime()
            published = true
            val previous = inputOwner
            inputOwner = current
            if (previous !== current) previous?.retire()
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
            pending.clear()
            rollback.clear()
            registry.finish()
        }
    }

    private fun endLifetime() {
        lifetime?.cancel()
        lifetime = null
    }

    private fun contents(
        scene: Scene, bounds: Rect, theme: Theme, observer: LayoutObserver?, body: Ui.() -> Unit, registry: IdRegistry,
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
            scene.fill(frame.viewport, theme.palette.background)
            frame.paint(root, null, theme.palette.background)
            if (bar > 0) scroll.bar(scene, barId, "页面滚动条", Rect(width, 0.0, bar, bounds.h), ::invalidate)
            if (registry.dialog != null) {
                pending.clear()
                popup?.anchor = null
            }
            if (dialogs.present || registry.dialog != null) rollback += dialogs.checkpoint()
            dialogs.paint(registry.dialog, frame)
            popup?.let { popup ->
                val anchor = popup.anchor
                if (anchor == null || anchor.intersection(frame.viewport) == null) dismiss()
                else popup.menu.paint(scene, "${popup.id}.menu", popup.name, anchor, frame.viewport, ::dismiss, ::invalidate)
            }
        }
    }

    internal fun bindPicker(picker: ColorPickerState) {
        val fields = pending.pickers ?: mutableMapOf<TextField, ColorPickerState>().also { pending.pickers = it }
        for (input in ColorInput.entries) fields[picker.field(input)] = picker
    }

    internal fun bindList(
        id: String, at: Rect, count: Int, height: Double, selected: Int, row: (Int) -> ListRow,
        layer: SceneLayer? = null,
    ): ListView {
        val view = lists[id]?.view?.also { rollback += it.checkpoint() } ?: ListView()
        pending.lists[id] = ListBinding(view, at, count, height, selected, row, layer)
        return view
    }

    internal fun <T : Any> bindData(id: String, model: DataModel<T>, tree: Boolean, scope: String?): DataBinding<T> {
        val previous = data[id]
        // A binding has exactly the generic type of its immutable model reference.
        @Suppress("UNCHECKED_CAST")
        val binding = if (previous?.model === model && previous.tree == tree && previous.scope == scope) {
            rollback += previous.checkpoint()
            previous as DataBinding<T>
        } else DataBinding(this, id, model, tree, scope)
        pending.data[id] = binding
        return binding
    }

    internal fun useData(id: String) { activeCollection = id }

    internal fun revealData(top: Double, bottom: Double) {
        val origin = region?.y ?: return
        val delta = scroll.offset - origin
        scroll.reveal(top + delta, bottom + delta)
    }

    internal fun choose(id: String, action: () -> Unit) {
        activeCollection = id
        action()
        invalidate()
    }

    internal fun open(id: String, name: String, entries: List<MenuEntry>) {
        host?.cancelPointer()
        host?.finishText()
        popup = Popup(id, name, MenuState(entries))
        invalidate()
    }

    private fun dismiss() { popup = null }

    override fun fieldKey(field: TextField, event: Key): Boolean {
        if (popup != null) return false
        if (host != null && bindings.pickers?.get(field)?.fieldKey(host, field, event) == true) return true
        if (host?.staleModel == true && host.editing === field) {
            if (event.name == "enter" && forms.contains(field)) return true
            if (event.name == "escape" && dialogs.present) return true
        }
        if (event.name == "escape" && dialogs.present) return dialogs.escape()
        return event.name == "enter" && !event.alt && !event.shift && forms.enter(field)
    }

    override fun key(event: Key): Boolean {
        // Consecutive keys can arrive before a paint. Use the current selection and live row provider.
        if (host?.relayout != null) host.refreshActions()
        // A menu is constructed by the opening action, before its first paint. Its own
        // cursor movement invalidates content but does not invalidate the menu entries.
        popup?.let {
            if (host?.staleModel != true) return it.menu.key(event, ::dismiss, ::invalidate)
            if (event.name == "escape") {
                dismiss()
                invalidate()
            }
            return true
        }
        if (host?.staleBindings == true) {
            if (dialogs.present || dialogs.exiting) return true
            if (event.command || event.alt || event.control || lists.isEmpty() && data.isEmpty()) return false
            return when (event.name) {
                "space", "enter", "home", "end", "up", "down", "left", "right", "pageUp", "pageDown", "f2" -> true
                else -> false
            }
        }
        if (dialogs.present && event.name == "escape") return dialogs.escape()
        if (dialogs.exiting) return true
        if (event.command || event.alt || event.control) return false
        val focus = host?.semantics?.let { tree -> tree.nodes.firstOrNull { it.serial == tree.focus }?.info }
        val target = focus?.parent?.takeIf { it in lists || it in data } ?: activeCollection ?: when {
            lists.isEmpty() -> data.keys.singleOrNull()
            data.isEmpty() -> lists.keys.singleOrNull()
            else -> null
        }
        val list = lists[target]
        val page = event.name == "pageUp" || event.name == "pageDown"
        val grid = data[target]
        if (grid != null && (!page || scroll.maximum <= 0 || activeCollection == target) && grid.key(event)) return true
        if (event.shift) return false
        if (list != null && !(page && scroll.maximum > 0 && target != focus?.parent)) {
            if (list.view.key(event, list.count, list.height, list.selected, list.row)) {
                if (scroll.maximum > 0) {
                    val start = list.bounds.y - (region?.y ?: 0.0) + scroll.offset
                    scroll.reveal(start, start + list.bounds.h)
                }
                invalidate()
                return true
            }
        }
        if (dialogs.present) return dialogs.key(event)
        if (scroll.maximum <= 0) return false
        val moved = when (event.name) {
            "pageUp" -> scroll.scroll(-scroll.viewport * 0.85)
            "pageDown" -> scroll.scroll(scroll.viewport * 0.85)
            "home" -> scroll.scrollTo(0.0)
            "end" -> scroll.scrollTo(scroll.maximum)
            "up" -> scroll.scroll(-36.0)
            "down" -> scroll.scroll(36.0)
            else -> return false
        }
        if (moved) invalidate()
        return true
    }

    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {
        if (zoom || region?.contains(at) != true) return
        // A manually framed embedded region may have no standalone window bounds yet.
        if (host?.relayout != null && host.needsFrame) host.refreshActions()
        popup?.let {
            if (it.menu.scroll(dy)) invalidate()
            return
        }
        val grid = data.values.lastOrNull { it.layer?.inside(at, it.viewport.bounds) ?: it.viewport.bounds.contains(at) }
        if (grid != null && grid.scroll(dx, dy)) {
            invalidate()
            return
        }
        val list = lists.entries.lastOrNull { (_, list) -> list.layer?.inside(at, list.bounds) ?: list.bounds.contains(at) }
        if (list != null && list.value.view.scroll.scroll(dy)) {
            activeCollection = list.key
            invalidate()
        } else if (dialogs.present) dialogs.wheel(dy)
        else if (scroll.scroll(dy)) invalidate()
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
        textMeasurements.clear()
        dialogs.clear()
        bindings.clear()
        pending.clear()
        rollback.clear()
        endLifetime()
        timeline?.clear()
        observation?.clear()
        regions.clear()
        dismiss()
        transitions?.clear()
        activeCollection = null
        region = null
        scroll.layout(0.0, 0.0)
        owner?.retire()
    }
}
