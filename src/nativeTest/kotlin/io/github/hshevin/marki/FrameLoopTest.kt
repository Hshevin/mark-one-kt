@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import kotlinx.cinterop.toKString
import kotlin.test.*
import platform.posix.getenv

/** Run alone in an isolated graphical session. This test starts and stops a native event loop. */
class FrameLoopTest {
    @Test fun duplicateIdDuringAnEventLoopCanBeCorrectedAndTheWindowClosed() {
        if (getenv("MARKI_TEST_FRAME_LOOP")?.toKString() == "1") runCase()
    }

    internal fun runCase() {
        var errors = 0
        var bad = 0
        var message: String? = null
        var retry = false
        var isolated = false
        var recovered = false
        val design = DesignSystem()
        runWindow(design.options("marki.frame.loop", "Frame recovery", 400, 320)) { window ->
            val rows = stateOf(listOf("a", "b"))
            window.frameRecovery.onFailure = { failure ->
                errors++
                message = failure.message
                isolated = window.surface.targets.isEmpty() && window.surface.semantics.nodes.isEmpty()
            }
            window.surface.enableSemantics()
            window.after(300) {
                rows.value = listOf("a", "b", "b")
                println("FrameLoop duplicate")
            }
            window.after(900) {
                println("FrameLoop alive reported=$errors attempts=$bad")
                rows.value = listOf("a", "b", "c")
                retry = window.frameRecovery.retry()
            }
            window.after(1600) {
                recovered = window.surface.targets.map { it.id } == listOf("a", "b", "c") &&
                    window.surface.semantics.nodes.map { it.info.id } == listOf("a", "b", "c")
                window.requestClose()
            }
            design.content(window) {
                val values = rows.value
                if (values.size != values.distinct().size) bad++
                for (key in values) button(key, key) {}
            }
        }
        println("FrameLoop closed errors=$errors attempts=$bad isolated=$isolated retry=$retry recovered=$recovered")
        assertEquals(1, errors)
        assertEquals(1, bad)
        assertTrue(message.orEmpty().contains("Duplicate component id 'b'"), message)
        assertTrue(isolated)
        assertTrue(retry)
        assertTrue(recovered)
    }
}
