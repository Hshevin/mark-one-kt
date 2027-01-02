package io.github.hshevin.marki

enum class NotificationAvailability { AVAILABLE, UNAVAILABLE, DELEGATE_BUSY, CLOSED }
enum class NotificationAuthorization { NOT_DETERMINED, DENIED, AUTHORIZED, PROVISIONAL, FAILED, UNAVAILABLE }
enum class NotificationResult { SUBMITTED, NOT_AUTHORIZED, DENIED, SUPERSEDED, FAILED, UNAVAILABLE }

data class SystemNotification(val id: String, val title: String, val body: String, val sound: Boolean = false) {
    init { require(id.isNotBlank()) }
}

internal interface NotificationPeer {
    val availability: NotificationAvailability
    fun authorization(request: Boolean, done: (NotificationAuthorization) -> Unit)
    fun submit(notification: SystemNotification, done: (NotificationResult) -> Unit)
    fun withdraw(id: String)
    fun close()
}

internal expect fun notificationPeer(showInForeground: Boolean, click: (String) -> Unit): NotificationPeer?

/** Create on the UI thread before application launch completes. Keep alive until shutdown. */
fun systemNotifications(showInForeground: Boolean = true, onClick: (String) -> Unit): SystemNotifications =
    SystemNotifications(MainLoop::post, onClick) { notificationPeer(showInForeground, it) }

/** All calls, including close, belong to the UI thread. Closing drops outstanding callbacks. */
class SystemNotifications internal constructor(
    private val post: (() -> Unit) -> Unit,
    private var onClick: ((String) -> Unit)?,
    connect: ((String) -> Unit) -> NotificationPeer?,
) : AutoCloseable {
    private val pending = mutableMapOf<String, Any>()
    private var peer = connect { id -> dispatch { onClick?.invoke(id) } }

    val availability: NotificationAvailability
        get() = if (onClick == null) NotificationAvailability.CLOSED
            else peer?.availability ?: NotificationAvailability.UNAVAILABLE

    private fun dispatch(action: () -> Unit) = post {
        if (onClick != null) action()
    }

    fun authorization(done: (NotificationAuthorization) -> Unit) = settings(false, done)

    fun requestAuthorization(done: (NotificationAuthorization) -> Unit) = settings(true, done)

    private fun settings(request: Boolean, done: (NotificationAuthorization) -> Unit) {
        when (availability) {
            NotificationAvailability.CLOSED -> return
            NotificationAvailability.AVAILABLE -> peer!!.authorization(request) { status -> dispatch { done(status) } }
            else -> done(NotificationAuthorization.UNAVAILABLE)
        }
    }

    /** Reusing an id replaces the previous request, even if its settings query is still pending. */
    fun send(notification: SystemNotification, done: (NotificationResult) -> Unit) {
        if (availability == NotificationAvailability.CLOSED) return
        val id = notification.id
        val ticket = Any()
        pending[id] = ticket
        authorization { status ->
            if (pending[id] !== ticket) return@authorization done(NotificationResult.SUPERSEDED)
            pending.remove(id)
            when {
                availability != NotificationAvailability.AVAILABLE -> done(NotificationResult.UNAVAILABLE)
                status == NotificationAuthorization.DENIED -> done(NotificationResult.DENIED)
                status == NotificationAuthorization.NOT_DETERMINED -> done(NotificationResult.NOT_AUTHORIZED)
                status == NotificationAuthorization.AUTHORIZED || status == NotificationAuthorization.PROVISIONAL ->
                    peer!!.submit(notification) { result -> dispatch { done(result) } }
                else -> done(NotificationResult.FAILED)
            }
        }
    }

    fun withdraw(id: String): NotificationResult {
        if (availability != NotificationAvailability.AVAILABLE) return NotificationResult.UNAVAILABLE
        pending.remove(id)
        peer!!.withdraw(id)
        return NotificationResult.SUBMITTED
    }

    override fun close() {
        onClick = null
        pending.clear()
        peer?.close()
        peer = null
    }
}
