package io.github.hshevin.marki.spi

import io.github.hshevin.marki.*

/** A clipped, published action. Identity is independent of the callback instance. */
@FrameworkApi
class FileTarget(
    val region: RegionInput, val id: String, val subject: String?, val area: Rect,
    val drop: (List<String>) -> Boolean,
    val incoming: ((IncomingFiles) -> Boolean)? = null,
)

@FrameworkApi
interface FileInput {
    val hasFileTargets: Boolean
    fun fileTarget(at: Pt): FileTarget?
    fun fileSource(at: Pt): FileSource?
}

@FrameworkApi
fun Surface.fileHover(region: RegionInput): FileTarget? = files.hover?.takeIf { it.region === region }

@FrameworkApi
class FileSource(
    val region: RegionInput, val id: String, val subject: String?, val paths: () -> List<String>,
    val image: RasterImage?, val ended: (Boolean) -> Unit,
)
