@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import consumer.gtk.*
import io.github.hshevin.marki.*
import kotlin.test.*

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
}
