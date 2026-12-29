@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.posix.getenv
import platform.windows.*
import kotlin.test.*

class WinPrintProgressTest {
    /** Opt-in, private display. Both outer and nested jobs are restricted to file DCs. */
    @Test fun fileJobHandlesCancelCloseAndReentryOnTheUiThread() = memScoped {
        val directory = getenv("MARKI_PRINT_TEST_DIR")?.toKString()?.takeIf { it.isNotEmpty() } ?: return@memScoped
        fun exists(name: String): Boolean {
            val file = platform.posix.fopen("$directory/$name.emf", "rb") ?: return false
            platform.posix.fclose(file)
            return true
        }
        for (name in listOf("cancel", "close", "checkpoint", "nested")) {
            check(!exists("$name-1") && !exists("$name-2")) { "Use an empty directory" }
        }
        val title = "MarkI progress ${GetCurrentProcessId()}"
        val message = alloc<MSG>()
        val text = allocArray<WCHARVar>(128)
        for (stop in listOf("cancel", "close", "checkpoint")) {
            val parent = assertNotNull(CreateWindowExW(0u, "STATIC", "", WS_POPUP.toUInt(),
                0, 0, 420, 250, null, null, GetModuleHandleW(null), null))
            val binding = nativeDialogs(parent)
            var outcome: PrintResult? = null
            var delivered = false
            val calls = mutableListOf<Int>()
            val dialogs = NativeDialogs(object : DialogPeer {
                override val dialogOwner get() = parent
                override fun print(session: PrintSession) =
                    systemPrint(session, parent, "$directory/$stop").also { outcome = it }
            }) { !binding.closed }
            try {
                val doc = PrintDocument(title, paginate = { 200 }) { page, _ ->
                    assertTrue(MainLoop.isMainThread)
                    calls += page.number
                    val panel = assertNotNull(FindWindowW("#32770", title))
                    assertEquals(parent, GetWindow(panel, GW_OWNER.toUInt()))
                    assertTrue(GetDlgItemTextW(panel, 100, text, 128) > 0u)
                    assertEquals("${MarkIStrings.printing.text}  ${page.number} / 200", text.toKString())
                    if (page.number == 1) return@PrintDocument
                    val nested = PrintSession(PrintDocument(title, paginate = { 1 }) { _, _ -> fail() })
                    assertIs<PrintResult.Failed>(nested.run { systemPrint(nested, parent, "$directory/nested") })
                    assertFalse(binding.chooseSaveFile(SaveFileOptions("Busy", "n.pdf")) { fail() })
                    if (stop == "close") {
                        assertNotEquals(0, PostMessageW(parent, WM_CLOSE.toUInt(), 0u, 0))
                    } else {
                        val button = assertNotNull(GetDlgItem(panel, IDCANCEL))
                        assertNotEquals(0, PostMessageW(button, BM_CLICK.toUInt(), 0u, 0))
                        if (stop == "checkpoint") {
                            page.checkCancelled()
                            fail("Render continued after cancellation")
                        }
                    }
                }
                assertTrue(dialogs.print(doc) { delivered = true })
                while (outcome == null && GetMessageW(message.ptr, null, 0u, 0u) > 0) {
                    TranslateMessage(message.ptr)
                    DispatchMessageW(message.ptr)
                }
                assertEquals(PrintResult.Cancelled, outcome, stop)
                assertEquals(listOf(1, 2), calls)
                assertTrue(exists("$stop-1"))
                assertFalse(exists("$stop-2"))
                assertFalse(exists("nested-1"))
                assertEquals(stop != "close", delivered)
                assertEquals(stop == "close", binding.closed)
                assertNull(FindWindowW("#32770", title))
            } finally {
                dialogs.close()
                binding.close()
                if (IsWindow(parent) != 0) DestroyWindow(parent)
            }
        }
    }
}
