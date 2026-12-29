package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** One typed slot per local ID and scope. Keep this descriptor outside the declaration.
 * A different descriptor always starts a fresh lifetime, even with the same name. */
class LocalKey<T : Any>(val id: String, internal val dispose: (T) -> Unit = {}) {
    init { require(id.isNotBlank()) { "A local state key needs a name" } }
}

/** 按所在作用域保留组件自己的状态。把 LocalKey 放在声明外，key 改变或组件移除时释放旧值。 */
fun <T : Any> Ui.remember(slot: LocalKey<T>, key: Any? = Unit, create: () -> T): T {
    val path = ids.scope(slot.id).prefix
    val locals = checkNotNull(registry.locals) { "Declare local state inside the current UiState" }
    val value = locals.get(path, slot, key, create)
    registry.recording?.retain(path)
    return value
}

/** A committed mount keeps values and their keys, never the declaration or initializer. */
internal class LocalStore {
    private class Item<T : Any>(val slot: LocalKey<T>, val key: Any?, val value: T) {
        fun release() = slot.dispose(value)
    }

    private var current: Map<String, Item<*>> = emptyMap()
    private var mount: RegionLifetime? = null
    private var subject: String? = null
    private var pending: Pass? = null
    private var generation = 0

    fun clear() {
        generation++
        val old = current
        current = emptyMap()
        mount = null
        subject = null
        val pass = pending
        pending = null
        try { pass?.finish(false) } finally { release(old, emptyMap()) }
    }

    private fun release(previous: Map<String, Item<*>>, retained: Map<String, Item<*>>) {
        var failure: Throwable? = null
        for ((path, entry) in previous) if (retained[path] !== entry) {
            try { entry.release() } catch (error: Throwable) {
                val prior = failure
                if (prior == null) failure = error
                else if (prior !== error) prior.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }

    /** A frame may be cancelled while a sibling is being declared. New values belong
     * to this pass until all of the surrounding layout has completed successfully. */
    inner class Pass(private val owner: RegionLifetime, private val scope: String?) {
        private val version = generation
        private val prior = current
        private val reuse = mount === owner && subject == scope
        private var next: MutableMap<String, Item<*>>? = null
        private var complete = false
        private var creating = false
        val needed get() = prior.isNotEmpty() || next != null

        init { check(pending == null) { "Declare each mounted UiState only once in a frame" } }

        private fun add(path: String, item: Item<*>) {
            val entries = next ?: mutableMapOf<String, Item<*>>().also { next = it }
            check(path !in entries) { "Duplicate local state '$path'" }
            entries[path] = item
        }

        @Suppress("UNCHECKED_CAST")
        fun <T : Any> get(path: String, slot: LocalKey<T>, key: Any?, create: () -> T): T {
            check(!complete && version == generation) { "This local state declaration has ended" }
            check(!creating) { "Create one local value at a time" }
            require(next?.containsKey(path) != true) { "Duplicate local state '$path'. Use keyed or idScope." }
            val saved = if (reuse) prior[path] else null
            // Identity of the invariant typed descriptor proves the stored type, including
            // generic arguments which a runtime class check could not distinguish.
            val item = if (saved != null && saved.slot === slot && saved.key == key)
                saved as Item<T>
            else {
                creating = true
                try { Item(slot, key, create()) } finally { creating = false }
            }
            add(path, item)
            return item.value
        }

        fun replay(path: String) {
            check(reuse)
            add(path, prior.getValue(path))
        }

        fun stage() {
            check(pending == null && !complete && version == generation)
            pending = this
        }

        fun finish(success: Boolean) {
            if (complete) return
            complete = true
            if (pending === this) pending = null
            val values = next.orEmpty()
            if (!success || !owner.live || generation != version) {
                release(values, prior)
                return
            }
            current = values
            mount = owner.takeIf { values.isNotEmpty() }
            subject = scope.takeIf { values.isNotEmpty() }
            release(prior, values)
        }
    }
}
