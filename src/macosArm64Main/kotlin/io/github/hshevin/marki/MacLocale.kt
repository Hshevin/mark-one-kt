@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages

internal actual fun preferredLanguages() = NSLocale.preferredLanguages.filterIsInstance<String>()
