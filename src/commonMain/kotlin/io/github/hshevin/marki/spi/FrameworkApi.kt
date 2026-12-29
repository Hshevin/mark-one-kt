package io.github.hshevin.marki.spi

/**
 * Protocol between matching versions of MarkI modules. Application controls should
 * use the public control and layout contracts instead. No source or binary stability
 * is promised across versions of the framework for this implementation detail.
 */
@RequiresOptIn("Internal MarkI module protocol. Use the public component API in applications.")
@Retention(AnnotationRetention.BINARY)
annotation class FrameworkApi
