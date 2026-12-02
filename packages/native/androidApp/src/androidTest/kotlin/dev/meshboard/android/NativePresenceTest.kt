package dev.meshboard.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class NativePresenceTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>(effectContext = StandardTestDispatcher())
    @Test fun sessionNameIsEphemeralAndSurvivesActivityRecreationWithoutEditingBoard() {
        fun controller() = ViewModelProvider(rule.activity)[BoardViewModel::class.java].controller
        rule.onNodeWithTag("mobile-participants").performClick()
        rule.onNodeWithTag("participant-name-input").performTextReplacement(" ")
        rule.onNodeWithText("Use name").assertIsNotEnabled()
        rule.onNodeWithTag("participant-name-input").performTextReplacement("Tablet artist 🌿")
        rule.onNodeWithText("Use name").performClick()
        rule.waitUntil(5000) { controller().state.value.localName == "Tablet artist 🌿" }
        rule.onNodeWithText("Back to the board").performClick()
        rule.activityRule.scenario.recreate()
        rule.onNodeWithTag("mobile-participants").performClick()
        rule.onNodeWithTag("participant-name-input").assertTextContains("Tablet artist 🌿")
        rule.runOnIdle {
            assertEquals(0, controller().state.value.elements.size)
            assertFalse(controller().state.value.canUndo)
        }
        rule.onNodeWithText("Back to the board").performClick()
    }
}
