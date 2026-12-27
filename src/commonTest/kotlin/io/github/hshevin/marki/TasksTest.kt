package io.github.hshevin.marki

import kotlin.test.*

class TasksTest {
    @Test fun postedWorkRunsInOrderBeforeTheNextSynchronousJob() {
        val queue = SerialQueue("kit.serial")
        val calls = mutableListOf<Int>()
        repeat(128) { n -> queue.post { calls += n } }
        assertEquals((0 until 128).toList(), queue.run { calls.toList() })
    }

    @Test fun aNestedRunCompletesBeforeTheOuterJobReturns() {
        val queue = SerialQueue("kit.nested")
        val calls = mutableListOf<String>()
        val answer = queue.run {
            calls += "begin"
            queue.post { calls += "later" }
            queue.run { calls += "inside"; 42 }.also { calls += "end" }
        }
        assertEquals(42, answer)
        assertEquals(listOf("begin", "inside", "end", "later"), queue.run { calls.toList() })
    }

    @Test fun aFailureReachesTheCallerAndTheQueueCanStillRun() {
        val queue = SerialQueue("kit.failure")
        val error = assertFailsWith<IllegalArgumentException> {
            queue.run { throw IllegalArgumentException("job failed") }
        }
        assertEquals("job failed", error.message)
        assertNull(queue.run<String?> { null })
    }
}
