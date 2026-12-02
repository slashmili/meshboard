@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package meshboard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import kotlin.test.assertEquals

class SnapshotMenuUiTest {
    private class Board : BoardController {
        override val state = MutableStateFlow(BoardState(boardName = "Neon Workshop"))
        override fun newId() = "test"
        var puts = 0
        override fun put(element: BoardElement) { puts++ }
        override fun remove(ids: List<String>) {}
        override fun move(ids: List<String>, delta: Point) {}
        override fun undo() {}
        override fun redo() {}
        override fun preview(element: BoardElement?) {}
        override fun share(origin: String) {}
        override fun join(invite: String) {}
        override fun retry() {}
        override fun leave() {}
    }
    @Test fun wideTabletMenuKeepsLowerActionsReachableAndSnapshotDismissalRetainsBoard() = runDesktopComposeUiTest(width = 1024, height = 768) {
        val board = Board()
        setContent { Box(Modifier.fillMaxSize()) { MobileBoardApp(board, appearanceStore = lightAppearance()) } }
        onNodeWithTag("mobile-more").performClick()
        onNodeWithTag("tablet-panel-board", useUnmergedTree = true).performTouchInput { click(Offset(width - 6f, height / 2f)) }
        onNodeWithTag("tablet-panel-board", useUnmergedTree = true).assertExists()
        onNodeWithTag("mobile-help").performScrollTo().assertIsDisplayed()
        onNodeWithTag("snapshot-actions").performScrollTo().performClick()
        onNodeWithTag("snapshot-export").assertIsDisplayed()
        onNodeWithTag("snapshot-import").assertIsDisplayed()
        onNodeWithText("Cancel").performClick()
        runOnIdle { assertEquals("Neon Workshop", board.state.value.boardName); assertEquals(0, board.state.value.elements.size) }
        onNodeWithTag("mobile-help").performScrollTo().assertIsDisplayed()
        onNodeWithTag("tablet-scrim").performTouchInput { click(Offset(10f, 10f)) }
        onNodeWithTag("tablet-panel-board", useUnmergedTree = true).assertDoesNotExist()
        runOnIdle { assertEquals(0, board.puts) }
    }
    @Test fun desktopSnapshotActionsRemainReachableInNarrowAndWideWindows() {
        for (width in listOf(1024, 1280)) runDesktopComposeUiTest(width = width, height = 768) {
            setContent { MeshboardApp(Board(), appearanceStore = lightAppearance()) }
            onNodeWithTag("snapshot-actions").assertIsDisplayed().performClick()
            onNodeWithTag("snapshot-export").assertIsDisplayed()
            onNodeWithText("Cancel").performClick()
            onNodeWithText("Share", substring = false).assertIsDisplayed()
        }
    }

}
