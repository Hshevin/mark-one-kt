package io.github.hshevin.marki

enum class FileActionResult { SUBMITTED, INVALID_PATH, NOT_FOUND, FAILED, UNAVAILABLE }

/** Select all files together. A missing or invalid path prevents the entire operation. */
fun revealFiles(paths: List<String>): FileActionResult = performFileAction(paths, open = false)

/** Open only after the user has chosen to trust the file. */
fun openFile(path: String): FileActionResult = performFileAction(listOf(path), open = true)

internal expect fun performFileAction(paths: List<String>, open: Boolean): FileActionResult

enum class ActivityLevel { PREVENT_IDLE_SLEEP, ALLOW_IDLE_SLEEP }

/** Hold on the UI thread only for the duration of the work. */
class SystemActivity internal constructor(private var end: (() -> Unit)?) : AutoCloseable {
    val active get() = end != null

    override fun close() {
        val finish = end
        end = null
        finish?.invoke()
    }
}

/** Returns an inactive handle on unsupported platforms. */
expect fun beginActivity(reason: String, level: ActivityLevel = ActivityLevel.PREVENT_IDLE_SLEEP): SystemActivity
