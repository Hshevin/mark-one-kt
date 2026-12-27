package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlin.test.*

class BitmapTest {
    @Test fun menuMeasurementMatchesTheTranslatedNativeDrawingAndPreservesSelection() {
        val run: () -> Unit = { fail("paint must not select an item") }
        val menu = MenuState(listOf(
            MenuEntry("blue", "Blue", checked = true, detail = "Ctrl+B", swatch = Rgba(40, 113, 230), choose = run),
            MenuEntry("white", "White", swatch = Rgba(255, 255, 255)) { fail() },
            MenuEntry("old", "Other", false, true, "", false, run),
        ))
        val region = Rect(20.0, 12.0, 360.0, 224.0)
        val bounds = region.copy(x = 0.0, y = 0.0)
        val anchor = Rect(280.0, 175.0, 50.0, 28.0)
        for (dark in listOf(false, true)) for (scale in listOf(1.0, 1.25, 2.0)) {
            val box = menu.frame(anchor, bounds)
            bitmap((400 * scale).toInt(), (248 * scale).toInt(), scale, null) { canvas ->
                val scene = Scene(canvas, Theme(dark).palette.colors(), scale, mutableListOf(), null, null)
                val items = scene.describeControls {
                    scene.inside(region) { menu.paint(scene, "colors", "Colors", anchor, bounds, run, run) }
                }
                assertEquals(box.translate(region.x, region.y), items.single { it.id == "colors" }.at)
                assertEquals(listOf("blue"), items.filter { it.selected }.map { it.id })
                assertEquals(listOf("Blue", "White", "Other"), items.filter { it.role == Role.MENU_ITEM }.map { it.name })
            }
        }
    }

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
