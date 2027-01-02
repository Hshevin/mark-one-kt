package io.github.hshevin.marki.spi

import io.github.hshevin.marki.*

/** A clipped, published action. Identity is independent of the callback instance. */
@FrameworkApi
class FileTarget(
    val region: RegionInput, val id: String, val subject: String?, val area: Rect,
    val drop: (List<String>) -> Boolean,
)

@FrameworkApi
interface FileInput {
    val hasFileTargets: Boolean
    fun fileTarget(at: Pt): FileTarget?
}

@FrameworkApi
fun Surface.fileHover(region: RegionInput): FileTarget? = files.hover?.takeIf { it.region === region }
