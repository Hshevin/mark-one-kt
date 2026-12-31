package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/** One coordinate stack shared with drawing. No drawing sink or user actions. */
internal class SceneSpace {
    var origin = Pt.ZERO
    var limit: Rect? = null
    var layer: SceneLayer? = null
    var layerDepth = 0
    var drawingOutsideInput = false

    fun absolute(area: Rect) =
        if (origin.x == 0.0 && origin.y == 0.0) area else area.translate(origin.x, origin.y)

    fun visible(area: Rect): Rect? {
        if (area.w <= 0 || area.h <= 0) return null
        val rect = absolute(area)
        val outer = limit ?: return rect
        return outer.intersection(rect)
    }
}

/** The input and reader sinks of one declaration pass. No canvas or paint commands. */
internal class ControlRegistry(private val targets: MutableList<Hit>, private val space: SceneSpace) {
    internal var hasResizeHandles = false
        private set
    internal var nativeSurface: Surface? = null
    private var occluders = emptyList<Rect>()
    internal var modalDepth = 0
        private set
    internal var modalKey: String? = null
        private set
    var acceptsInput = true
    private var descriptions: MutableList<ControlInfo>? = null

    internal var tabBlock: String? = null
    private var bindings: MutableList<Binding>? = null
    private var checkpoint: Registration? = null
    internal val inputOwner get() = checkpoint?.owner
    private var scope: String? = null
    internal var onModal: (() -> Unit)? = null
    internal var onField: ((TextField) -> Unit)? = null
    val describing get() = descriptions != null || bindings != null

    inline fun collect(entries: MutableList<Binding>?, draw: () -> Unit) {
        check(bindings == null)
        val before = acceptsInput
        bindings = entries
        try { draw() } finally {
            bindings = null
            acceptsInput = before
        }
    }

    /** Keep an object's actions distinct when the same controls are reused for another object. */
    fun scope(subject: String, draw: () -> Unit) {
        val previous = scope
        scope = scoped(subject)
        try { draw() } finally { scope = previous }
    }

    /** Effective subject for the current scope, shared by painting and control registration. */
    fun scoped(subject: String?): String? = scopedSubject(scope, subject)

    /** Collect descriptions during this draw only. Normal frames allocate no description list. */
    fun describeControls(draw: () -> Unit): List<ControlInfo> {
        check(descriptions == null)
        val result = mutableListOf<ControlInfo>()
        descriptions = result
        try { draw() } finally { descriptions = null }
        return result
    }

    /** A modal layer replaces both the underlying hit targets and their descriptions. */
    fun clearControls() {
        if (!acceptsInput) return
        checkpoint?.beforeClear()
        targets.clear()
        descriptions?.clear()
        bindings?.clear()
    }

    // Appending is the common case. Save sibling entries only if a modal actually clears them.
    // A checkpoint lives on the stack of a single UiState.paint, never in a retained declaration.
    internal inner class Registration(val owner: InputOwner, private val scene: Scene) {
        private val parent = checkpoint
        private val hits = targets.size
        private val info = descriptions
        private val names = info?.size ?: 0
        private val actions = bindings
        private val entries = actions?.size ?: 0
        private val queued = scene.overlayCount
        private val allowed = acceptsInput
        private val depth = modalDepth
        private val key = modalKey
        private val undo = nativeSurface?.inputCheckpoint()
        private var savedHits: List<Hit>? = null
        private var savedInfo: List<ControlInfo>? = null
        private var savedActions: List<Binding>? = null

        init { checkpoint = this }

        fun beforeClear() {
            if (savedHits != null) return
            parent?.beforeClear()
            savedHits = targets.take(hits)
            savedInfo = info?.take(names)
            savedActions = actions?.take(entries)
        }

        private fun <T> restore(list: MutableList<T>?, count: Int, saved: List<T>?) {
            if (list == null) return
            if (saved != null) {
                list.clear()
                list.addAll(saved)
            } else while (list.size > count) list.removeAt(list.lastIndex)
        }

        fun finish(committed: Boolean) {
            checkpoint = parent
            if (committed) {
                // Only a later modal can replace this region's input layer.
                if (modalDepth > depth) acceptsInput = false
                return
            }
            scene.discardOverlays(queued)
            restore(targets, hits, savedHits)
            restore(info, names, savedInfo)
            restore(actions, entries, savedActions)
            acceptsInput = allowed
            modalDepth = depth
            modalKey = key
            undo?.invoke()
            scene.paintTrace?.complex()
        }
    }

