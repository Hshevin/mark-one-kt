@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.NSFontSetChangedNotification
import platform.CoreText.kCTFontManagerRegisteredFontsChangedNotification
import platform.Foundation.*
import kotlin.concurrent.atomics.AtomicReference

// AppKit's system fonts and fallback registry are shared by the draw and layout measurers.
// Notification delivery need not be on the drawing thread. No observer owns a window or a label.
internal object MacTextMeasurement : TextMeasurementCanvas {
    private val revision = AtomicReference(Any())
    override val textMeasurementKey get() = revision.load()

    init {
        val registered = interpretObjCPointer<NSString>(checkNotNull(kCTFontManagerRegisteredFontsChangedNotification).rawValue)
            .toString()
        val local = NSNotificationCenter.defaultCenter
        for (name in listOf(NSFontSetChangedNotification, NSCurrentLocaleDidChangeNotification, registered))
            local.addObserverForName(name, null, null) { revision.store(Any()) }
        NSDistributedNotificationCenter.notificationCenterForType(NSLocalNotificationCenterType)
            .addObserverForName(registered, null, null) { revision.store(Any()) }
    }
}
