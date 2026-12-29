@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.ClipboardResult.Failure
import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*
import kotlin.test.*
import platform.posix.getenv
import platform.windows.*

class WinClipboardTest {
    private val limits = ClipboardLimits()
    private val files = listOf("C:\\tmp\\test 分%#😺.jpg", "D:\\other\\file.txt")

    @Test fun realTransfersOnlyInAnExplicitlyIsolatedSession() {
        if (getenv("MARKI_ISOLATED_CLIPBOARD")?.toKString() != "1") return
        val owner = assertNotNull(CreateWindowExW(0u, "STATIC", "", WS_POPUP.toUInt(),
            0, 0, 1, 1, null, null, GetModuleHandleW(null), null))
        val clipboard = winClipboard(owner)
        try {
            exerciseClipboard(files) { winClipboard(owner, it) }
            largeClipboardTransfer { winClipboard(owner, it) }
            Clipboard.system().write(ClipboardContent(text = "临时 copy")).success()
            assertEquals("临时 copy", clipboard.readText().success())
            clipboardPixels().use { clipboard.write(ClipboardContent(image = it)).success() }
            assertNotEquals(0, OpenClipboard(owner))
            try {
                assertNotEquals(0, IsClipboardFormatAvailable(CF_DIBV5.toUInt()))
                val block = assertNotNull(GetClipboardData(CF_DIBV5.toUInt()))
                val pointer = assertNotNull(GlobalLock(block))
                try {
                    val picture = readDib(pointer, GlobalSize(block), limits).success().image!!
                    picture.use { image ->
                        clipboardPixels().use { assertContentEquals(it.copyRgba(), image.copyRgba()) }
                    }
                } finally { GlobalUnlock(block) }
            } finally { CloseClipboard() }
        } finally { DestroyWindow(owner) }
        assertEquals(Failure.UNAVAILABLE, clipboard.formats())
        println("isolated clipboard transfers verified with borrowed and temporary HWND")
    }

    @Test fun htmlOffsetsCountBytesAndIgnoreTerminatorAndTrailingPadding() {
        val source = "🌿<strong>こんにちは É</strong>"
        val bytes = winHtml(source)
        assertEquals(source, (bytes + ByteArray(16)).htmlFragment(limits).success().html)
        assertEquals(Failure.TOO_LARGE, bytes.htmlFragment(limits.copy(maxTextBytes = source.length)))
        assertEquals(Failure.FAILED, bytes.copyOf(55).htmlFragment(limits))
        val wrong = bytes.decodeToString().replace(Regex("EndFragment:[0-9]+"), "EndFragment:2147483647")
        assertEquals(Failure.FAILED, wrong.encodeToByteArray().htmlFragment(limits))
        assertEquals(Failure.FAILED, "not an HTML Format header".encodeToByteArray().htmlFragment(limits))
    }

    @Test fun wideFileListsBoundOffsetsTerminatorAndRemotePaths() {
        val bytes = winFileDrop(files)
        assertEquals(files, bytes.droppedFiles(limits).success().files)
        assertEquals(Failure.FAILED, bytes.copyOf(bytes.size - 2).droppedFiles(limits))
        assertEquals(Failure.FAILED, bytes.copyOf().apply { this[3] = -128 }.droppedFiles(limits))
        assertEquals(Failure.EMPTY, winFileDrop(listOf("\\\\server\\x", "file://server/x")).droppedFiles(limits))
        assertEquals(files, winFileDrop(files + "\\\\server\\x").droppedFiles(limits).success().files)
        assertEquals(Failure.FAILED, byteArrayOf(32, 0).winText(limits))
        assertEquals("ab\ncd", "ab\r\ncd".wideBytes().winText(limits).success().text)
    }

    @Test fun paddedBottomUpDibAndMalformedHeaders() {
        val bytes = ByteArray(40 + 8)
        bytes[0] = 40
        bytes[4] = 1
        bytes[8] = 2
        bytes[12] = 1
        bytes[14] = 24
        bytes[40] = -1 // bottom row blue
        bytes[43] = -1 // padding
        bytes[46] = -1 // top row red
        fun read(data: ByteArray, budget: ClipboardLimits = limits) = data.usePinned {
            readDib(it.addressOf(0), data.size.toULong(), budget)
        }
        read(bytes).success().image!!.use {
            assertEquals(Rgba(255, 0, 0), it.pixel(0, 0))
            assertEquals(Rgba(0, 0, 255), it.pixel(0, 1))
        }
        assertEquals(Failure.TOO_LARGE, read(bytes, limits.copy(maxPixels = 1)))
        assertEquals(Failure.FAILED, read(bytes.copyOf(47)))
        assertEquals(Failure.FAILED, read(bytes.copyOf().apply { this[14] = 8 }))
        assertEquals(Failure.FAILED, read(bytes.copyOf().apply { this[16] = 4 }))
        assertEquals(Failure.FAILED, read(bytes.copyOf().apply { this[35] = -1 }))
        assertEquals(Failure.TOO_LARGE, read(bytes.copyOf().apply { this[8] = 0; this[11] = -128 }))
        bytes[14] = 32
        bytes[47] = 1
        read(bytes).success().image!!.use {
            assertEquals(Rgba(255, 0, 0), it.pixel(0, 0), "BI_RGB X is ignored")
        }
    }
}
