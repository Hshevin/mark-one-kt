@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import platform.Foundation.*
import kotlin.test.*

class MacSystemServicesTest {
    @Test fun bareExecutableCannotUseTheNotificationCenter() {
        assertTrue(NSBundle.mainBundle.bundleIdentifier.isNullOrBlank())
        systemNotifications { fail() }.use {
            assertEquals(NotificationAvailability.UNAVAILABLE, it.availability)
        }
    }

    @Test fun rejectNonLocalOrMissingFilesBeforeCallingWorkspace() {
        for (path in listOf("relative", "https://example.invalid", "//share", "/foo\u0000bar", "file:///tmp"))
            assertEquals(FileActionResult.INVALID_PATH, openFile(path))
        assertEquals(FileActionResult.INVALID_PATH, revealFiles(emptyList()))
        val missing = "/tmp/${NSUUID().UUIDString}"
        assertEquals(FileActionResult.NOT_FOUND, revealFiles(listOf("/tmp", missing)))
        assertEquals(FileActionResult.NOT_FOUND, openFile(missing))
    }

    @Test fun activitiesCanOverlap() {
        beginActivity("MarkI test").use { first ->
            beginActivity("MarkI test background", ActivityLevel.ALLOW_IDLE_SLEEP).use {
                first.close()
                assertTrue(it.active)
            }
            assertFalse(first.active)
        }
    }

    @Test fun workerClicksReturnToTheMainThread() {
        lateinit var click: (String) -> Unit
        var result: String? = null
        SystemNotifications(MainLoop::post, {
            assertTrue(NSThread.isMainThread)
            result = it
        }) { click = it; null }.use {
            SerialQueue("notification test").run { click("worker") }
            assertNull(result)
            val limit = NSDate.dateWithTimeIntervalSinceNow(2.0)
            while (result == null && limit.timeIntervalSinceNow > 0)
                NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01))
            assertEquals("worker", result)
        }
    }
}
