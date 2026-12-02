package dev.meshboard.android

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import kotlinx.coroutines.test.StandardTestDispatcher
import meshboard.*
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RecoveryTest {
    @get:Rule val rule = createComposeRule(effectContext = StandardTestDispatcher())
    @Test fun explicitRecoverySurvivesControllerRestartAndDeletePreservesDrawing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = Files.createTempDirectory(context.noBackupFilesDir.toPath(), "recovery-test-")
        val storage = FileRecoveryStorage(directory)
        var current by mutableStateOf(AndroidController(context, recoveryStorage = storage))
        try {
            current.rename("Recovered Tablet Board")
            current.put(BoardElement("kept", "pen", "#123456", 2.0, listOf(Point(1.0, 2.0))))
            rule.setContent { key(current) { MobileBoardApp(current, defaultOrigin = "http://127.0.0.1:9", appearanceStore = MemoryAppearanceStore(Appearance.Light)) } }
            rule.onNodeWithTag("mobile-more").performClick()
            rule.onNodeWithTag("mobile-recovery").performScrollTo().performClick()
            rule.onNodeWithText("Remember this board on this device").performScrollTo().performClick()
            rule.waitUntil(10_000) { current.state.value.recovery.enabled }
            val invite = current.state.value.invite
            rule.onNodeWithText("Keep drawing").performClick()
            rule.runOnIdle {
                current.close()
                current = AndroidController(context, recoveryStorage = storage)
                assertFalse(current.state.value.recovery.enabled)
                assertTrue(current.state.value.elements.isEmpty())
            }
            rule.onNodeWithTag("mobile-more").performClick()
            rule.onNodeWithTag("mobile-recovery").performScrollTo().performClick()
            rule.onNodeWithText("Recovered Tablet Board").assertExists()
            rule.onNodeWithText("Resume").performScrollTo().performClick()
            rule.waitUntil(10_000) { current.state.value.elements.map { it.id } == listOf("kept") }
            rule.runOnIdle { assertEquals(invite, current.state.value.invite) }
            rule.onNodeWithTag("mobile-more").performClick()
            rule.onNodeWithTag("mobile-recovery").performScrollTo().performClick()
            rule.onNodeWithText("Delete saved copy").performScrollTo().performClick()
            rule.waitUntil(10_000) { current.state.value.recovery.entries.isEmpty() && !current.state.value.recovery.enabled }
            rule.onNodeWithText("Keep drawing").performClick()
            rule.runOnIdle { assertEquals(listOf("kept"), current.state.value.elements.map { it.id }); assertTrue(storage.ids().isEmpty()) }
        } finally { current.close(); directory.toFile().deleteRecursively() }
    }
}
