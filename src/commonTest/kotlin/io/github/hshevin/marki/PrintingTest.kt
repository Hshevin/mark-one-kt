package io.github.hshevin.marki

import kotlin.test.*

class PrintingTest {
    private val area = Rect(8.0, 10.0, 84.0, 60.0)
    private val ink = Rgba(80, 110, 160)

    @Test fun rangeUsesOriginalNumbersAndClipsToThePhysicalPage() {
        val seen = mutableListOf<Int>()
        lateinit var expired: Canvas
        val job = PrintSession(PrintDocument("Proof", pages = 2..9, paginate = { layout ->
            assertEquals(Rect(8.0, 10.0, 92.0, 60.0), layout.printable)
            4
        }) { page, canvas ->
            assertEquals(4, page.count)
            seen += page.number
            expired = canvas
            canvas.fill(page.layout.paper, ink)
            canvas.save()
        })
        val result = job.run {
            assertEquals(3, job.paginate(100.0, 80.0, area.copy(w = 150.0)))
            for (index in listOf(3, 1, 1, 2)) {
                offscreen(100, 80) { canvas ->
                    check(job.draw(index, canvas as DrawingCanvas))
                    canvas.fill(Rect(0.0, 0.0, 2.0, 2.0), ink)
                }.use { image ->
                    assertEquals(ink, image.pixel(1, 1))
                    assertEquals(0, image.pixel(4, 12).a)
                    assertEquals(ink, image.pixel(99, 12))
                    assertEquals(0, image.pixel(80, 72).a)
                }
                assertFailsWith<IllegalStateException> { expired.fill(area, ink) }
            }
            PrintResult.Submitted
        }
        assertEquals(PrintResult.Submitted, result)
        assertEquals(listOf(4, 2, 2, 3), seen)
    }

    @Test fun cancellationAndFailuresCannotEscapeTheDriverOrStartAnotherPage() {
        val cause = IllegalStateException("render")
        for (cancel in listOf(false, true)) {
            var draws = 0
            val job = PrintSession(PrintDocument("Abort", paginate = { 2 }) { page, _ ->
                draws++
                if (cancel) page.cancel()
                throw cause
            })
            val result = job.run {
                job.paginate(100.0, 80.0, area)
                offscreen(100, 80) {
                    assertFalse(job.draw(1, it as DrawingCanvas))
                    assertFalse(job.draw(2, it))
                }.close()
                PrintResult.Submitted
            }
            assertEquals(1, draws)
            if (cancel) assertEquals(PrintResult.Cancelled, result)
            else assertSame(cause, assertIs<PrintResult.Failed>(result).cause)
        }
    }

    @Test fun rejectInvalidLayoutPageRangesAndExpiredOwnersBeforeStarting() {
        fun job(pages: IntRange? = null, count: Int = 5, active: Boolean = true) =
            PrintSession(PrintDocument("Docs", pages = pages, paginate = { count }) { _, _ -> fail() }) { active }
        assertFailsWith<IllegalArgumentException> { job(0..4) }
        for (session in listOf(job(7..11), job(count = 0))) {
            assertEquals(0, session.paginate(100.0, 80.0, area))
            assertIs<PrintResult.Failed>(session.run { fail() })
        }
        val bad = job()
        assertEquals(0, bad.paginate(20.0, 30.0, area.translate(100.0, 0.0)))
        assertIs<PrintResult.Failed>(bad.run { fail() })
        assertEquals(PrintResult.Cancelled, job(active = false).run { fail() })
    }
}
