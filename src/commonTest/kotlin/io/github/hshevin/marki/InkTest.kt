package io.github.hshevin.marki

import kotlin.test.*

class InkTest {
    @Test fun singleLineLabelsKeepTheOrdinaryBounds() {
        for (label in listOf("", "Button 123", "保存", "設定を保存", "î", "Café", "••••", "한글"))
            assertFalse(label.hasUnboundedInk(), label)
    }

    @Test fun marksAndLineBreaksPreventAssumingBoundedInk() {
        for (mark in listOf("\u0301", "\u0323", "\u05b1", "\u0652", "\u0f71", "\u093e", "\u20dd",
            "\ud834\udd65", "\ud834", "\udd65")) {
            assertTrue(("A" + mark.repeat(8)).hasUnboundedInk(), mark)
        }
        for (separator in listOf('\n', '\u000b', '\u000c', '\r', '\u0085', '\u2028', '\u2029')) {
            assertTrue("first${separator}last".hasUnboundedInk(), "separator ${separator.code}")
        }
    }
}
