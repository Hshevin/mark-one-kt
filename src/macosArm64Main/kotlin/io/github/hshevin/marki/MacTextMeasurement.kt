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
    override val textMeasurementKey get() = revision.value.load()
    val currentRevision get() = if (revision.isInitialized()) revision.value.load() else null

    // Low-level drawing without a design pass never needs notification observers.
    private val revision = lazy {
        val value = AtomicReference(Any())
        val name = checkNotNull(kCTFontManagerRegisteredFontsChangedNotification)
        val registered = interpretObjCPointer<NSString>(name.rawValue).toString()
        val local = NSNotificationCenter.defaultCenter
        for (notification in listOf(NSFontSetChangedNotification, NSCurrentLocaleDidChangeNotification, registered))
            local.addObserverForName(notification, null, null) { value.store(Any()) }
        NSDistributedNotificationCenter.notificationCenterForType(NSLocalNotificationCenterType)
            .addObserverForName(registered, null, null) { value.store(Any()) }
        value
    }
}
