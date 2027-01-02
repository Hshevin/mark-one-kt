@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import platform.AppKit.*
import platform.Foundation.*

internal fun NSURL.localFile(): String? {
    if (!isFileURL() || !host.isNullOrEmpty() && !host.equals("localhost", ignoreCase = true)) return null
    return filePathURL?.path?.takeIf { it.startsWith("/") && !it.startsWith("//") && '\u0000' !in it }
}

internal interface MacPromise {
    val types: List<String>
    fun receive(folder: NSURL, queue: NSOperationQueue, reader: (NSURL?, String?) -> Unit): Int
}

private class AppKitPromise(private val receiver: NSFilePromiseReceiver) : MacPromise {
    override val types = receiver.fileTypes.filterIsInstance<String>()
    override fun receive(folder: NSURL, queue: NSOperationQueue, reader: (NSURL?, String?) -> Unit): Int {
        receiver.receivePromisedFilesAtDestination(folder, emptyMap<Any?, Any>(), queue) { url, error ->
            reader(url, error?.localizedDescription)
        }
        // Legacy providers can advertise only one UTI for several files.
        return receiver.fileNames.size.takeIf { it > 0 } ?: types.size.coerceAtLeast(1)
    }
}

internal class MacFileItem(val path: String?, val promise: MacPromise?)

internal fun macFileBatch(board: NSPasteboard): FileBatch {
    val items = board.pasteboardItems.orEmpty().filterIsInstance<NSPasteboardItem>()
    val readable = NSFilePromiseReceiver.readableDraggedTypes
    val promised = items.map { item -> item.types.any { it in readable } }
    val paths = items.mapIndexed { index, item ->
        val path = item.stringForType(NSPasteboardTypeFileURL)?.let { NSURL.URLWithString(it)?.localFile() }
        path?.takeIf { !promised[index] || manager.fileExistsAtPath(it) }
    }
    if (items.indices.none { promised[it] && paths[it] == null }) return FileBatch(paths.filterNotNull())
    val receivers = board.readObjectsForClasses(listOf(NSFilePromiseReceiver), null)
        .orEmpty().filterIsInstance<NSFilePromiseReceiver>()
    // Never shift a receiver onto a different item when AppKit cannot decode the whole batch.
    if (receivers.size != promised.count { it }) return FileBatch(emptyList())
    val iterator = receivers.iterator()
    val entries = items.indices.mapNotNull { i ->
        val receiver = if (promised[i]) iterator.next() else null
        when {
            paths[i] != null -> MacFileItem(paths[i], null)
            receiver != null -> MacFileItem(null, AppKitPromise(receiver))
            else -> null
        }
    }
    return FileBatch(paths.filterNotNull(), MacFilePromises(entries))
}

private val manager get() = NSFileManager.defaultManager
private fun String.kind() = manager.attributesOfItemAtPath(this, null)?.get(NSFileType)
// Cocoa supplies the user's language. The source reported success, so there is no error of its own.
private fun saveFailure() =
    NSError.errorWithDomain(NSCocoaErrorDomain, NSFileWriteUnknownError, null).localizedDescription
private fun String.canonical() = NSURL.fileURLWithPath(this).URLByResolvingSymlinksInPath?.path

internal class MacFilePromises(private val entries: List<MacFileItem>) : FilePromises {
    override val info = IncomingFileInfo(entries.flatMap { it.promise?.types?.takeIf { it.isNotEmpty() } ?: listOf(null) })

    override fun start(directory: String?, result: (Int, String?, String?) -> Unit): FileReceipt? {
        if (directory != null && (!directory.startsWith("/") || '\u0000' in directory ||
                directory.kind() != NSFileTypeDirectory)) return null
        val root = NSTemporaryDirectory().trimEnd('/') + "/MarkI-" + NSUUID().UUIDString
        val inbox = "$root/incoming"
        if (!manager.createDirectoryAtPath(root, false, mapOf(NSFilePosixPermissions to 448), null)) return null
        if (!manager.createDirectoryAtPath(inbox, false, null, null)) {
            manager.removeItemAtPath(root, null)
            return null
        }
        // AppKit requires the same destination for every receiver in a drag.
        val folder = NSURL.fileURLWithPath(inbox, isDirectory = true)
        val expectedInbox = inbox.canonical()
        val output = (directory ?: root).canonical()
        if (expectedInbox == null || output == null) {
            manager.removeItemAtPath(root, null)
            return null
        }
        val queue = NSOperationQueue().apply { maxConcurrentOperationCount = 1 }
        fun post(index: Int, path: String?, error: String?) {
            NSOperationQueue.mainQueue.addOperationWithBlock { result(index, path, error) }
        }
        var count = 0
        for (entry in entries) {
            var index = count
            val promise = entry.promise
            if (promise == null) {
                post(index, entry.path, null)
                count++
            } else {
                count += promise.receive(folder, queue) { url, error ->
                    val path = if (error == null) url?.localFile()?.let { publish(it, expectedInbox, output) } else null
                    post(index++, path, error ?: if (path == null) saveFailure() else null)
                }
            }
        }
        return FileReceipt(count) {
            queue.addOperationWithBlock { manager.removeItemAtPath(root, null) }
        }
    }

    private fun publish(path: String, inbox: String, output: String): String? {
        val name = path.substringAfterLast('/')
        if (name.isEmpty() || name == "." || name == ".." ||
            path.substringBeforeLast('/').canonical() != inbox || output.canonical() != output ||
            path.kind() !in listOf(NSFileTypeRegular, NSFileTypeDirectory)) return null
        // NSFileManager refuses an existing destination. Retry collisions without replacing it.
        val suffix = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        for (n in 1..10000) {
            val candidate = if (n == 1) name else name.take(suffix) + " ($n)" + name.drop(suffix)
            val target = "${output.trimEnd('/')}/$candidate"
            if (manager.moveItemAtPath(path, target, null)) return target
            if (target.kind() == null) return null
        }
        return null
    }
}
