@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import kotlin.native.OsFamily
import kotlin.native.Platform
import kotlin.test.*

class UnavailableServicesTest {
    @Test fun unsupportedPlatformsNeedNoDesktopSession() {
        if (Platform.osFamily == OsFamily.MACOSX) return
        assertEquals(FileActionResult.UNAVAILABLE, openFile("file"))
        assertEquals(FileActionResult.UNAVAILABLE, revealFiles(listOf("file")))
        beginActivity("test").use { assertFalse(it.active) }
        systemNotifications { fail() }.use {
            assertEquals(NotificationAvailability.UNAVAILABLE, it.availability)
            var status: NotificationAuthorization? = null
            it.requestAuthorization { value -> status = value }
            assertEquals(NotificationAuthorization.UNAVAILABLE, status)
        }
    }
}
