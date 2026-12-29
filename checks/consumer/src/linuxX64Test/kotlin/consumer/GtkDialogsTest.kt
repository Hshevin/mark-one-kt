@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import consumer.gtk.*
import io.github.hshevin.marki.*
import kotlin.test.*
import kotlinx.cinterop.toKString
import platform.posix.getenv

class GtkDialogsTest {
    @Test fun applicationOwnedWindow() {
        assertNotEquals(0, start_gtk())
        val view = GtkView(object : SurfaceContent {}, {}, { _, _, _, _, _ -> })
        val parent = assertNotNull(mount_area(view.widget))
        verifyDialogs(nativeDialogs(view.widget), nativeDialogs(parent)) {
            view.close()
            unmount_area(parent)
        }
        run_queued_actions()
    }

    @Test fun embeddedPrintToPrivateFile() {
        val directory = getenv("MARKI_TEST_PRINT_DIR")?.toKString()?.takeIf { it.startsWith("/") } ?: return
        assertNotEquals(0, start_gtk())
        val view = GtkView(object : SurfaceContent {}, {}, { _, _, _, _, _ -> })
        val parent = assertNotNull(mount_area(view.widget))
        val dialogs = nativeDialogs(view.widget)
        val sibling = nativeDialogs(parent)
        val timer = schedule_private_print(parent)
        try {
            var result: PrintResult? = null
            val numbers = mutableListOf<Int>()
            val job = PrintDocument("Embedded", pages = 2..3, paginate = { 4 }) { page, canvas ->
                assertEquals(4, page.count)
                assertFalse(sibling.chooseSaveFile(SaveFileOptions("Busy", "busy.pdf")) { fail() })
                numbers += page.number
                canvas.fill(Rect(100.0, 100.0, 80.0, 40.0),
                    if (page.number == 2) Rgba(230, 30, 10) else Rgba(10, 30, 230))
            }
            assertTrue(dialogs.print(job) { result = it })
            run_queued_actions()
            assertEquals(PrintResult.Submitted, result)
            assertEquals(listOf(2, 3), numbers)
            val file = assertNotNull(platform.posix.fopen("$directory/embedded.pdf", "rb"))
            platform.posix.fclose(file)
            var stale = false
            assertTrue(sibling.print(job) { stale = true })
            view.close()
            unmount_area(parent)
            run_queued_actions()
            assertTrue(sibling.closed && dialogs.closed)
            assertFalse(stale)
            assertEquals(listOf(2, 3), numbers)
        } finally {
            cancel_pdf(timer)
            if (!sibling.closed) {
                view.close()
                unmount_area(parent)
            }
        }
    }

    @Test fun secondPdfFilterInASuppliedDirectory() {
        val directory = getenv("MARKI_TEST_SAVE_DIR")?.toKString() ?: return
        assertNotEquals(0, start_gtk())
        val view = GtkView(object : SurfaceContent {}, {}, { _, _, _, _, _ -> })
        val parent = assertNotNull(mount_area(view.widget))
        val dialogs = nativeDialogs(view.widget)
        val keep = SaveFileType("Editable", "pdf")
        val flat = SaveFileType("Flattened", "pdf")
        val options = SaveFileOptions("MarkI PDF", suggestedFileName("Sample:2026"), listOf(keep, flat), directory)
        val timer = schedule_pdf(parent)
        try {
            var selected: SaveFileSelection? = null
            assertTrue(dialogs.chooseSaveDestination(options) { selected = it })
            run_queued_actions()
            assertSame(flat, selected?.type)
            assertEquals(1, selected?.typeIndex)
            assertEquals("$directory/Sample_2026.pdf", selected?.path)
            var cancelled = false
            val cancel = schedule_pdf(parent)
            try {
                assertTrue(dialogs.chooseSaveDestination(SaveFileOptions("Cancel PDF", "n.pdf")) { cancelled = it == null })
                run_queued_actions()
                assertTrue(cancelled)
            } finally { cancel_pdf(cancel) }
        } finally {
            cancel_pdf(timer)
            dialogs.close()
            view.close()
            unmount_area(parent)
        }
    }
}
