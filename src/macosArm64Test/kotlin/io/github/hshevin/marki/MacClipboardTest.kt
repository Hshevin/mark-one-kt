@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.ClipboardResult.Failure
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import kotlin.test.*

class MacClipboardTest {
    @Test fun privatePasteboardTransfersIndependentRepresentations() = autoreleasepool {
        val board = NSPasteboard.pasteboardWithUniqueName()
        try {
            exerciseClipboard(listOf("/tmp/重 复%#? 🥬.jpg", "/tmp/other.pdf")) { macClipboard(board, it) }
            largeClipboardTransfer { macClipboard(board, it) }
        } finally { board.releaseGlobally() }
    }

    private class Provider : platform.darwin.NSObject(), NSPasteboardItemDataProviderProtocol {
        val requested = mutableListOf<String?>()
        override fun pasteboard(pasteboard: NSPasteboard?, item: NSPasteboardItem, provideDataForType: String?) {
            requested += provideDataForType
            item.setString("requested", provideDataForType)
        }
    }

    @Test fun inspectingTypesDoesNotRequestAnotherRepresentation() = autoreleasepool {
        val board = NSPasteboard.pasteboardWithUniqueName()
        try {
            val item = NSPasteboardItem()
            val provider = Provider()
            assertTrue(item.setDataProvider(provider, listOf(NSPasteboardTypeString, NSPasteboardTypeHTML)))
            assertTrue(board.writeObjects(listOf(item)))
            val clipboard = macClipboard(board)
            assertEquals(setOf(ClipboardFormat.TEXT, ClipboardFormat.HTML), clipboard.formats().success())
            assertTrue(provider.requested.isEmpty())
            assertEquals("requested", clipboard.readText().success())
            assertEquals(listOf(NSPasteboardTypeString), provider.requested)
            var check = 0
            assertEquals(Failure.CHANGED, clipboard.readHtml {
                if (++check == 2) board.clearContents()
                true
            })
            assertEquals(listOf(NSPasteboardTypeString), provider.requested)
        } finally { board.releaseGlobally() }
    }

    @Test fun noInterpretingTextAsPathsOrFollowingRemoteUrls() = autoreleasepool {
        val board = NSPasteboard.pasteboardWithUniqueName()
        try {
            val clipboard = macClipboard(board)
            assertEquals(Failure.EMPTY, clipboard.formats())
            clipboard.write(ClipboardContent(text = "file:///tmp/should-not-open")).success()
            assertEquals(Failure.EMPTY, clipboard.readFiles())
            val urls = listOf("https://example.invalid/image", "file://other/file", "file:///local%20file")
            board.clearContents()
            assertTrue(board.writeObjects(urls.map { url ->
                NSPasteboardItem().apply { assertTrue(setString(url, NSPasteboardTypeFileURL)) }
            }))
            assertEquals(listOf("/local file"), clipboard.readFiles().success())
            board.clearContents()
            assertTrue(board.setString("unrelated", NSPasteboardTypePNG))
            assertEquals(Failure.FAILED, clipboard.readImage())
            assertEquals(Failure.CHANGED, clipboard.readImage {
                if (board.types.orEmpty().contains(NSPasteboardTypePNG)) board.clearContents()
                false
            })
        } finally { board.releaseGlobally() }
    }
}
