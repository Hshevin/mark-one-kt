package gallery

import io.github.hshevin.marki.Role
import kotlin.test.*

class DocumentMenuTest {
    @Test fun explicitOverflowTargetPublishesTheWholeDocumentList() {
        val frame = render(Options(page = "DocumentTabs", state = "menu", target = "docs/all", width = 296, height = 460))
        assertEquals(3, frame.nodes.single { it.role == Role.MENU }.count)
        assertEquals(listOf(0, 1, 2), frame.nodes.filter { it.role == Role.MENU_ITEM }.map { it.index })
    }
}
