package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

import kotlin.native.ref.WeakReference

/** Shared by inputs of a mounted declaration. Never retain the declaration or its drawing scene. */
@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
internal class InputOwner(val parent: InputOwner?, surface: Surface?) : RegionLifetime {
    private val host = surface?.let { WeakReference(it) }
    private var retired = false
    override val live: Boolean get() = !retired && parent?.live != false

    fun matches(outer: InputOwner?, surface: Surface?) = live && parent === outer && host?.get() === surface

    fun retire() {
        if (retired) return
        retired = true
        host?.get()?.retireInputs()
    }
}

open class Hit(
    val id: String, val at: Rect, val name: String, val role: Role, val run: () -> Unit = {},
    val track: ((Pt) -> Unit)? = null, val cancel: () -> Unit = {},
    /** Include in hover and hit testing, but leave the gesture to the content. */
    val passive: Boolean = false, val hint: String? = null, val subject: String? = null,
) {
    // A layout handle can move a live native field without ending its editing session.
    internal var keepsEditor = false
    internal var editor: TextField? = null
    internal var submission: EditRequest? = null
    internal var previewTrack = false
    internal var resizeAxis: Axis? = null
    internal var owner: InputOwner? = null
    internal var precise: ((Pt) -> Boolean)? = null
    internal var inLayer = false
}

fun List<Hit>.hitAt(point: Pt): Hit? = lastOrNull { it.at.contains(point) && it.precise?.invoke(point) != false }

