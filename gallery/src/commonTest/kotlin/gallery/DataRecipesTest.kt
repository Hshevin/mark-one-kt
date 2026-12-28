package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlin.test.*

class DataRecipesTest {
    @Test fun tableAndTreeLastRowsAreReachableInANarrowDarkPreview() {
        for ((page, total) in listOf("Table" to 100_000, "Tree" to 101_100)) {
            for (row in listOf(1, total / 2, total)) {
                val frame = render(Options(page, 340, 440, 1.25, Appearance.DARK, row = row))
                val counts = assertNotNull(frame.data)
                assertEquals(total, counts["projectedRows"])
                assertEquals(row, frame.nodes.single { it.role == Role.ITEM && it.selected }.index + 1)
                assertTrue(counts.getValue("layoutRows") in 1..6)
                assertEquals(counts.getValue("layoutRows") + counts.getValue("neighbors"), counts["rowReads"])
                assertEquals(counts["cellReads"], counts["layoutCells"])
                assertEquals(counts["cellReads"], counts["labels"])
                assertTrue(counts.getValue("cellReads") in 1..18)
                assertEquals(row, counts["lastRow"]?.takeIf { row != 1 } ?: counts["firstRow"])
                assertEquals(2, frame.nodes.count { it.role == Role.SCROLL_BAR && it.id != "ui.scroll" })
            }
        }
    }

    @Test fun realOffscreenActionsCanFocusDataCellsAndExposeSortAndDisclosure() {
        val shot = render(Options("Table", state = "focus", target = "documents.row.r2.cell.owner"))
        assertTrue(shot.nodes.single { it.id == "documents.row.r2.cell.owner" }.focused)
        assertTrue(shot.nodes.single { it.id == "documents.header.rev" }.name.contains("升序"))
        val tree = render(Options("Tree", state = "pressed", target = "archive.row.r1.toggle"))
        assertEquals("收起 项目 001", tree.nodes.single { it.id == "archive.row.r1.toggle" }.name)
        assertTrue(tree.nodes.single { it.id == "archive.row.r3" }.name.contains("第 3 级"))
        assertFailsWith<IllegalArgumentException> { render(Options("Table", row = 100_001)) }
    }

    @Test fun dataUpdatesCheckTheirSubjectAndFiltersRetainCompletePaths() {
        val sample = DataExample(true, false, 3)
        val data = sample.model
        val original = assertNotNull(data.row("r3"))
        data.select("r4")
        sample.revise("r3")
        assertEquals(original, data.row("r3"))
        data.select("r3")
        sample.revise("r3")
        assertEquals(original.revision + 1, data.row("r3")!!.revision)
        sample.query.onChange("000001")
        assertEquals(listOf("r1", "r2", "r3"), (0 until data.count).map(data::keyAt))
        assertEquals(2, data.selectedIndex)
        sample.query.onChange("missing")
        assertEquals(0, data.count)
        sample.query.onChange("")
        assertEquals(101_100, data.count)
        assertEquals(2, data.selectedIndex)
        sample.jump(false)
        assertEquals(101_099, data.selectedIndex)
        sample.jump(true)
        assertEquals(0, data.selectedIndex)
    }
}
