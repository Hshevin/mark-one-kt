@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.toKString
import platform.posix.getenv

import kotlin.test.Test
import kotlin.test.assertFailsWith

class GtkClipboardTest {
    @Test fun namedSelectionSuppliesOwnedPngAndTextAfterReturn() {
        assertFailsWith<IllegalArgumentException> { gtkClipboard("CLIPBOARD") }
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
