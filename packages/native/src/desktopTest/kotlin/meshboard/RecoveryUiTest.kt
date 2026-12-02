package meshboard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecoveryUiTest {
    @get:Rule val rule = createComposeRule()
    @Test fun desktopSavedBoardsControlIsReachableWithoutCrowdingHeader() {
        DesktopController(recoveryStorage = MemoryRecoveryStorage()).use { controller ->
            rule.setContent { Box(Modifier.requiredSize(1024.dp, 650.dp)) { MeshboardApp(controller, "http://127.0.0.1:9", { null }, lightAppearance()) } }
            rule.onNodeWithText("Saved boards").assertIsDisplayed().performClick()
            rule.onNodeWithText("Remember this board on this device").assertExists()
            rule.onNodeWithText("Keep drawing").performClick()
            rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
        }
    }
    @Test fun narrowTabletMenuReachesNamedRecoveryAndDeletionKeepsDrawing() {
        val storage = MemoryRecoveryStorage()
        DesktopController(recoveryStorage = storage).use { controller ->
            controller.rename("Tablet Recovery Board")
            controller.put(BoardElement("kept", "pen", "#123456", 2.0, listOf(Point(1.0, 2.0))))
            rule.setContent { Box(Modifier.requiredSize(390.dp, 700.dp)) { MobileBoardApp(controller, defaultOrigin = "http://127.0.0.1:9", appearanceStore = lightAppearance()) } }
            rule.onNodeWithTag("mobile-more").performClick()
            rule.onNodeWithTag("mobile-recovery").performScrollTo().performClick()
            rule.onNodeWithText("Remember this board on this device").performScrollTo().performClick()
            rule.waitUntil(10_000) { controller.state.value.recovery.enabled }
            rule.onAllNodesWithText("Tablet Recovery Board").assertCountEquals(2)
            rule.onNodeWithText("Delete saved copy").performScrollTo().performClick()
            rule.waitUntil(10_000) { controller.state.value.recovery.entries.isEmpty() }
            rule.onNodeWithText("Keep drawing").performClick()
            rule.runOnIdle { assertTrue(storage.ids().isEmpty()); assertEquals(listOf("kept"), controller.state.value.elements.map { it.id }) }
        }
    }
}
