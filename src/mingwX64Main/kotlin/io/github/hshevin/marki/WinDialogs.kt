@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.windows.HWND

/** Borrow the shell's HWND. The binding observes destruction without replacing its window procedure. */
@ExperimentalForeignApi
fun nativeDialogs(parent: HWND) = bindDialogs(parent)
