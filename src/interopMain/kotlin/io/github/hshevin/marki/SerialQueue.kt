@file:OptIn(kotlin.native.concurrent.ObsoleteWorkersApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import kotlin.native.concurrent.*

actual class SerialQueue actual constructor(name: String) {
    private val worker = Worker.start(name = name)
    private val cleaner = kotlin.native.ref.createCleaner(worker) { it.requestTermination() }
    actual fun post(work: () -> Unit) = worker.executeAfter(0, work)
    actual fun <T> run(work: () -> T): T {
        if (Worker.current == worker) return work()
        return worker.execute(TransferMode.SAFE, { work }) { runCatching(it) }.result.getOrThrow()
    }
}
