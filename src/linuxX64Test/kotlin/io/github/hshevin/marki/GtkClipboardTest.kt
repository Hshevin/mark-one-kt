@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.posix.*
import kotlin.test.assertEquals
import kotlin.test.Test
import kotlin.test.assertFailsWith

class GtkClipboardTest {
    // gtk_init_check is process-global and cannot be undone by clearing DISPLAY.
    // Keep the transfer real without changing what other tests see (including
    // MainLoopTest.failedNativeWindowCreationClosesFactoryContentBeforeTheNextTurn).
    private fun runIsolated() = memScoped {
        fun symbol(name: String) = checkNotNull(dlsym(null, name))
        val executable = checkNotNull(symbol("program_invocation_name").reinterpret<CPointerVar<ByteVar>>().pointed.value)
        val environment = checkNotNull(symbol("environ").reinterpret<CPointerVar<CPointerVar<ByteVar>>>().pointed.value)
        var count = 0
        while (environment[count] != null) count++
        val child = allocArray<CPointerVar<ByteVar>>(count + 2)
        for (i in 0 until count) child[i] = environment[i]
        child[count] = "MARKI_NAMED_CLIPBOARD_CHILD=1".cstr.ptr
        child[count + 1] = null
        val args = allocArray<CPointerVar<ByteVar>>(3)
        args[0] = executable
        args[1] = "--ktest_filter=*GtkClipboardTest.namedSelectionSuppliesOwnedPngAndTextAfterReturn".cstr.ptr
        args[2] = null
        val launch = symbol("posix_spawnp").reinterpret<CFunction<(
            CPointer<IntVar>, CPointer<ByteVar>, COpaquePointer?, COpaquePointer?,
            CPointer<CPointerVar<ByteVar>>, CPointer<CPointerVar<ByteVar>>,
        ) -> Int>>()
        val pid = alloc<IntVar>()
        val status = alloc<IntVar>()
        assertEquals(0, launch(pid.ptr, executable, null, null, args, child))
        var result: Int
        do { result = waitpid(pid.value, status.ptr, 0) } while (result < 0 && errno == EINTR)
        assertEquals(pid.value, result)
        assertEquals(0, status.value, "Isolated GTK clipboard test did not pass")
    }

    @Test fun namedSelectionSuppliesOwnedPngAndTextAfterReturn() {
        assertFailsWith<IllegalArgumentException> { gtkClipboard("CLIPBOARD") }
        if (getenv("MARKI_NAMED_CLIPBOARD_CHILD")?.toKString() != "1") return runIsolated()
        fun board(limits: ClipboardLimits) = gtkClipboard("MARKI_ISOLATED_TRANSFER_TEST", limits)
        // A private selection is unavailable on native Wayland. Never fall back to CLIPBOARD.
        if (board(ClipboardLimits()).formats() == ClipboardResult.Failure.UNAVAILABLE &&
            getenv("MARKI_ISOLATED_CLIPBOARD")?.toKString() != "1") return
        exerciseClipboard(listOf("/tmp/重 复%#? 🥬.jpg", "/tmp/other.pdf"), ::board)
        largeClipboardTransfer(::board)
        if (getenv("MARKI_ISOLATED_CLIPBOARD")?.toKString() == "1")
            exerciseClipboard(listOf("/tmp/one", "/tmp/two"), Clipboard.Companion::system)
    }
}
