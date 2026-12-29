package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/**
 * Check a single string passed to a text renderer. Stacked marks and embedded line breaks
 * can put ink arbitrarily far outside the line box. Char.category works on UTF-16 units,
 * so it cannot rule out supplementary combining marks in surrogate pairs.
 */
@FrameworkApi fun String.hasUnboundedInk(): Boolean {
    for (c in this) {
        if (c in '\n'..'\r' || c == '\u0085') return true
        if (c < '\u0300') continue
        when (c.category) {
            CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK,
            CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR, CharCategory.SURROGATE -> return true
            else -> Unit
        }
    }
    return false
}
