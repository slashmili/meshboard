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

class BoardNameUiTest {
    @get:Rule val rule = createComposeRule()
    @Test fun tabletRenameSavesCancelsAndUndoesWithoutDrawing() {
        LocalBoardController { "unused" }.use { board ->
            rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MobileBoardApp(board, appearanceStore = lightAppearance()) } }
            rule.onNodeWithText(DEFAULT_BOARD_NAME).performClick()
            rule.onNodeWithTag("board-name-input").performTextReplacement("Tablet name")
            rule.onNodeWithText("Save name").performClick()
            rule.runOnIdle { assertEquals("Tablet name", board.state.value.boardName); assertEquals(0, board.state.value.elements.size) }
            rule.onNodeWithText("Tablet name").performClick()
            rule.onNodeWithTag("board-name-input").performTextReplacement("Cancelled")
            rule.onNodeWithText("Cancel").performClick()
            rule.runOnIdle { assertEquals("Tablet name", board.state.value.boardName); board.undo() }
            rule.onNodeWithText(DEFAULT_BOARD_NAME).assertExists()
        }
    }
}
