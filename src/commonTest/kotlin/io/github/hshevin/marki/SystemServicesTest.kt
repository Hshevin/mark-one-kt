package io.github.hshevin.marki

import kotlin.test.*

class SystemServicesTest {
    private val queue = ArrayDeque<() -> Unit>()
    private val results = mutableListOf<NotificationResult>()
    private val clicks = mutableListOf<String>()
    private val queries = mutableListOf<Boolean>()
    private val submitted = mutableListOf<String>()
    private var closes = 0
    private var status = NotificationAuthorization.AUTHORIZED
    private lateinit var click: (String) -> Unit
    private val notices = SystemNotifications(queue::addLast, clicks::add) {
        click = it
        object : NotificationPeer {
            override val availability = NotificationAvailability.AVAILABLE
            override fun authorization(request: Boolean, done: (NotificationAuthorization) -> Unit) {
                queries += request
                done(status)
            }
            override fun submit(notification: SystemNotification, done: (NotificationResult) -> Unit) {
                submitted += notification.title
                done(NotificationResult.SUBMITTED)
            }
            override fun withdraw(id: String) { submitted += "withdraw $id" }
            override fun close() { closes++ }
        }
    }
    private val notice = SystemNotification("file", "first", "body")
    private fun drain() {
        while (queue.isNotEmpty()) queue.removeFirst()()
    }

    @Test fun onlyExplicitRequestsPromptAndDenialStopsSubmission() {
        status = NotificationAuthorization.NOT_DETERMINED
        notices.send(notice, results::add)
        status = NotificationAuthorization.DENIED
        var answer: NotificationAuthorization? = null
        notices.requestAuthorization { answer = it }
        notices.send(notice.copy(id = "second"), results::add)
        assertNull(answer)
        assertTrue(results.isEmpty())
        drain()
        assertEquals(listOf(false, true, false), queries)
        assertEquals(NotificationAuthorization.DENIED, answer)
        assertEquals(listOf(NotificationResult.NOT_AUTHORIZED, NotificationResult.DENIED), results)
        assertTrue(submitted.isEmpty())
    }

    @Test fun replacingAndWithdrawingInvalidatePendingQueries() {
        notices.send(notice, results::add)
        notices.send(notice.copy(title = "second"), results::add)
        notices.send(notice.copy(id = "other"), results::add)
        notices.withdraw("other")
        drain()
        assertEquals(listOf("withdraw other", "second"), submitted)
        assertEquals(listOf(NotificationResult.SUPERSEDED, NotificationResult.SUPERSEDED,
            NotificationResult.SUBMITTED), results)
    }

    @Test fun callbacksCrossTheUiQueueAndCheckLifetimeAtDelivery() {
        click("first")
        assertTrue(clicks.isEmpty())
        drain()
        notices.send(notice, results::add)
        queue.removeFirst()()
        click("queued")
        notices.authorization { fail() }
        notices.close()
        notices.close()
        click("late")
        drain()
        assertEquals(1, closes)
        assertEquals(NotificationAvailability.CLOSED, notices.availability)
        assertEquals(listOf("first"), clicks)
        assertTrue(results.isEmpty())
    }

    @Test fun unavailableDoesNotNeedAnEventLoop() {
        val unavailable = SystemNotifications({ fail() }, { fail() }) { null }
        assertEquals(NotificationAvailability.UNAVAILABLE, unavailable.availability)
        unavailable.send(notice, results::add)
        assertEquals(listOf(NotificationResult.UNAVAILABLE), results)
        assertEquals(NotificationResult.UNAVAILABLE, unavailable.withdraw("file"))
        unavailable.close()
    }

    @Test fun activitiesEndIndependentlyAndOnlyOnce() {
        var count = 2
        val first = SystemActivity { count-- }
        val second = SystemActivity { count-- }
        first.close()
        first.close()
        assertEquals(1, count)
        assertFalse(first.active)
        assertTrue(second.active)
        second.close()
        assertEquals(0, count)
    }
}
