package consumer

import io.github.hshevin.marki.SceneStyle
import kotlin.test.Test

class DocumentCommandsTest {
    @Test fun aCustomHostCanRouteDocumentCommandsAcrossRegions() {
        checkDocumentTabs()
        checkAccessRegions(SceneStyle.light)
    }
}
