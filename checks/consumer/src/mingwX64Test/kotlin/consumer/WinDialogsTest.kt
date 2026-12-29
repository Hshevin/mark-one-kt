@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import io.github.hshevin.marki.*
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
}
