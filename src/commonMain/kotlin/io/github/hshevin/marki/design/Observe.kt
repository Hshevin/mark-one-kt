package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.native.concurrent.ThreadLocal
import kotlin.reflect.KProperty

/** Observable UI-thread state. Replace immutable values in events. Equal values do not invalidate. */
class ObservableState<T>(initial: T) {
    private var stored = initial
    private val subscribers = mutableSetOf<UiObservation>()
    internal var revision = 0L
        private set

    var value: T
        get() {
            Reading.current?.read(this)
            return stored
        }
        set(next) {
            requireEventWrite()
            if (stored == next) return
            stored = next
            revision++
            for (observer in subscribers) observer.changed(this)
        }

    operator fun getValue(owner: Any?, property: KProperty<*>) = value
    operator fun setValue(owner: Any?, property: KProperty<*>, next: T) { value = next }

    internal fun subscribe(observer: UiObservation) { subscribers += observer }
    internal fun unsubscribe(observer: UiObservation) { subscribers -= observer }
    internal val observerCount get() = subscribers.size
}

/** Keep this value outside the declaration block. Also supports Kotlin's `var label by stateOf("...")`. */
fun <T> stateOf(initial: T) = ObservableState(initial)

@ThreadLocal
private object Reading {
    var current: ReadPass? = null
}

internal fun requireEventWrite() {
    check(Reading.current == null) { "Change UI state in an event, outside painting and layout" }
}

private class ReadPass(private val observe: Boolean) {
    var region: MutableMap<ObservableState<*>, Long>? = null
    var values: MutableMap<ObservableState<*>, Rect?>? = null
    fun read(value: ObservableState<*>) {
        val reads = region
        if (reads != null) reads[value] = value.revision else subscribe(value, null)
    }

    fun subscribe(value: ObservableState<*>, area: Rect?) {
        if (!observe) return
        val dependencies = values ?: mutableMapOf<ObservableState<*>, Rect?>().also { values = it }
        // One read outside a bounded declaration makes the entire subscription unbounded.
        dependencies[value] = if (area == null || value !in dependencies) area else dependencies[value]?.union(area)
    }
}

internal fun regionReads(reads: MutableMap<ObservableState<*>, Long>, declare: () -> Unit) {
    val pass = checkNotNull(Reading.current)
    val previous = pass.region
    pass.region = reads
    try { declare() } finally { pass.region = previous }
}

/** Replayed declarations must contribute to the new read set too. */
internal fun subscribeReads(reads: Set<ObservableState<*>>, area: Rect?) {
    val pass = checkNotNull(Reading.current)
    for (value in reads) pass.subscribe(value, area)
}

// The single bridge to Surface damage tracking. Older hosts redraw the whole view.
private fun Surface.invalidateReads(@Suppress("UNUSED_PARAMETER") area: Rect?) = invalidateObserved()

/**
 * Optional read tracking for custom scenes. [UiState.paint] already tracks its own reads.
 * Use one instance per region. Only a successful pass replaces the previous subscriptions.
 * Call [clear] when unmounting a region. Closing the surface releases it automatically.
 */
class UiObservation(private val host: Surface) {
    constructor(window: Window) : this(window.surface)

    private var subscriptions: Map<ObservableState<*>, Rect?> = emptyMap()
    private var lifetime: Cancellation? = null
    private var revision = 0
    private var reading = false

    internal fun areaFor(state: ObservableState<*>) = subscriptions[state]
    internal fun changed(state: ObservableState<*>) = host.invalidateReads(areaFor(state))

    fun <T> observe(draw: () -> T): T {
        check(!reading && !host.closed) { "An observation requires a live, non-reentrant region" }
        val token = revision
        val previous = Reading.current
        val pass = ReadPass(true)
        Reading.current = pass
        reading = true
        try {
            val result = draw()
            if (revision == token && !host.closed) replace(pass.values ?: emptyMap())
            return result
        } finally {
            reading = false
            Reading.current = previous
        }
    }

    private fun replace(next: Map<ObservableState<*>, Rect?>) {
        for (state in subscriptions.keys) if (state !in next) state.unsubscribe(this)
        for (state in next.keys) if (state !in subscriptions) state.subscribe(this)
        subscriptions = next
        if (next.isEmpty()) {
            lifetime?.cancel()
            lifetime = null
        } else if (lifetime == null) lifetime = host.whenClosed(::clear)
    }

    fun clear() {
        revision++
        replace(emptyMap())
    }
}

internal fun previewReads(draw: () -> Unit) {
    val previous = Reading.current
    Reading.current = ReadPass(false)
    try { draw() } finally { Reading.current = previous }
}

/** 将 stateOf 创建的值交给声明块。直接读取 value 或使用 by 委托也会自动跟踪。 */
fun <T> Ui.observe(state: ObservableState<T>, content: Ui.(T) -> Unit) = content(state.value)