    /** A named dialog opts in to normal F6 navigation. Menus keep their own keyboard model. */
    fun beginModal(key: String?) {
        modalDepth++
        modalKey = key
        acceptsInput = true
        clearControls()
        nativeSurface?.nativeViews?.modal()
        onModal?.invoke()
    }

    /** Keep painting every sibling. After one declares a modal, only a later modal may replace
     * its registrations. The restriction ends at this group, including on a nested paint. */
    internal var delegatedInput = false
        private set

    fun inputGroup(subject: String, draw: () -> Unit) {
        val before = acceptsInput
        val delegated = delegatedInput
        delegatedInput = true
        try { scope(subject, draw) } finally {
            acceptsInput = before
            delegatedInput = delegated
        }
    }

    fun modalLayer(draw: () -> Unit): Boolean {
        val before = modalDepth
        draw()
        if (modalDepth == before) return false
        acceptsInput = false
        return true
    }

    private fun addHit(hit: Hit): Hit? {
        if (!acceptsInput) return null
        val mapping = space.layer
        val placed = if (mapping == null) hit else mapping.hit(hit) ?: return null
        if (space.layerDepth > 0) placed.inLayer = true
        placed.owner = inputOwner
        targets.add(placed)
        return placed
    }

    /** A target for pointer routing only, for example the area outside a popup. */
    fun shield(id: String, area: Rect, action: () -> Unit = {}) {
        addHit(Hit(id, space.visible(area) ?: return, id, Role.ITEM, action, subject = scope))
    }

    /** Cover lower hits but retain the Surface's raw gesture. Declare before child controls. */
    fun passiveArea(id: String, area: Rect) {
        addHit(Hit(id, space.visible(area) ?: return, id, Role.ITEM, passive = true, subject = scope))
    }

    /** Non-pointer elements and custom actions. [ControlInfo.at] is local to this scene. */
    fun describe(info: ControlInfo, action: ((Act, String?) -> Boolean)? = null) {
        if (!describing) return
        val at = if (info.offscreen) space.absolute(info.at) else space.visible(info.at) ?: return
        record(info.copy(at = at, subject = scoped(info.subject)), action = action)
    }

    private fun record(
        info: ControlInfo, hit: Hit? = null, field: TextField? = null, onFocus: (() -> Unit)? = null,
        action: ((Act, String?) -> Boolean)? = null,
    ) {
        if (!acceptsInput) return
        val acts = when {
            !info.enabled -> emptySet()
            info.offscreen -> info.acts.intersect(setOf(Act.REVEAL))
            info.readOnly || info.nativeEditor -> info.acts - Act.SET_TEXT
            else -> info.acts
        }
        val safe = if (acts == info.acts && (!info.password || info.value == null)) info
            else info.copy(acts = acts, value = info.value.takeUnless { info.password })
        val mapping = space.layer
        val placed = if (mapping == null) safe else
            safe.copy(at = hit?.at ?: mapping.project(safe.at, !safe.offscreen) ?: return)
        descriptions?.add(placed)
        bindings?.add(Binding(placed, hit, field, onFocus, action, owner = inputOwner, block = tabBlock))
    }
    /** Later pointer targets can cover a scroll owner. Share geometry only, never actions. */
    val hitCount get() = targets.size
    fun hitRegionsSince(index: Int, record: (Rect, ((Pt) -> Boolean)?) -> Unit) {
        for (i in index until targets.size) {
            val hit = targets[i]
            record(hit.at, hit.precise)
        }
    }

