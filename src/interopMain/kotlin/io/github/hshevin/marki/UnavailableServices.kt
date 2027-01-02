package io.github.hshevin.marki

internal actual fun notificationPeer(showInForeground: Boolean, click: (String) -> Unit): NotificationPeer? = null

actual fun beginActivity(reason: String, level: ActivityLevel) = SystemActivity(null)

internal actual fun performFileAction(paths: List<String>, open: Boolean) = FileActionResult.UNAVAILABLE
