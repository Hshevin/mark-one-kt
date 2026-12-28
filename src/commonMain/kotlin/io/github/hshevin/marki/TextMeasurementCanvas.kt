package io.github.hshevin.marki

/** Only built-in measurers with equivalent advances may share a non-null key.
 * Use immutable values or an opaque revision, never the canvas or a native handle. */
internal interface TextMeasurementCanvas {
    val textMeasurementKey: Any?
}
