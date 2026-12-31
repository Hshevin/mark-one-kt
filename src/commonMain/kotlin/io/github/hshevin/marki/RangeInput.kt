package io.github.hshevin.marki

/**
 * Input for a value on a track. [valueAt] receives the pointer in the original, unclipped
 * local bounds (top left is zero), including positions outside the track during capture.
 * Project or snap it to a finite value. The range clamps that value before [onChange].
 *
 * Pointer input starts with [onBegin], previews through [onChange] and ends with either
 * [onCommit] or [onCancel]. Cancellation receives the value at press. Keyboard and reader
 * changes commit directly. Capture application state, never a scene or drawing scope.
 */
class RangeInput(
    val range: ControlRange,
    val valueAt: (point: Pt, bounds: Rect) -> Double,
    val onChange: (Double) -> Unit,
    val onBegin: () -> Unit = {},
    val onCancel: (Double) -> Unit = onChange,
    val onCommit: (Double) -> Unit = {},
) {
    init {
        with(range) {
            require(minimum.isFinite() && maximum.isFinite() && maximum > minimum &&
                (maximum - minimum).isFinite() && current in minimum..maximum && step.isFinite() && step > 0)
        }
    }
}

/** Register a slider in an existing scene. A drag handle with a range is exposed as a
 * slider by the native bridges. The caller supplies its appearance and observable value. */
fun Scene.rangeInput(
    id: String, name: String, area: Rect, input: RangeInput,
    enabled: Boolean = true, subject: String? = null, hint: String? = null,
) {
    require(id.isNotBlank() && name.isNotBlank())
    if (!acceptsInput || nativeClip(area) == null) return
    if (subject == null) installRange(id, name, area, input, enabled, hint)
    else scope(subject) { installRange(id, name, area, input, enabled, hint) }
}

private fun Scene.installRange(
    id: String, name: String, area: Rect, input: RangeInput, enabled: Boolean, hint: String?,
) {
    val range = input.range
    val host = nativeSurface
    if (!enabled) {
        if (describing) describe(ControlInfo(id, area, name, Role.DRAG_HANDLE, enabled = false, range = range, hint = hint))
        return
    }
    val bounds = Rect(0.0, 0.0, area.w, area.h)
    var current = range.current
    var initial: Double? = null
    fun update(next: Double) {
        current = next
        input.onChange(next)
        host?.invalidateContent()
    }
    previewDrag(id, area, name, cancel = {
        val prior = initial
        initial = null
        if (prior != null) {
            current = prior
            input.onCancel(prior)
            host?.invalidateContent()
        }
    }, finish = {
        val started = initial != null
        initial = null
        if (started) input.onCommit(current)
    }) { point ->
        val value = input.valueAt(point - area.topLeft, bounds)
        if (!value.isFinite()) return@previewDrag
        if (initial == null) {
            initial = current
            input.onBegin()
        }
        if (initial != null) update(value.coerceIn(range.minimum, range.maximum))
    }
    if (describing) adjustable(id, name, area, Role.DRAG_HANDLE, range, null, { current }, hint) { next ->
        update(next)
        input.onCommit(next)
    }
}

internal val ControlInfo.slider get() = range != null &&
    (role == Role.DRAG_HANDLE || role == Role.SPLITTER && Act.FOCUS in acts)
