package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.native.concurrent.ThreadLocal
import kotlin.reflect.KProperty

/** Observable UI-thread state. Replace immutable values in events. Equal values do not invalidate. */
class ObservableState<T>(initial: T) {
    private var stored = initial
    private val subscribers = mutableSetOf<UiObservation>()

    var value: T
        get() {
            Reading.current?.read(this)
            return stored
        }
        set(next) {
            requireEventWrite()
            if (stored == next) return
            stored = next
            for (observer in subscribers) observer.changed()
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
    var values: MutableSet<ObservableState<*>>? = null
    fun read(value: ObservableState<*>) {
        if (!observe) return
        val dependencies = values ?: mutableSetOf<ObservableState<*>>().also { values = it }
        dependencies += value
    }
}

/**
 * Optional read tracking for custom scenes. [UiState.paint] already tracks its own reads.
 * Use one instance per region. Only a successful pass replaces the previous subscriptions.
 * Call [clear] when unmounting a region. Closing the surface releases it automatically.
 */
class UiObservation(private val host: Surface) {
    constructor(window: Window) : this(window.surface)

    private var subscriptions: Set<ObservableState<*>> = emptySet()
    private var lifetime: Cancellation? = null
    private var revision = 0
    private var reading = false

    internal fun changed() = host.invalidateObserved()

    fun <T> observe(draw: () -> T): T {
        check(!reading && !host.closed) { "An observation requires a live, non-reentrant region" }
        val token = revision
        val previous = Reading.current
        val pass = ReadPass(true)
        Reading.current = pass
        reading = true
        try {
            val result = draw()
            if (revision == token && !host.closed) replace(pass.values ?: emptySet())
            return result
        } finally {
            reading = false
            Reading.current = previous
        }
    }

    private fun replace(next: Set<ObservableState<*>>) {
        for (state in subscriptions) if (state !in next) state.unsubscribe(this)
        for (state in next) if (state !in subscriptions) state.subscribe(this)
        subscriptions = next
        if (next.isEmpty()) {
            lifetime?.cancel()
            lifetime = null
        } else if (lifetime == null) lifetime = host.whenClosed(::clear)
    }

    fun clear() {
        revision++
        replace(emptySet())
    }
}

internal fun previewReads(draw: () -> Unit) {
    val previous = Reading.current
    Reading.current = ReadPass(false)
    try { draw() } finally { Reading.current = previous }
}

/** 将 stateOf 创建的值交给声明块。直接读取 value 或使用 by 委托也会自动跟踪。 */
fun <T> Ui.observe(state: ObservableState<T>, content: Ui.(T) -> Unit) = content(state.value)
