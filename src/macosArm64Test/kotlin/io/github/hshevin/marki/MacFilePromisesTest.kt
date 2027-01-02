@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlin.test.*
import platform.AppKit.*
import platform.Foundation.*
import platform.darwin.NSObject

class MacFilePromisesTest {
    private class Provider : NSObject(), NSFilePromiseProviderDelegateProtocol {
        override fun filePromiseProvider(filePromiseProvider: NSFilePromiseProvider, fileNameForType: String) = "sample.txt"
        override fun filePromiseProvider(filePromiseProvider: NSFilePromiseProvider, writePromiseToURL: NSURL,
                                         completionHandler: (NSError?) -> Unit) = error("Unexpected write during hover")
    }

    @Test fun privatePasteboardDecodesRealProvidersAlongsideLocalFiles() {
        val board = NSPasteboard.pasteboardWithUniqueName()
        val delegate = Provider()
        try {
            val provider = NSFilePromiseProvider("public.plain-text", delegate)
            val item = NSPasteboardItem()
            assertTrue(item.setString("file:///tmp/local.txt", NSPasteboardTypeFileURL))
            assertTrue(board.writeObjects(listOf(item, provider)))
            val batch = macFileBatch(board)
            assertEquals(listOf("/tmp/local.txt"), batch.paths)
            assertEquals(listOf(null, "public.plain-text"), batch.promises?.info?.types)
        } finally { board.releaseGlobally() }
    }

    @Test fun localRepresentationWinsOnlyWhenAvailable() {
        val board = NSPasteboard.pasteboardWithUniqueName()
        try {
            val path = NSTemporaryDirectory().trimEnd('/')
            val item = NSPasteboardItem()
            assertTrue(item.setString(NSURL.fileURLWithPath(path).absoluteString!!, NSPasteboardTypeFileURL))
            assertTrue(item.setString("public.folder", "com.apple.pasteboard.promised-file-content-type"))
            assertTrue(board.writeObjects(listOf(item)))
            val local = macFileBatch(board)
            assertNull(local.promises)
            assertEquals(listOf(path), local.paths)
        } finally { board.releaseGlobally() }
    }

    @Test fun temporaryFolderLivesUntilRelease() {
        val promise = object : MacPromise {
            override val types = listOf("public.folder")
            override fun receive(folder: NSURL, queue: NSOperationQueue, reader: (NSURL?, String?) -> Unit): Int {
                queue.addOperationWithBlock {
                    val path = folder.path!! + "/album"
                    manager.createDirectoryAtPath(path, false, null, null)
                    reader(NSURL.fileURLWithPath(path), null)
                }
                return 1
            }
        }
        var album: String? = null
        val files = MacFilePromises(listOf(MacFileItem(null, promise)))
        assertNull(files.start("relative") { _, _, _ -> fail() })
        val receipt = assertNotNull(files.start(null) { _, path, _ -> album = path })
        waitUntil { album != null }
        assertTrue(manager.fileExistsAtPath(album!!))
        receipt.release()
        waitUntil { !manager.fileExistsAtPath(album!!.substringBeforeLast('/')) }
    }

    private val manager get() = NSFileManager.defaultManager
    private fun waitUntil(ready: () -> Boolean) {
        repeat(300) {
            if (ready()) return
            NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01))
        }
        fail("Timed out")
    }

    @Test fun backgroundWritesValidateResultsAndPreserveUserFiles() {
        val output = NSURL.fileURLWithPath(NSTemporaryDirectory()).URLByResolvingSymlinksInPath!!.path!! + "/" + NSUUID().UUIDString
        assertTrue(manager.createDirectoryAtPath(output, false, null, null))
        try {
            assertTrue(manager.createFileAtPath("$output/photo.txt", null, null))
            var inbox = ""
            val promise = object : MacPromise {
                override val types = listOf("public.plain-text")
                override fun receive(folder: NSURL, queue: NSOperationQueue, reader: (NSURL?, String?) -> Unit): Int {
                    inbox = folder.path!!
                    queue.addOperationWithBlock {
                        repeat(2) {
                            val path = "$inbox/photo.txt"
                            manager.createFileAtPath(path, null, null)
                            reader(NSURL.fileURLWithPath(path), null)
                        }
                        reader(NSURL.fileURLWithPath("$output/photo.txt"), null)
                        val link = "$inbox/link"
                        manager.createSymbolicLinkAtPath(link, "$output/photo.txt", null)
                        reader(NSURL.fileURLWithPath(link), null)
                        reader(null, "offline")
                    }
                    return 5
                }
            }
            val files = MacFilePromises(listOf(MacFileItem("/local", null), MacFileItem(null, promise)))
            val paths = mutableListOf<String?>()
            val receipt = assertNotNull(files.start(output) { i, path, _ ->
                assertTrue(NSThread.isMainThread)
                assertEquals(paths.size, i)
                paths.add(path)
            })
            waitUntil { paths.size == receipt.count }
            assertEquals(listOf("/local", "$output/photo (2).txt", "$output/photo (3).txt", null, null, null), paths)
            receipt.release()
            waitUntil { !manager.fileExistsAtPath(inbox) }
            assertEquals(3, manager.contentsOfDirectoryAtPath(output, null)?.size)
        } finally { manager.removeItemAtPath(output, null) }
    }
}
