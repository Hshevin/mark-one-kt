package consumer

import io.github.hshevin.marki.*
import kotlin.test.*

internal fun verifyDialogs(first: NativeDialogs, second: NativeDialogs, destroy: () -> Unit) {
    val save = SaveFileOptions("Export", "Notes.pdf", listOf(SaveFileType("Copy", "pdf")))
    val print = PrintDocument("Test", paginate = { 1 }) { _, _ -> fail() }
    // The native event queue does not run until after the parent is gone.
    assertTrue(first.chooseSaveFile(save) { fail("Retired request") })
    assertFalse(second.print(print) { fail("Two panels on one parent") })
    first.close()
    assertFalse(second.closed)
    assertTrue(second.chooseSaveFile(save) { fail("Result after parent destruction") })
    destroy()
    assertTrue(second.closed)
    assertFalse(second.chooseSaveFile(save) { fail() })
    second.close()
}
