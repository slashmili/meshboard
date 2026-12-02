@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package meshboard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

class NativePresenceUiTest {
    @get:Rule val rule = createComposeRule()
    private class Board : BoardController {
        override val state = MutableStateFlow(BoardState(participants = listOf(PeerPresence("peer-neon", "Neon friend", Point(300.0, 250.0)))))
        val moves = mutableListOf<Point?>()
        var changes = 0
        override fun setDisplayName(name: String) { state.value = state.value.copy(localName = name) }
        override fun cursor(point: Point?) { moves.add(point) }
        override fun newId() = "unexpected"
        override fun put(element: BoardElement) { changes++ }
        override fun remove(ids: List<String>) { changes++ }
        override fun move(ids: List<String>, delta: Point) { changes++ }
        override fun undo() { changes++ }
        override fun redo() { changes++ }
        override fun preview(element: BoardElement?) { }
        override fun share(origin: String) { }
        override fun join(invite: String) { }
        override fun retry() { }
        override fun leave() { }
    }
    @Test fun participantsSupportsNamesValidationCancelAndLivePeerCleanup() {
        val board = Board()
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MobileBoardApp(board, appearanceStore = lightAppearance()) } }
        rule.onNodeWithTag("mobile-participants").performClick()
        rule.onNodeWithText("Neon friend").assertExists()
        val input = rule.onNodeWithTag("participant-name-input")
        input.performTextReplacement(" ")
        rule.onNodeWithText("Use name").assertIsNotEnabled()
        input.performTextReplacement("  Neon artist 🌿  ")
        rule.onNodeWithText("Use name").performClick()
        rule.runOnIdle { assertEquals("Neon artist 🌿", board.state.value.localName); assertEquals(0, board.changes) }
        val dialog = File("build/test-artifacts/native-participants-tablet.png"); dialog.parentFile.mkdirs(); ImageIO.write(rule.onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", dialog)
        input.performTextReplacement("Cancelled")
        rule.onNodeWithText("Back to the board").performClick()
        rule.onNodeWithTag("mobile-participants").performClick()
        input.assertTextContains("Neon artist 🌿")
        rule.runOnIdle { board.state.value = board.state.value.copy(participants = emptyList()) }
        rule.onNodeWithText("Neon friend").assertDoesNotExist()
        rule.onNodeWithText("No one else is connected yet. Use Share to invite someone.").assertExists()
    }
    @Test fun hoverWithoutDrawingClearsOnBackgroundAndModalAndRendersRemoteCursor() {
        val board = Board()
        val active = mutableStateOf(true)
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MobileBoardApp(board, appearanceStore = lightAppearance(), appActive = active.value) } }
        val canvas = rule.onNodeWithTag("mobile-canvas")
        canvas.performMouseInput { moveTo(Offset(400f, 300f)) }
        rule.runOnIdle { assertEquals(Point(400.0, 300.0), board.moves.last()); assertEquals(0, board.changes) }
        val image = canvas.captureToImage().toAwtImage()
        val color = java.awt.Color.decode(presenceColor("peer-neon")).rgb and 0xffffff
        assertTrue((300..320).any { x -> (250..275).any { y -> image.getRGB(x,y) and 0xffffff == color } }, "Remote cursor must be rendered independently of board elements")
        val file = File("build/test-artifacts/native-presence.png"); file.parentFile.mkdirs(); ImageIO.write(image,"png",file)
        rule.runOnIdle { active.value = false }
        rule.runOnIdle { assertNull(board.moves.last()) }
        rule.waitForIdle()
        rule.runOnIdle { active.value = true }
        rule.waitForIdle()
        canvas.performMouseInput { moveTo(Offset(450f, 350f)) }
        rule.runOnIdle { assertEquals(Point(450.0, 350.0), board.moves.last()) }
        rule.onNodeWithTag("mobile-participants").performClick()
        rule.runOnIdle { assertNull(board.moves.last()); assertTrue(board.state.value.elements.isEmpty()) }
    }
    @Test fun desktopConnectionPillOpensParticipantsBesideShare() {
        val board = Board()
        rule.setContent { Box(Modifier.requiredSize(1280.dp, 800.dp)) { MeshboardApp(board, appearanceStore = lightAppearance()) } }
        rule.onNodeWithTag("desktop-participants").performClick()
        rule.onNodeWithTag("participant-name-input").performTextReplacement("Desktop artist")
        rule.onNodeWithText("Use name").performClick()
        rule.runOnIdle { assertEquals("Desktop artist", board.state.value.localName); assertEquals(0, board.changes) }
        rule.onNodeWithText("Neon friend").assertExists()
        val file = File("build/test-artifacts/native-participants-desktop.png"); file.parentFile.mkdirs(); ImageIO.write(rule.onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", file)
        rule.onNodeWithText("Back to the board").performClick()
        rule.onNodeWithTag("drawing-canvas").performMouseInput { moveTo(Offset(500f, 350f)); scroll(1f) }
        rule.runOnIdle { assertEquals(Point(500.0, 382.0), board.moves.last()) }

    }
    @Test fun participantsRemainsReachableInCompactTabletMenu() {
        val board = Board()
        rule.setContent { Box(Modifier.requiredSize(390.dp, 650.dp)) { MobileBoardApp(board, appearanceStore = lightAppearance()) } }
        rule.onNodeWithTag("mobile-more").performClick()
        rule.onNodeWithTag("mobile-participants").performScrollTo().performClick()
        rule.onNodeWithTag("participant-name-input").assertExists()
    }
}
