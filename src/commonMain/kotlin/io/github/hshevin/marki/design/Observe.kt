@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*
import kotlin.concurrent.atomics.AtomicReference
import kotlin.native.concurrent.ThreadLocal
import kotlin.reflect.KProperty

/** Observable UI-thread state. Replace immutable values in events. Equal values do not invalidate. */
class ObservableState<T>(initial: T) {
    private var stored = initial
    private val subscribers = mutableSetOf<UiObservation>()

    // The first read reserves the value until its pass ends, including the time before
    // subscriptions commit. A thread token never retains a window, worker or read stack.
    private val owner = AtomicReference<Any?>(null)
    private var claims = 0

    internal fun acquire() {
        val here = Reading.thread
        val current = owner.load()
        check(current === here || current == null && owner.compareAndSet(null, here)) {
            "Change an observed state on its UI thread. Use Surface.post or Window.post"
        }
        claims++
    }

    internal fun release() {
        if (--claims == 0) owner.store(null)
    }

    internal var revision = 0L
        private set

    var value: T
        get() {
            Reading.current?.read(this)
            return stored
        }
        set(next) {
            requireEventWrite()
            acquire()
            try {
                if (stored == next) return
                stored = next
                revision++
                for (observer in subscribers) observer.changed(this)
            } finally { release() }
        }

    operator fun getValue(owner: Any?, property: KProperty<*>) = value
    operator fun setValue(owner: Any?, property: KProperty<*>, next: T) { value = next }

    // The subscribing pass already owns a claim, and hands one over to each observer.
    internal fun subscribe(observer: UiObservation) {
        if (subscribers.add(observer)) claims++
    }
    internal fun unsubscribe(observer: UiObservation) {
        if (subscribers.remove(observer)) release()
    }
    internal val observerCount get() = subscribers.size
}

/** Retain outside the declaration or with [Ui.remember]. Supports `var label by stateOf("...")`. */
fun <T> stateOf(initial: T) = ObservableState(initial)

@ThreadLocal
private object Reading {
    val thread = Any()
    var current: ReadPass? = null
}

internal fun requireEventWrite() {
    check(Reading.current == null) { "Change UI state in an event, outside painting and layout" }
}

private class ReadPass(private val observe: Boolean) {
    var painting = false
    var visualReads: MutableSet<ObservableState<*>>? = null
    var region: StateReads? = null
    var values: MutableMap<ObservableState<*>, Rect?>? = null
    private var held: MutableMap<ObservableState<*>, Long>? = null

    private fun hold(value: ObservableState<*>) {
        if (!observe) return
        val claimed = held ?: mutableMapOf<ObservableState<*>, Long>().also { held = it }
        if (value in claimed) return
        value.acquire()
        claimed[value] = value.revision
    }

    fun changedSinceRead() = held?.any { (state, version) -> state.revision != version } == true

    fun finish() { held?.keys?.forEach { it.release() } }

    fun read(value: ObservableState<*>) {
        if (painting && observe) {
            val ink = visualReads ?: mutableSetOf<ObservableState<*>>().also { visualReads = it }
            ink += value
        }
        val reads = region
        if (reads == null) subscribe(value, null) else {
            hold(value)
            reads.record(value)
        }
    }

    fun subscribe(value: ObservableState<*>, area: Rect?) {
        if (!observe) return
        hold(value)
        val dependencies = values ?: mutableMapOf<ObservableState<*>, Rect?>().also { values = it }
        // One read outside a bounded declaration makes the entire subscription unbounded.
        dependencies[value] = if (area == null || value !in dependencies) area else dependencies[value]?.union(area)
    }
}

/** A pure input layout cannot retire subscriptions made only by a painter.
 * The next real paint replaces those reads, including a removed control. */
internal fun ControlDraw.paintObserved(block: ControlDraw.() -> Unit) {
    val pass = Reading.current ?: return block()
    val previous = pass.painting
    pass.painting = true
    try { block() } finally { pass.painting = previous }
}

/** A declaration, intrinsic measurement or width-specific flow can have a different read set.
 * Most layout phases read no state. Only allocate a map on the first read. */
internal class StateReads {
    private var revisions: MutableMap<ObservableState<*>, Long>? = null

    fun record(state: ObservableState<*>) {
        val values = revisions ?: mutableMapOf<ObservableState<*>, Long>().also { revisions = it }
        values[state] = state.revision
    }

    fun current() = revisions?.all { (state, revision) -> state.revision == revision } != false

    fun collect(block: () -> Unit) {
        val pass = checkNotNull(Reading.current)
        val previous = pass.region
        pass.region = this
        try { block() } finally { pass.region = previous }
    }

    /** A skipped phase still contributes its reads to this pass. */
    fun subscribe(area: Rect?) {
        val values = revisions ?: return
        val pass = checkNotNull(Reading.current)
        for (value in values.keys) pass.subscribe(value, area)
    }
}

/**
 * Optional read tracking for custom scenes. [UiState.paint] already tracks its own reads.
 * Use one instance per region. Only a successful pass replaces the previous subscriptions.
 * Call [clear] when unmounting a region. Closing the surface releases it automatically.
 */
class UiObservation(private val host: Surface) {
    constructor(window: Window) : this(window.contentSurface)

    private val thread = Reading.thread
    private var subscriptions: Map<ObservableState<*>, Rect?> = emptyMap()
    private var lifetime: Cancellation? = null
    private var revision = 0
    private var reading = false
    private var painted: Set<ObservableState<*>>? = null

    internal fun areaFor(state: ObservableState<*>) = subscriptions[state]
    // Standalone UiState can compare the complete input layout before asking the host to paint.
    // A free-standing observation has no such contract.
    internal var compareInk = false
    internal fun changed(state: ObservableState<*>) = host.observedValueChanged(areaFor(state), compareInk)

    fun <T> observe(draw: () -> T): T = collect(false, draw)

    internal fun <T> layout(measuring: Boolean, draw: () -> T): T = collect(true, draw, measuring)

    private fun <T> collect(layout: Boolean, draw: () -> T, measuring: Boolean = false): T {
        check(Reading.thread === thread) { "Observe on the UI thread that owns this region" }
        check(!reading && !host.closed) { "An observation requires a live, non-reentrant region" }
        val token = revision
        val previous = Reading.current
        val pass = ReadPass(true)
        Reading.current = pass
        reading = true
        var staged = false
        try {
            val result = draw()
            if (revision == token && !host.closed) {
                if (measuring) painted?.forEach { pass.subscribe(it, null) }
                val values = pass.values ?: emptyMap()
                if (layout && (values.isNotEmpty() || subscriptions.isNotEmpty())) {
                    staged = host.onLayoutResult { success ->
                        try {
                            if (success && revision == token && !host.closed) {
                                if (!measuring) painted = pass.visualReads
                                replace(values)
                                // A later sibling or the end of an editor can update a new
                                // dependency after the draw but before its first subscription.
                                if (pass.changedSinceRead()) host.observedValueChanged(null, compareInk = false)
                            }
                        } finally { pass.finish() }
                    }
                }
                if (!staged) {
                    if (!measuring) painted = pass.visualReads
                    replace(values)
                }
            }
            return result
        } finally {
            if (!staged) pass.finish()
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
        check(Reading.thread === thread) { "Clear observations on the UI thread that owns this region" }
        revision++
        painted = null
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
