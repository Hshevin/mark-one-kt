@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.posix.*
import kotlin.test.*

/** Explicit opt-in to an empty scratch directory. There is no printer or dialog fallback. */
internal expect fun PrintSession.exportTestPages(path: String): PrintResult
internal expect val landscapeTestBounds: Rect
internal expect val printTestExtension: String

class PrintFileTest {
    @Test fun isolatedLandscapePagesKeepDocumentNumbersAndReportAborts() {
        val directory = getenv("MARKI_PRINT_TEST_DIR")?.toKString()?.takeIf { it.isNotBlank() } ?: return
        val root = "$directory/marki"
        val emf = printTestExtension == "emf"
        fun target(path: String) = if (emf) path else "$path.pdf"
        fun output(path: String, page: Int) = if (emf) "$path-$page.emf" else "$path.pdf"
        fun exists(path: String): Boolean {
            val handle = fopen(path, "rb") ?: return false
            fclose(handle)
            return true
        }
        for (name in listOf(root, "$root-abort", "$root-error")) {
            for (index in 1..3) check(!exists(output(name, index))) { "Use a fresh print test directory" }
        }
        val seen = mutableListOf<Int>()
        val job = PrintSession(PrintDocument("MarkI print", PrintPaper.LETTER, true, pages = 2..3,
            paginate = { layout ->
                check(kotlin.math.abs(layout.paper.w - 792) < 1 && kotlin.math.abs(layout.paper.h - 612) < 1)
                val bounds = landscapeTestBounds
                val actual = layout.printable
                check(kotlin.math.abs(actual.x - bounds.x) < .001 && kotlin.math.abs(actual.y - bounds.y) < .001 &&
                    kotlin.math.abs(actual.w - bounds.w) < .001 && kotlin.math.abs(actual.h - bounds.h) < .001) {
                    "Expected $bounds, got $actual"
                }
                4
            }) { page, canvas ->
            seen += page.number
            check(page.count == 4)
            val box = page.layout.printable
            val ink = if (page.number == 2) Rgba(230, 30, 10) else Rgba(10, 30, 230)
            canvas.fill(Rect(100.0, 100.0, 80.0, 40.0), ink)
            canvas.fill(Rect(100.0, 200.0, 100.0, 50.0),
                LinearGradient(Pt(100.0, 200.0), Pt(200.0, 200.0), ink, Rgba(20, 210, 80)))
            canvas.text("MarkI ${page.number}/${page.count}", box.copy(h = 42.0), 20.0, ink, true, true, true)
        })
        assertEquals(PrintResult.Submitted, job.run { job.exportTestPages(target(root)) })
        assertEquals(listOf(2, 3), seen)
        for (index in 1..(if (emf) 2 else 1)) {
            val path = output(root, index)
            val file = assertNotNull(fopen(path, "rb"))
            try {
                assertEquals(if (emf) 1 else '%'.code, fgetc(file))
                assertEquals(0, fseek(file, 0, SEEK_END))
                assertTrue(ftell(file) > 1000)
            } finally { fclose(file) }
        }
        for (abort in listOf(true, false)) {
            val path = if (abort) "$root-abort" else "$root-error"
            val attempted = mutableListOf<Int>()
            val interrupted = PrintSession(PrintDocument("Stop", paginate = { 3 }) { page, _ ->
                attempted += page.number
                if (abort) page.cancel()
                error("deliberate render failure")
            })
            val result = interrupted.run { interrupted.exportTestPages(target(path)) }
            if (abort) assertEquals(PrintResult.Cancelled, result)
            else assertEquals("deliberate render failure", assertIs<PrintResult.Failed>(result).message)
            assertEquals(listOf(1), attempted)
        }
        println("Verified print-to-file $printTestExtension pages $seen and both abort paths")
    }
}