    fun register(target: Hit) {
        val placed = addHit(target) ?: return
        if (describing) record(ControlInfo(target.id, target.at, target.name, target.role,
            hint = target.hint, subject = scoped(target.subject)), placed)
    }

    /** Native editors are child views, so they must not be placed over a floating panel. */
    fun behind(panels: List<Rect>, draw: () -> Unit) {
        if (panels.isEmpty()) return draw()
        val previous = occluders
        occluders = previous + panels.map { space.absolute(it) }
        try { draw() } finally { occluders = previous }
    }

    internal fun fieldCovered(box: Rect): Boolean {
        if (occluders.isEmpty()) return false
        val at = space.visible(box) ?: return false
        return occluders.any { it.intersection(at) != null }
    }

    internal fun fieldBounds(field: TextField, box: Rect, focused: Boolean, native: Boolean, id: String = field.id): Rect? {
        // Native child editors cannot follow a rotated or scaled bitmap.
        if (space.layer != null) return null
        val at = space.visible(box) ?: return null
        if (acceptsInput) onField?.invoke(field)
        if (describing) record(ControlInfo(id, at, field.label, Role.FIELD, focused = focused,
            subject = scope, value = field.text.takeUnless { field.password }, readOnly = field.readOnly,
            password = field.password, multiline = field.multiline, nativeEditor = native), field = field)
        return at
    }

    internal fun fieldHit(field: TextField, at: Rect, id: String = field.id, action: () -> Unit) {
        addHit(Hit(id, at, field.label, Role.FIELD, action, subject = scope).also { it.editor = field })
    }

    fun item(
        id: String, area: Rect, name: String, selected: Boolean = false, enabled: Boolean = true,
        parent: String? = null, index: Int = -1, count: Int = 0, subject: String? = null,
        role: Role = Role.ITEM, focused: Boolean = false, hint: String? = null,
        onFocus: (() -> Unit)? = null, action: () -> Unit,
    ) {
        val at = space.visible(area) ?: return
        val owner = scoped(subject)
        val hit = if (enabled) addHit(Hit(id, at, name, role, action, hint = hint, subject = owner)) else null
        if (describing) record(ControlInfo(id, at, name, role, enabled, selected, focused, parent,
            hint = hint, index = index, count = count, subject = owner), hit, onFocus = onFocus)
    }

    /** [move] receives press, motion and final release in the original local coordinates.
     * Commit the preview in [finish] and discard it in [cancel]. */
    fun drag(id: String, area: Rect, name: String = id, cancel: () -> Unit = {},
             finish: () -> Unit = {}, accessible: Boolean = true, move: (Pt) -> Unit) {
        val base = space.origin
        val hit = Hit(id, space.visible(area) ?: return, name, Role.DRAG_HANDLE, finish,
            track = { move(it - base) }, cancel = cancel, subject = scope)
        val placed = addHit(hit) ?: return
        if (accessible && describing) record(ControlInfo(id, hit.at, name, hit.role, subject = scope), placed)
    }

    fun layoutDrag(
        id: String, area: Rect, name: String, cancel: () -> Unit, finish: () -> Unit, move: (Pt) -> Unit,
    ) {
        val before = targets.size
        drag(id, area, name, cancel, finish, accessible = false, move)
        if (targets.size > before) targets.last().keepsEditor = true
    }

    internal fun previewDrag(
        id: String, area: Rect, name: String, cancel: () -> Unit, finish: () -> Unit,
        resizeAxis: Axis? = null, move: (Pt) -> Unit,
    ) {
        val before = targets.size
        drag(id, area, name, cancel, finish, accessible = false, move)
        if (targets.size > before) {
            val placed = targets.last()
            placed.previewTrack = true
            if (resizeAxis != null) {
                hasResizeHandles = true
                placed.resizeAxis = space.layer?.direction(resizeAxis) ?: resizeAxis
            }
        }
    }

    fun markSubmission(start: Int, request: EditRequest?) {
        if (targets.size > start) targets.last().submission = request
    }
}
