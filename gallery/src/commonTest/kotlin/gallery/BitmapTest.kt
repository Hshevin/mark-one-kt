package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlin.test.*

class BitmapTest {
    @Test fun realPlatformAdvancesAndNestedClipsRemainAvailableWithoutAWindow() {
        for (scale in listOf(1.0, 1.25, 2.0)) {
            bitmap((480 * scale).toInt(), (240 * scale).toInt(), scale, null) { canvas ->
                val theme = Theme(false)
                val scene = Scene(canvas, theme.palette.colors(), scale, mutableListOf(), null, null)
                assertTrue(assertNotNull(scene.labelWidth("文件 Wi")) > 0.0)
                assertTrue(assertNotNull(scene.labelWidth("WW")) > assertNotNull(scene.labelWidth("ii")))
                val items = scene.describeControls {
                    scene.inside(Rect(10.0, 10.0, 460.0, 220.0)) {
                        UiState().paint(scene, Rect(0.0, 0.0, 460.0, 220.0), theme) {
                            toolbar {
                                iconButton("back", Icon.BACK, "Back") {}
                                title("name", "MarkI")
                                spacer()
                                button("refresh", "Refresh") {}
                            }
                        }
                    }
                }
                assertEquals(listOf("back", "name", "refresh"), items.map { it.id })
                assertTrue(items.last().at.right <= 470.0)
            }
        }
    }
}