open class Scene(
    canvas: Canvas, val colors: Colors, val density: Double,
    private val targets: MutableList<Hit>, private val hover: String?, private val pressed: String?,
) {
    internal var canvas = canvas
        private set
    internal val measuringCanvas get() = (canvas as? ModalCommands)?.measuringCanvas ?: canvas
    internal var layer: SceneLayer? = null
        private set
    internal var layoutOnly = false
    internal var hasResizeHandles = false
        private set
    internal var nativeSurface: Surface? = null
    internal var paintTrace: PaintTrace? = null
    internal var suspendNative = false
    internal var capturesLayer = false
    private var layerDepth = 0
    private var origin = Pt.ZERO
    @FrameworkApi val offset get() = origin
    private var limit: Rect? = null
    private var drawingOutsideInput = false
    internal val paintLimit get() = limit
    private var occluders = emptyList<Rect>()
    internal var modalDepth = 0
        private set
    internal var modalKey: String? = null
        private set
    @FrameworkApi var acceptsInput = true
        private set
    private var descriptions: MutableList<ControlInfo>? = null

    private var bindings: MutableList<Binding>? = null
    private var checkpoint: Registration? = null
    internal val inputOwner get() = checkpoint?.owner
    private var scope: String? = null
    internal var onModal: (() -> Unit)? = null
    internal var onField: ((TextField) -> Unit)? = null
    val describing get() = descriptions != null || bindings != null

    private var rootOrigin: Pt? = null
    private var overlays: MutableList<ModalCanvas>? = null
    private var recordingModal = false
    private fun discardOverlays(keep: Int) {
        val queued = overlays ?: return
        while (queued.size > keep) queued.removeAt(queued.lastIndex).discard()
    }

    /** Borrow only the current collect pass. A transformed or captured subscene owns
     * its own sink and keeps its local paint order. */
    @FrameworkApi
    fun foreground(draw: () -> Unit) {
        val root = rootOrigin
        val clip = limit
        if (root == null || clip == null || layoutOnly || layer != null || capturesLayer ||
            suspendNative || recordingModal || delegatedInput) return draw()
        val target = canvas
        val pending = ModalCanvas(target, clip.translate(-root.x, -root.y), origin - root)
        val list = overlays ?: mutableListOf<ModalCanvas>().also { overlays = it }
        list += pending
        canvas = pending.sink
        recordingModal = true
        try { draw() } finally {
            recordingModal = false
            canvas = target
            pending.seal()
        }
    }

    internal fun collect(bounds: Rect, entries: MutableList<Binding>?, draw: () -> Unit) {
        check(bindings == null)
        val outer = limit
        val previous = acceptsInput
        limit = bounds
        bindings = entries
        rootOrigin = origin
        try {
            draw()
            overlays?.forEach { it.submit(canvas) }
        } finally {
            discardOverlays(0)
            rootOrigin = null
            limit = outer
            acceptsInput = previous
            bindings = null
        }
    }

    /** Keep an object's actions distinct when the same controls are reused for another object. */
    fun scope(subject: String, draw: () -> Unit) {
        val previous = scope
        scope = scoped(subject)
        try { draw() } finally { scope = previous }
    }

    /** Effective subject for the current scope, shared by painting and control registration. */
    @FrameworkApi
    fun scoped(subject: String?): String? {
        val prefix = scope ?: return subject
        return if (subject == null) prefix else "${prefix.length}:$prefix$subject"
    }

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
    internal inner class Registration(val owner: InputOwner) {
        private val parent = checkpoint
        private val hits = targets.size
        private val info = descriptions
        private val names = info?.size ?: 0
        private val actions = bindings
        private val entries = actions?.size ?: 0
        private val queued = overlays?.size ?: 0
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
            discardOverlays(queued)
            restore(targets, hits, savedHits)
            restore(info, names, savedInfo)
            restore(actions, entries, savedActions)
            acceptsInput = allowed
            modalDepth = depth
            modalKey = key
            undo?.invoke()
            paintTrace?.complex()
        }
    }

    /** Discard the previous layer, including its Tab order and native fields. */
    fun modal() = beginModal(null)

    /** A named dialog opts in to normal F6 navigation. Menus keep their own keyboard model. */
    @FrameworkApi
    fun beginModal(key: String?) {
        if (drawingOutsideInput) return
        paintTrace?.complex()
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

    @FrameworkApi
    fun inputGroup(subject: String, draw: () -> Unit) {
        val before = acceptsInput
        val delegated = delegatedInput
        delegatedInput = true
        try { scope(subject, draw) } finally {
            acceptsInput = before
            delegatedInput = delegated
        }
    }

    @FrameworkApi
    fun modalLayer(draw: () -> Unit): Boolean {
        val before = modalDepth
        draw()
        if (modalDepth == before) return false
        acceptsInput = false
        return true
    }

    private fun addHit(hit: Hit): Hit? {
        if (!acceptsInput) return null
        val mapping = layer
        val placed = if (mapping == null) hit else mapping.hit(hit) ?: return null
        if (layerDepth > 0) placed.inLayer = true
        placed.owner = inputOwner
        targets.add(placed)
        return placed
    }

    /** A target for pointer routing only, for example the area outside a popup. */
    fun shield(id: String, area: Rect, action: () -> Unit = {}) {
        addHit(Hit(id, visible(area) ?: return, id, Role.ITEM, action, subject = scope))
    }

    /** Cover lower hits but retain the Surface's raw gesture. Declare before child controls. */
    @FrameworkApi
    fun passiveArea(id: String, area: Rect) {
        addHit(Hit(id, visible(area) ?: return, id, Role.ITEM, passive = true, subject = scope))
    }

    /** Non-pointer elements and custom actions. [ControlInfo.at] is local to this scene. */
    fun describe(info: ControlInfo, action: ((Act, String?) -> Boolean)? = null) {
        if (!describing) return
        val at = if (info.offscreen) absolute(info.at) else visible(info.at) ?: return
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
        val mapping = layer
        val placed = if (mapping == null) safe else
            safe.copy(at = hit?.at ?: mapping.project(safe.at, !safe.offscreen) ?: return)
        descriptions?.add(placed)
        bindings?.add(Binding(placed, hit, field, onFocus, action, owner = inputOwner))
    }

    protected fun absolute(area: Rect) =
        if (origin.x == 0.0 && origin.y == 0.0) area else area.translate(origin.x, origin.y)
    @FrameworkApi
    fun nativeClip(area: Rect) = visible(area)

    /** Later pointer targets can cover a scroll owner. Share geometry only, never actions. */
    @FrameworkApi val hitCount get() = targets.size
    @FrameworkApi
    fun hitRegionsSince(index: Int, record: (Rect, ((Pt) -> Boolean)?) -> Unit) {
        for (i in index until targets.size) {
            val hit = targets[i]
            record(hit.at, hit.precise)
        }
    }

    protected fun visible(area: Rect): Rect? {
        if (area.w <= 0 || area.h <= 0) return null
        val rect = absolute(area)
        val outer = limit ?: return rect
        return outer.intersection(rect)
    }

    protected fun register(target: Hit) {
        val placed = addHit(target) ?: return
        if (describing) record(ControlInfo(target.id, target.at, target.name, target.role,
            hint = target.hint, subject = scoped(target.subject)), placed)
    }

    /** Native editors are child views, so they must not be placed over a floating panel. */
    @FrameworkApi
    fun behind(panels: List<Rect>, draw: () -> Unit) {
        if (panels.isEmpty()) return draw()
        val previous = occluders
        occluders = previous + panels.map { absolute(it) }
        try { draw() } finally { occluders = previous }
    }

    internal fun fieldCovered(box: Rect): Boolean {
        if (occluders.isEmpty()) return false
        val at = visible(box) ?: return false
        return occluders.any { it.intersection(at) != null }
    }

    internal fun fieldBounds(field: TextField, box: Rect, focused: Boolean, native: Boolean, id: String = field.id): Rect? {
        // Native child editors cannot follow a rotated or scaled bitmap.
        if (layer != null) return null
        val at = visible(box) ?: return null
        if (acceptsInput) onField?.invoke(field)
        if (describing) record(ControlInfo(id, at, field.label, Role.FIELD, focused = focused,
            subject = scope, value = field.text.takeUnless { field.password }, readOnly = field.readOnly,
            password = field.password, multiline = field.multiline, nativeEditor = native), field = field)
        return at
    }

    internal fun fieldHit(field: TextField, at: Rect, id: String = field.id, action: () -> Unit) {
        addHit(Hit(id, at, field.label, Role.FIELD, action, subject = scope).also { it.editor = field })
    }

    /** Keep the logical origin and collection hooks while replacing just this group's drawing sink. */
    internal fun groupLayer(at: Rect, transform: Affine?, sink: Canvas?, draw: () -> Unit) {
        // A plain rectangular group is also the clipping boundary of a retained UI region.
        if (transform != null || sink != null) paintTrace?.complex()
        val outer = limit
        val parent = layer
        val original = canvas
        val box = absolute(at)
        if (transform != null) {
            val absolute = Affine.translation(origin.x, origin.y) * transform * Affine.translation(-origin.x, -origin.y)
            layer = SceneLayer(absolute, outer, parent)
            limit = box
        } else limit = if (outer == null) box else outer.intersection(box) ?: Rect(0.0, 0.0, 0.0, 0.0)
        canvas = sink ?: original
        layerDepth++
        try { draw() } finally {
            layerDepth--
            canvas = original
            limit = outer
            layer = parent
        }
    }

    /** Clip drawing and hit testing to [at]. Within [draw], its top left becomes the origin. */
    fun inside(at: Rect, draw: () -> Unit) {
        val clip = visible(at)
        // Drawing-only transforms can move this box into the raster while its input
        // coordinates stay outside. Run the painter under an empty input clip.
        if (clip == null && (!suspendNative || !(at.w > 0.0 && at.h > 0.0))) return
        val before = origin
        val outer = limit
        val outside = drawingOutsideInput
        val previous = acceptsInput
        canvas.save()
        try {
            if (clip == null) {
                drawingOutsideInput = true
                acceptsInput = false
            }
            limit = clip ?: Rect(0.0, 0.0, 0.0, 0.0)
            origin = before + at.topLeft
            canvas.clip(at)
            canvas.translate(at.x, at.y)
            draw()
        } finally {
            origin = before
            limit = outer
            drawingOutsideInput = outside
            if (clip == null) acceptsInput = previous
            canvas.restore()
        }
    }

    fun active(id: String) = hover == id && (pressed == null || pressed == id)

    fun hit(id: String, area: Rect, name: String = id, action: () -> Unit) =
        item(id, area, name, action = action)

    fun item(
        id: String, area: Rect, name: String, selected: Boolean = false, enabled: Boolean = true,
        parent: String? = null, index: Int = -1, count: Int = 0, subject: String? = null,
        role: Role = Role.ITEM, focused: Boolean = false, hint: String? = null,
        onFocus: (() -> Unit)? = null, action: () -> Unit,
    ) {
        val at = visible(area) ?: return
        val owner = scoped(subject)
        val hit = if (enabled) addHit(Hit(id, at, name, role, action, hint = hint, subject = owner)) else null
        if (describing) record(ControlInfo(id, at, name, role, enabled, selected, focused, parent,
            hint = hint, index = index, count = count, subject = owner), hit, onFocus = onFocus)
    }

    /** [move] receives press, motion and final release in the original local coordinates.
     * Commit the preview in [finish] and discard it in [cancel]. */
    fun drag(id: String, area: Rect, name: String = id, cancel: () -> Unit = {},
             finish: () -> Unit = {}, accessible: Boolean = true, move: (Pt) -> Unit) {
        val base = origin
        val hit = Hit(id, visible(area) ?: return, name, Role.DRAG_HANDLE, finish,
            track = { move(it - base) }, cancel = cancel, subject = scope)
        val placed = addHit(hit) ?: return
        if (accessible && describing) record(ControlInfo(id, hit.at, name, hit.role, subject = scope), placed)
    }

    @FrameworkApi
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
                placed.resizeAxis = layer?.direction(resizeAxis) ?: resizeAxis
            }
        }
    }

    /** Draw into the host's already borrowed native context in the same order as Scene
     * primitives. A modal may defer the block until this draw ends. Capture only values and
     * a context valid for the whole host draw. Never register input or modify state here.
     * Measurement-only passes skip the block. */
    fun drawNative(draw: () -> Unit) {
        if (layoutOnly) return
        paintTrace?.complex()
        val sink = canvas
        if (sink is ModalCommands) sink.native(draw) else sink.nativeDrawing(draw)
    }

    fun fill(box: Rect, color: Rgba) {
        if (box.w > 0 && box.h > 0 && paintTrace?.paint(absolute(box), limit, color) != false)
            canvas.fill(box, color)
    }

    @FrameworkApi
    fun circle(center: Pt, radius: Double, color: Rgba) {
        if (paintTrace?.paint(absolute(Rect(center.x - radius, center.y - radius, 2 * radius, 2 * radius)),
                limit, color, PaintTrace.CIRCLE) != false) canvas.circle(center, radius, color)
    }

    fun rounded(box: Rect, color: Rgba, corner: Double = 6.0) {
        val n = minOf(corner, box.w / 2, box.h / 2)
        if (n <= 0) return fill(box, color)
        fill(Rect(box.left + n, box.y, box.w - 2 * n, box.h), color)
        fill(Rect(box.x, box.top + n, box.w, box.h - 2 * n), color)
        for (x in listOf(box.left + n, box.right - n)) for (y in listOf(box.top + n, box.bottom - n))
            circle(Pt(x, y), n, color)
    }

    fun label(words: String, box: Rect, size: Double = 13.0, color: Rgba = colors.text,
              strong: Boolean = false, center: Boolean = false) =
        label(words, box, size, color, strong, center, italic = false)

    fun label(words: String, box: Rect, size: Double = 13.0, color: Rgba = colors.text,
              strong: Boolean = false, center: Boolean = false, italic: Boolean) {
        if (words.isEmpty() || box.w < 4 || box.h < 1) return
        val line = words.substringBefore('\n')
        if (line.isEmpty() || !textVisible(line, box, size, color, PaintTrace.TEXT, strong, center, italic)) return
        if (italic) canvas.text(line, box, size, color, strong, center, true)
        else canvas.text(line, box, size, color, strong, center)
    }

    private fun textVisible(line: String, box: Rect, size: Double, color: Rgba, kind: Int,
                            strong: Boolean, center: Boolean, italic: Boolean): Boolean {
        val trace = paintTrace ?: return true
        // Retain the exact line box for comparisons. PaintTrace expands it for visibility.
        return trace.paint(absolute(box), limit, color,
            kind + (if (italic) 4 else 0) + (if (strong) 2 else 0) + (if (center) 1 else 0), size, line)
    }

    fun curve(from: Pt, c1: Pt, c2: Pt, to: Pt, color: Rgba, width: Double = 1.5) {
        if (!(width > 0.0)) return
        val trace = paintTrace
        if (trace != null) {
            val points = listOf(from, c1, c2, to)
            if (!trace.paint(absolute(Rect.bounding(points).outset(width / 2)), limit, color,
                    PaintTrace.CURVE, width, curve = points)) return
        }
        canvas.curve(from, c1, c2, to, width, color)
    }

    fun segment(from: Pt, to: Pt, color: Rgba, width: Double = 1.5) =
        curve(from, from, to, to, color, width)

    /** Native text advances in logical units. Custom hosts may omit measurement. */
    fun labelWidth(words: String, size: Double = 13.0, strong: Boolean = false): Double? {
        paintTrace?.let { it.measurements++ }
        return canvas.labelWidth(words.substringBefore('\n'), size, strong)
    }

    fun labelWidth(words: String, size: Double = 13.0, strong: Boolean = false, italic: Boolean): Double? {
        if (!italic) return labelWidth(words, size, strong)
        paintTrace?.let { it.measurements++ }
        return canvas.labelWidth(words.substringBefore('\n'), size, strong, true)
    }

    fun fixedWidth(words: String, size: Double = 12.0): Double? {
        paintTrace?.let { it.measurements++ }
        return canvas.fixedWidth(words.substringBefore('\n'), size)
    }

    fun fixedWidth(words: String, size: Double = 12.0, strong: Boolean = false, italic: Boolean = false): Double? {
        if (!strong && !italic) return fixedWidth(words, size)
        paintTrace?.let { it.measurements++ }
        return canvas.fixedWidth(words.substringBefore('\n'), size, strong, italic)
    }

    fun fixed(words: String, box: Rect, size: Double = 12.0, color: Rgba = colors.text, center: Boolean = false) =
        fixed(words, box, size, color, center, strong = false, italic = false)

    fun fixed(words: String, box: Rect, size: Double = 12.0, color: Rgba = colors.text, center: Boolean = false,
              strong: Boolean = false, italic: Boolean = false) {
        if (words.isEmpty() || box.w <= 3 || box.h < 1) return
        val line = words.substringBefore('\n')
        if (!textVisible(line, box, size, color, PaintTrace.FIXED, strong, center, italic)) return
        if (strong || italic) canvas.fixed(line, box, size, color, center, strong, italic)
        else canvas.fixed(line, box, size, color, center)
    }

    fun button(id: String, title: String, at: Rect, on: Boolean = false, enabled: Boolean = true,
               danger: Boolean = false, name: String = title, selected: Boolean = false,
               hint: String? = null, subject: String? = null, role: Role = Role.BUTTON, action: () -> Unit) {
        if (at.w < 8 || at.h <= 0) return
        when {
            (on || selected) && enabled -> rounded(at, colors.strong)
            enabled && active(id) -> rounded(at, if (id == pressed) colors.pressed else colors.hover)
        }
        val ink = when {
            !enabled -> colors.disabled
            on || selected -> colors.onStrong
            danger -> colors.danger
            else -> colors.text
        }
        label(title, at, if (title == "＋" || title == "−") 17.0 else 13.0, ink, center = true)
        item(id, at, name, selected, enabled, subject = subject, role = role, hint = hint, action = action)
    }

    /** A Done action scoped to the current native editing session, including multiline fields.
     * It can disappear when the editor ends. Commit the final native text before calling onSubmit. */
    fun submitButton(
        id: String, title: String, at: Rect, field: TextField, on: Boolean = false, enabled: Boolean = true,
        name: String = title, hint: String? = null, subject: String? = null,
    ) {
        val host = nativeSurface
        val request = host?.requestFor(field)
        val start = targets.size
        button(id, title, at, on, enabled && request != null, name = name, hint = hint, subject = subject) {
            if (request != null) host.submit(request)
        }
        if (targets.size > start) targets.last().submission = request
    }

    internal fun focusRing(box: Rect) {
        if (box.w < 4 || box.h < 4) return
        val ink = colors.strong
        fill(Rect(box.x, box.y, box.w, 1.0), ink)
        fill(Rect(box.x, box.bottom - 1, box.w, 1.0), ink)
        fill(Rect(box.x, box.y, 1.0, box.h), ink)
        fill(Rect(box.right - 1, box.y, 1.0, box.h), ink)
    }

    fun line(x: Double, y: Double, w: Double, h: Double = 1.0) = fill(Rect(x, y, w, h), colors.hairline)
}
