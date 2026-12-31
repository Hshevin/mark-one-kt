package io.github.hshevin.marki.spi

import io.github.hshevin.marki.*

/** An identity survives a re-layout. It cannot access or reactivate its input registry. */
@FrameworkApi
interface RegionLifetime {
    val live: Boolean
}

/** The provider owns behavior. The surface chooses a single recipient per event. */
@FrameworkApi
interface RegionInput {
    val hasPriority: Boolean
    val keyCandidate: Boolean
    val hasSelection: Boolean
    fun key(event: Key): Boolean
    fun fieldKey(field: TextField, event: Key): Boolean
    fun contains(at: Pt): Boolean
    fun scroll(at: Pt, dx: Double, dy: Double): Boolean
    fun blur()
    fun unmount()
}

/** Optional directional traversal for an already focused subtree. The opaque
 * destination belongs to its provider, not to the surface or a platform peer. */
@FrameworkApi
interface FocusTraversal {
    fun moveFocus(event: Key, from: SemanticNode?, destination: Any?): Boolean
}

/** One mount per region. Registration and rollback never leave the core's call stack.
 * A failed presentation withdraws actions while preserving the active edit and IME. */
@FrameworkApi
class RegionBinding(private val host: Surface?, internal val receiver: RegionInput) {
    private var owner: InputOwner? = null
    private var generation: Long? = null
    val rejected get() = generation != null && generation != host?.frameRecovery?.generation
    val active get() = owner?.live == true && host?.closed != true && !rejected &&
        host?.frameRecovery?.failed != true && (host?.hasModal != true || host.modalInput === owner)

    fun declare(scene: Scene, opaque: Boolean, draw: (RegionLifetime, Boolean) -> Boolean) {
        val surface = scene.nativeSurface ?: host
        val previous = owner
        val next = previous?.takeIf { it.matches(scene.controls.inputOwner, surface) }
            ?: InputOwner(scene.controls.inputOwner, surface)
        val registration = scene.controls.Registration(next, scene)
        var published = false
        try {
            // Reserve the parent before the children. An explicitly routed panel owns
            // its own dispatch and coordinate conversion, even inside a live window.
            if (host != null && scene.nativeSurface === host && !scene.controls.delegatedInput)
                host.regions.mount(next, this, opaque)
            if (!draw(next, previous === next)) return
            published = true
            owner = next
            generation = host?.frameRecovery?.generation
            if (previous !== next) previous?.retire()
        } finally {
            registration.finish(published)
        }
    }

    private var choosing: InputOwner? = null

    /** Only the selected entry may replace its own modal, on the original mount.
     * Never clear the surface's modal barrier between the two presentations. */
    fun menu(entries: List<MenuEntry>, choose: (MenuEntry) -> Unit): MenuLayer = MenuSession(entries).also { menu ->
        menu.onChoose = { entry ->
            val previous = choosing
            choosing = owner
            try { choose(entry) } finally { choosing = previous }
        }
    }

    /** A menu presented from outside the declaration must still belong to this mount
     * after any synchronous edit or layout callbacks. */
    val popupOwner: RegionLifetime? get() {
        val mounted = owner ?: return null
        val replacing = choosing != null
        if (!active || (if (replacing) choosing !== mounted else receiver.hasPriority)) return null
        return mounted.takeIf { host?.regions?.canPresentPopup(it, replacing) != false }
    }

    fun owns(lifetime: RegionLifetime) = owner === lifetime
    fun requestFocus(destination: Any, reveal: () -> Unit): Boolean {
        val mounted = owner ?: return false
        if (!active) return false
        return host?.traversal?.requestMove(mounted, destination, reveal) == true
    }

    val destination: Any? get() = host?.traversal?.move?.takeIf { it.owner === owner }?.destination

    /** Match a freshly declared, visible target before drawing its focus ring. */
    fun acceptFocus(scene: Scene, destination: Any, id: String): Boolean {
        val move = host?.traversal?.declaringMove ?: return false
        if (scene.nativeSurface !== host || scene.controls.inputOwner !== move.owner || move.owner !== owner ||
            move.destination !== destination || !move.owner.live || !scene.acceptsInput) return false
        move.id = id
        return true
    }
    fun select(wheel: Boolean) { host?.regions?.select(owner, wheel) }
    fun offered() = host?.regions?.offer(this) != false

    internal fun unmount(previous: InputOwner) {
        if (owner === previous) receiver.unmount()
    }

    fun clear() {
        val previous = owner
        generation = null
        owner = null
        previous?.retire()
    }
}

/** Optional layout order. No scene, hits or actions are needed to reveal a declared stop. */
@FrameworkApi
interface TabTraversal {
    fun tabStops(fields: Boolean, visit: (TabStop, (Boolean) -> Boolean) -> Unit)
}

@FrameworkApi
class TabStop(
    val id: String, val role: Role, val subject: String?, val field: TextField?,
    val side: Int = 0, val block: Boolean = false, val parent: String? = null,
    val revision: Any? = null,
)

@FrameworkApi
fun scopedSubject(prefix: String?, subject: String?): String? = when {
    prefix == null -> subject
    subject == null -> prefix
    else -> "${prefix.length}:$prefix$subject"
}

/** Mark the dynamically published bindings without adding a reader node. */
@FrameworkApi
fun Scene.tabBlock(id: String, draw: () -> Unit) {
    val previous = controls.tabBlock
    if (previous == null) controls.tabBlock = id
    try { draw() } finally { controls.tabBlock = previous }
}
