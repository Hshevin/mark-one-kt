@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import platform.Foundation.*
import platform.UserNotifications.*
import platform.darwin.NSObject

internal actual fun notificationPeer(showInForeground: Boolean, click: (String) -> Unit): NotificationPeer? {
    check(NSThread.isMainThread)
    // currentNotificationCenter raises an Objective-C exception for bare executables.
    if (NSBundle.mainBundle.bundleIdentifier.isNullOrBlank()) return null
    return MacNotifications(UNUserNotificationCenter.currentNotificationCenter(), showInForeground, click)
}

private class MacNotifications(
    private val center: UNUserNotificationCenter,
    showInForeground: Boolean,
    click: (String) -> Unit,
) : NotificationPeer {
    // The system delegate is weak. Never take it from an existing host.
    private val delegate = if (center.delegate == null) NotificationDelegate(showInForeground, click).also {
        center.delegate = it
    } else null

    override val availability get() = if (delegate != null && center.delegate === delegate)
        NotificationAvailability.AVAILABLE else NotificationAvailability.DELEGATE_BUSY

    override fun close() {
        if (delegate != null && center.delegate === delegate) center.delegate = null
    }

    override fun authorization(request: Boolean, done: (NotificationAuthorization) -> Unit) {
        if (request) {
            center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound) { granted, error ->
                when {
                    granted -> done(NotificationAuthorization.AUTHORIZED)
                    error == null -> done(NotificationAuthorization.DENIED)
                    // An app in a temporary folder is refused without ever asking the user.
                    else -> authorization(false) { status ->
                        done(if (status == NotificationAuthorization.DENIED) status else NotificationAuthorization.FAILED)
                    }
                }
            }
        } else center.getNotificationSettingsWithCompletionHandler { settings ->
            done(when (settings?.authorizationStatus) {
                UNAuthorizationStatusNotDetermined -> NotificationAuthorization.NOT_DETERMINED
                UNAuthorizationStatusDenied -> NotificationAuthorization.DENIED
                UNAuthorizationStatusAuthorized, UNAuthorizationStatusEphemeral -> NotificationAuthorization.AUTHORIZED
                UNAuthorizationStatusProvisional -> NotificationAuthorization.PROVISIONAL
                else -> NotificationAuthorization.FAILED
            })
        }
    }

    override fun submit(notification: SystemNotification, done: (NotificationResult) -> Unit) {
        val content = UNMutableNotificationContent().apply {
            setTitle(notification.title)
            setBody(notification.body)
            if (notification.sound) setSound(UNNotificationSound.defaultSound())
        }
        val request = UNNotificationRequest.requestWithIdentifier(notification.id, content, null)
        center.addNotificationRequest(request) { error ->
            done(when {
                error == null -> NotificationResult.SUBMITTED
                error.denied() -> NotificationResult.DENIED
                else -> NotificationResult.FAILED
            })
        }
    }

    override fun withdraw(id: String) {
        center.removePendingNotificationRequestsWithIdentifiers(listOf(id))
        center.removeDeliveredNotificationsWithIdentifiers(listOf(id))
    }
}

private fun NSError.denied() = domain == UNErrorDomain && code == UNErrorCodeNotificationsNotAllowed

private class NotificationDelegate(
    private val showInForeground: Boolean,
    private val click: (String) -> Unit,
) : NSObject(), UNUserNotificationCenterDelegateProtocol {
    override fun userNotificationCenter(
        center: UNUserNotificationCenter,
        willPresentNotification: UNNotification,
        withCompletionHandler: (ULong) -> Unit,
    ) {
        withCompletionHandler(if (showInForeground) UNNotificationPresentationOptionBanner or
            UNNotificationPresentationOptionList or UNNotificationPresentationOptionSound else 0uL)
    }

    override fun userNotificationCenter(
        center: UNUserNotificationCenter,
        didReceiveNotificationResponse: UNNotificationResponse,
        withCompletionHandler: () -> Unit,
    ) {
        if (didReceiveNotificationResponse.actionIdentifier == UNNotificationDefaultActionIdentifier)
            click(didReceiveNotificationResponse.notification.request.identifier)
        withCompletionHandler()
    }
}
