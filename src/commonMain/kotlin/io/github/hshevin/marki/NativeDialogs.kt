package io.github.hshevin.marki

import kotlin.native.concurrent.ThreadLocal

internal interface DialogPeer {
    val dialogOwner: Any get() = this
    fun chooseSaveDestination(options: SaveFileOptions): SaveFileSelection? = null
    fun showSave(options: SaveFileOptions, done: (SaveFileSelection?) -> Unit) = done(chooseSaveDestination(options))
    fun print(session: PrintSession): PrintResult = PrintResult.Failed("Printing unavailable on this host")
    fun showPrint(session: PrintSession, done: (PrintResult) -> Unit) = done(session.run { print(session) })
}

// A single native parent may contain several independently mounted MarkI surfaces.
@ThreadLocal
private object DialogOwners {
    val pending = mutableSetOf<Any>()
}

/**
 * Borrow a window owned by the application. Create on its UI thread via nativeDialogs(parent).
 * Closing this binding never closes its parent. Closing the window also retires the binding.
 */
class NativeDialogs internal constructor(
    peer: DialogPeer, private val available: () -> Boolean = { true },
) : AutoCloseable {
    private val thread = DialogOwners
    private var peer: DialogPeer? = peer
    private var reserved: Any? = null
    private var showing = false
    internal var detach: (() -> Unit)? = null
    val closed get() = peer == null
    internal val busy get() = peer?.dialogOwner in thread.pending
    private val active get() = !closed && available()

    private fun reserve(): Boolean {
        check(thread === DialogOwners) { "Use dialogs on their owning UI thread" }
        if (!active || reserved != null) return false
        val key = checkNotNull(peer).dialogOwner
        if (!thread.pending.add(key)) return false
        reserved = key
        return true
    }

    private fun release() {
        reserved?.let { thread.pending.remove(it) }
        reserved = null
        showing = false
    }

    internal fun <T> pick(show: () -> T): T? {
        if (!reserve()) return null
        showing = true
        return try { show().takeIf { active } } finally { release() }
    }

    internal fun <T> queue(result: (T) -> Unit, show: (DialogPeer, (T) -> Unit) -> Unit): Boolean {
        if (!reserve()) return false
        var completed = false
        fun finish(value: T) {
            if (completed) return
            completed = true
            release()
            if (active) result(value)
        }
        try {
            MainLoop.post {
                if (!active) return@post release()
                showing = true
                try {
                    show(checkNotNull(peer), ::finish)
                } catch (failure: Throwable) {
                    if (!completed) release()
                    throw failure
                }
            }
        } catch (failure: Throwable) {
            release()
            throw failure
        }
        return true
    }

    fun chooseSaveFile(options: SaveFileOptions, result: (String?) -> Unit) =
        chooseSaveDestination(options) { result(it?.path) }

    fun chooseSaveDestination(options: SaveFileOptions, result: (SaveFileSelection?) -> Unit) =
        queue(result) { owner, done -> owner.showSave(options, done) }

    fun print(document: PrintDocument, result: (PrintResult) -> Unit) =
        queue(result) { owner, done -> owner.showPrint(PrintSession(document) { active }, done) }

    internal fun parentClosed() {
        release()
        close()
    }

    override fun close() {
        check(thread === DialogOwners) { "Close dialogs on their owning UI thread" }
        if (closed) return
        peer = null
        // An open panel may still be unwinding a nested loop. Keep the parent busy until it returns.
        if (!showing) release()
        val remove = detach
        detach = null
        remove?.invoke()
    }
}
