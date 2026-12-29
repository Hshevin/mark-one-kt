package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class EastAsianBreakTest {
    private class HalfEm(val output: TestCanvas = TestCanvas()) : Canvas by output, TextMeasurementCanvas {
        override val textMeasurementKey = "half-em"
        override fun labelWidth(words: String, size: Double, strong: Boolean) = words.length * size / 2
    }

    @Test fun openingMarksTravelWithTheirFirstLetterAndClosingMarksStayOnThePreviousLine() {
        val measured = HalfEm()
        val ui = UiState()
        val theme = Theme(false)
        fun lines(words: String, width: Double): List<String> {
            measured.output.labels.clear()
            val scene = Scene(measured, palette, 1.0, mutableListOf(), null, null)
            val semantics = scene.describeControls {
                ui.paint(scene, Rect(0.0, 0.0, width, 800.0), theme) {
                    text("sample", words, style = TextStyle(16.0, 24.0))
                }
            }
            assertEquals(words, semantics.single().name)
            return measured.output.labels.toList()
        }
        for (marks in listOf("（）", "「」", "『』", "《》", "〈〉", "【】", "“”", "‘’", "〔〕", "()")) {
            val left = marks.first()
            val right = marks.last()
            val words = "甲乙${left}丙${right}丁"
            repeat(2) {
                assertEquals(listOf("甲乙", "${left}丙$right", "丁"), lines(words, 24.0))
                assertEquals(listOf("甲乙${left}丙${right}丁"), lines(words, 48.0))
            }
        }
        val nested = "先读《「示例」》后再试。"
        for (columns in 1..8) {
            val result = lines(nested, 8.0 * columns)
            assertEquals(nested, result.joinToString(""))
            assertTrue(result.none { it.last() in "《「" || it.first() in "」》。" }, result.toString())
        }
        assertEquals(listOf("甲乙", "（ 丙）"), lines("甲乙（ 丙）", 32.0))
        assertEquals(listOf("alpha", "beta"), lines("alpha beta", 40.0))
        assertEquals(listOf("👩‍💻", "文"), lines("👩‍💻文", 40.0))
    }
}
