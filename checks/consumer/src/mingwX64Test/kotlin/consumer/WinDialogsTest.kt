@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import platform.posix.getenv
import platform.windows.*
import kotlin.test.*

class WinDialogsTest {
    @Test fun applicationOwnedWindow() {
        val parent = assertNotNull(CreateWindowExW(0u, "STATIC", "", WS_POPUP.toUInt(),
            0, 0, 420, 250, null, null, GetModuleHandleW(null), null))
        val view = WinView(parent, object : SurfaceContent {}) {}
        verifyDialogs(nativeDialogs(parent), nativeDialogs(parent)) {
            view.surface.close()
            assertNotEquals(0, IsWindow(parent))
            DestroyWindow(parent)
        }
    }

    /** Opt-in only. A private Wine display chooses the second filter, then cancels the next panel. */
    @Test fun secondPdfFilterInASuppliedDirectory() = memScoped {
        val directory = getenv("MARKI_TEST_SAVE_DIR")?.toKString() ?: return@memScoped
        val parent = assertNotNull(CreateWindowExW(0u, "STATIC", "", WS_POPUP.toUInt(),
            0, 0, 420, 250, null, null, GetModuleHandleW(null), null))
        val dialogs = nativeDialogs(parent)
        val keep = SaveFileType("Editable", "pdf")
        val flat = SaveFileType("Flattened", "pdf")
        val options = SaveFileOptions("MarkI Save", suggestedFileName("Sample:2026"), listOf(keep, flat), directory)
        val message = alloc<MSG>()
        fun waitFor(request: SaveFileOptions): SaveFileSelection? {
            var selected: SaveFileSelection? = null
            var done = false
            check(dialogs.chooseSaveDestination(request) { selected = it; done = true })
            while (!done && GetMessageW(message.ptr, null, 0u, 0u) > 0) {
                TranslateMessage(message.ptr)
                DispatchMessageW(message.ptr)
            }
            check(done)
            return selected
        }
        try {
            val selected = waitFor(options)
            assertSame(flat, selected?.type)
            assertEquals(1, selected?.typeIndex)
            assertEquals("$directory\\Sample_2026.pdf", selected?.path)
            assertNull(waitFor(SaveFileOptions("Cancel PDF", "n.pdf")))
        } finally {
            dialogs.close()
            DestroyWindow(parent)
        }
    }
}
