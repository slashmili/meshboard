@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package meshboard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import javax.imageio.ImageIO
import org.junit.After
import org.junit.Rule
import org.junit.Test
import kotlin.test.*

class AppTest {
    @get:Rule val rule = createComposeRule()
    private val documents = mutableListOf<LocalBoardController>()
    private fun localBoard(createId: () -> String) = LocalBoardController(createId).also { documents.add(it) }
    @After fun closeDocuments() { documents.forEach { it.close() }; documents.clear() }
    private inner class LocalController : BoardController {
        override val state = MutableStateFlow(BoardState())
        private val local = localBoard { "unused" }
        private var next = 0
        override fun newId() = "test-${++next}"
        private fun sync() { val next = local.state.value; state.value = state.value.copy(elements = next.elements, canUndo = next.canUndo, canRedo = next.canRedo) }
        override fun put(element: BoardElement) { local.put(element); sync() }
        override fun remove(ids: List<String>) { local.remove(ids); sync() }
        override fun move(ids: List<String>, delta: Point) { local.move(ids, delta); sync() }
        override fun undo() { local.undo(); sync() }
        override fun redo() { local.redo(); sync() }
        override fun preview(element: BoardElement?) {}
        override fun share(origin: String) { state.value = state.value.copy(invite = "$origin/#room=123e4567-e89b-42d3-a456-426614174000", signaling = true) }
        override fun join(invite: String) { state.value = BoardState(invite = invite, signaling = true) }
        override fun leave() { local.discard(); state.value = BoardState() }
        override fun retry() {}
    }
    private fun render(controller: BoardController, height: Int = 768) {
        rule.setContent { Box(Modifier.requiredSize(1024.dp, height.dp)) { MeshboardApp(controller, qrImage = ::qrImage, appearanceStore = lightAppearance()) } }
    }
    private fun drag() = rule.onNodeWithTag("drawing-canvas").performMouseInput {
        moveTo(Offset(350f, 250f)); press(); moveTo(Offset(460f, 330f)); release()
    }
    private fun mobileTool(wire: String) {
        if (rule.onAllNodesWithTag("mobile-tool-$wire").fetchSemanticsNodes().isEmpty()) {
            val opener = when {
                rule.onAllNodesWithTag("mobile-tools").fetchSemanticsNodes().isNotEmpty() -> "mobile-tools"
                wire in listOf("rectangle", "ellipse", "line", "arrow") -> "mobile-shapes"
                else -> "mobile-insert"
            }
            rule.onNodeWithTag(opener).performClick()
        }
        rule.onNodeWithTag("mobile-tool-$wire").performScrollToIfPossible().performClick()
    }
    private fun SemanticsNodeInteraction.performScrollToIfPossible(): SemanticsNodeInteraction {
        // Dock buttons are no longer in a scrolling row; only tool sheets scroll.
        if (rule.onAllNodesWithTag("tablet-scrim").fetchSemanticsNodes().isNotEmpty()) performScrollTo()
        return this
    }
    private fun toolProperties() {
        rule.onNodeWithTag("mobile-more").performClick()
        rule.onNodeWithTag("mobile-tool-properties").performScrollTo().performClick()
    }
    @Test fun desktopHistoryControlsRestoreDrawingAndClearRedoOnNewEdit() {
        val controller = LocalController(); render(controller)
        rule.onNodeWithTag("undo").assertIsNotEnabled()
        rule.onNodeWithTag("redo").assertIsNotEnabled()
        drag()
        rule.onNodeWithTag("undo").performClick()
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
        rule.onNodeWithTag("redo").performClick()
        rule.runOnIdle { assertEquals(1, controller.state.value.elements.size) }
        rule.onNodeWithTag("undo").performClick(); drag()
        rule.onNodeWithTag("redo").assertIsNotEnabled()
    }
    @Test fun mobileCapturedGesturesCancelAtCanvasBoundaryAndRecoverAfterLift() {
        var next = 0
        val controller = localBoard { "boundary-${++next}" }
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MobileBoardApp(controller, appearanceStore = lightAppearance()) } }
        for (tool in listOf("pen", "rectangle", "arrow", "text", "sticky", "hand")) {
            mobileTool(tool)
            rule.onNodeWithTag("mobile-canvas").performTouchInput {
                down(Offset(200f, 100f)); moveTo(Offset(250f, 120f))
                moveTo(Offset(250f, -20f)); moveTo(Offset(200f, 100f)); up()
            }
            rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty(), tool) }
            rule.onNodeWithTag("text-editor").assertDoesNotExist()
        }
        mobileTool("pen")
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(100f, 100f)); moveTo(Offset(150f, 120f)); cancel()
        }
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(100f, 100f)); moveTo(Offset(150f, 120f)); up()
        }
        rule.runOnIdle { assertEquals(1, controller.state.value.elements.size) }
    }

    @Test fun mobileBoundaryProtectsEraserAndCancelsPinchUntilEveryFingerLifts() {
        var next = 0
        val controller = localBoard { "routing-${++next}" }
        val hidden = BoardElement("hidden", "pen", "#293b36", 3.0,
            listOf(Point(500.0, -50.0), Point(600.0, -50.0)))
        controller.put(hidden)
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MobileBoardApp(controller, appearanceStore = lightAppearance()) } }
        mobileTool("eraser")
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(500f, 100f)); moveTo(Offset(500f, -50f)); up()
        }
        rule.runOnIdle { assertEquals(listOf(hidden), controller.state.value.elements) }
        mobileTool("pen")
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(0, Offset(100f, 100f)); down(1, Offset(200f, 200f))
            moveTo(1, Offset(200f, -10f)); moveTo(1, Offset(200f, 200f)); up(1)
            moveTo(0, Offset(150f, 150f)); up(0)
        }
        rule.runOnIdle { assertEquals(listOf(hidden), controller.state.value.elements) }
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(100f, 100f)); moveTo(Offset(150f, 120f)); up()
        }
        rule.runOnIdle { assertEquals(2, controller.state.value.elements.size) }
    }

    @Test fun mobileControlGesturesCannotEnterCanvasAndMenuBlocksDrawing() {
        var next = 0
        val controller = localBoard { "controls-${++next}" }
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MobileBoardApp(controller, appearanceStore = lightAppearance()) } }
        rule.onNodeWithTag("mobile-tool-pen").performTouchInput {
            down(center); moveTo(Offset(center.x, height + 200f)); up()
        }
        rule.onNodeWithTag("mobile-header").performTouchInput {
            down(Offset(200f, 20f)); moveTo(Offset(200f, 350f)); up()
        }
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
        toolProperties()
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(200f, 200f)); moveTo(Offset(300f, 250f)); up()
        }
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
    }

    @Test fun mobileErrorOverlayStopsCapturedDrawingAndDialogsBlockCanvas() {
        val controller = LocalController()
        controller.state.value = controller.state.value.copy(error = "Connection unavailable")
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MobileBoardApp(controller, appearanceStore = lightAppearance()) } }
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(512f, 100f)); moveTo(Offset(512f, 5f));
            moveTo(Offset(512f, 100f)); up()
        }
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
        rule.onNodeWithTag("mobile-more").performClick()
        rule.onNodeWithTag("mobile-help").performScrollTo().performClick()
        rule.onNodeWithText("Back to the board").assertExists()
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(100f, 100f)); moveTo(Offset(150f, 120f)); up()
        }
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
        // Touching the scrim dismisses the dialog without drawing underneath.
        rule.onNodeWithText("Back to the board").assertDoesNotExist()
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(100f, 100f)); moveTo(Offset(150f, 120f)); up()
        }
        rule.runOnIdle { assertEquals(1, controller.state.value.elements.size) }
    }

    @Test fun mobileRenderingClipsRemoteInkAtToolbarBoundary() {
        val controller = localBoard { "unused" }
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MobileBoardApp(controller, appearanceStore = lightAppearance()) } }
        val before = rule.onRoot().captureToImage().toAwtImage()
        rule.runOnIdle {
            controller.put(BoardElement("outside", "pen", "#ff0000", 32.0,
                listOf(Point(500.0, -200.0), Point(500.0, 20.0))))
        }
        val canvasTop = rule.onNodeWithTag("mobile-canvas").fetchSemanticsNode().boundsInRoot.top.toInt()
        fun assertToolbarUnchanged(image: java.awt.image.BufferedImage) {
            for (y in 0 until canvasTop) {
                assertEquals(before.getRGB(500, y), image.getRGB(500, y), "Ink leaked at y=$y")
            }
        }
        val after = rule.onRoot().captureToImage().toAwtImage()
        assertToolbarUnchanged(after)
        assertEquals(0xff0000, after.getRGB(500, canvasTop + 10) and 0xffffff,
            "The saved stroke must remain visible inside the canvas")
        // Draw as high as possible: the upper half of this live stroke would
        // overlap the toolbar unless drafts are clipped as well as saved ink.
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(400f, 0f)); moveTo(Offset(700f, 0f))
        }
        val draft = rule.onRoot().captureToImage().toAwtImage()
        assertToolbarUnchanged(draft)
        assertTrue((draft.getRGB(600, canvasTop) and 0xffffff) != (before.getRGB(600, canvasTop) and 0xffffff),
            "The active top-edge stroke must actually render")
        val file = File("build/test-artifacts/mobile-toolbar-clipping.png")
        file.parentFile.mkdirs(); ImageIO.write(draft, "png", file)
        rule.onNodeWithTag("mobile-canvas").performTouchInput { up() }
        rule.runOnIdle { assertEquals(2, controller.state.value.elements.size) }
        assertToolbarUnchanged(rule.onRoot().captureToImage().toAwtImage())
    }

    @Test fun mobileHistoryControlsUndoAndRedoTouchDrawing() {
        var next = 0
        val controller = localBoard { "history-${++next}" }
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MobileBoardApp(controller, appearanceStore = lightAppearance()) } }
        rule.onNodeWithTag("mobile-undo").assertIsNotEnabled()
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(200f, 200f)); moveTo(Offset(300f, 280f)); up()
        }
        rule.onNodeWithTag("mobile-undo").performClick()
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
        rule.onNodeWithTag("mobile-redo").performClick()
        rule.runOnIdle { assertEquals(1, controller.state.value.elements.size) }
    }
    @Test fun drawingToolsAndEraserWorkThroughPointerInput() {
        val controller = LocalController(); render(controller)
        rule.onNodeWithText("Meshboard", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Meshboard logo").assertIsDisplayed()
        drag()
        rule.runOnIdle { assertEquals("pen", controller.state.value.elements.single().type) }
        rule.onNodeWithTag("tool-rectangle").performClick(); drag()
        rule.runOnIdle { assertEquals(listOf("pen", "rectangle"), controller.state.value.elements.map { it.type }) }
        rule.onNodeWithTag("tool-eraser").performClick()
        rule.onNodeWithTag("drawing-canvas").performMouseInput { click(Offset(350f, 250f)) }
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
        rule.onNodeWithText("+").performClick()
        rule.onNodeWithTag("zoom").assertTextEquals("120%")
        rule.onNodeWithText("Reset view").performClick()
        rule.onNodeWithTag("zoom").assertTextEquals("100%")
        rule.onNodeWithTag("tool-pen").performClick(); drag()
        val screenshot = rule.onRoot().captureToImage().toAwtImage()
        val file = File("build/test-artifacts/desktop-board.png"); file.parentFile.mkdirs(); ImageIO.write(screenshot, "png", file)
    }
    @Test fun arrowsCanBeDrawnAndErasedAtMinimumWindowHeight() {
        val controller = LocalController(); render(controller, 650)
        rule.onNodeWithTag("tool-arrow").assertIsDisplayed().performClick(); drag()
        rule.runOnIdle { assertEquals("arrow", controller.state.value.elements.single().type) }
        rule.onNodeWithTag("tool-eraser").performClick()
        rule.onNodeWithTag("drawing-canvas").performMouseInput { click(Offset(460f, 330f)) }
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
    }
    @Test fun nativeCanCreateAndJoinInvites() {
        val controller = LocalController(); render(controller)
        rule.onNodeWithText("Share", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Create invite").performClick()
        rule.onNodeWithTag("invite").assertExists()
        rule.onNodeWithContentDescription("QR code for this board").assertExists()
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithText("Join", useUnmergedTree = true).performClick()
        val invite = "http://127.0.0.1:5173/#room=123e4567-e89b-42d3-a456-426614174001"
        rule.onNodeWithTag("join-link").performTextInput(invite)
        rule.onNodeWithText("Join board", useUnmergedTree = true).performClick()
        rule.runOnIdle { assertEquals(invite, controller.state.value.invite) }
    }

    @Test fun localMobileCanvasDrawsAndConfirmsClearWithoutSharing() {
        var next = 0
        val controller = localBoard { "local-${++next}" }
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MobileBoardApp(controller, appearanceStore = lightAppearance()) } }
        rule.onNodeWithTag("mobile-connection-status", useUnmergedTree = true).assertTextEquals("Local only")
        rule.onNodeWithTag("mobile-join").assertDoesNotExist()
        rule.onNodeWithTag("mobile-share").assertDoesNotExist()
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(200f, 200f)); moveTo(Offset(300f, 280f)); up()
        }
        rule.runOnIdle { assertEquals(1, controller.state.value.elements.size) }
        rule.onNodeWithTag("mobile-more").performClick()
        rule.onNodeWithTag("mobile-clear").performScrollTo().performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.runOnIdle { assertEquals(1, controller.state.value.elements.size) }
        rule.onNodeWithTag("mobile-more").performClick()
        rule.onNodeWithTag("mobile-clear").performScrollTo().performClick()
        rule.onNodeWithTag("mobile-confirm-clear").performClick()
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
    }
    @Test fun desktopAppearanceChangesWithoutDiscardingDrawing() {
        val controller = LocalController(); val store = MemoryAppearanceStore(Appearance.Light)
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MeshboardApp(controller, qrImage = ::qrImage, appearanceStore = store) } }
        drag()
        val before = controller.state.value.elements
        fun canvas() = rule.onNodeWithTag("drawing-canvas").captureToImage().toAwtImage()
        fun brightness(image: java.awt.image.BufferedImage, x: Int, y: Int): Int { val scale = image.width / 1024.0; val c = java.awt.Color(image.getRGB((x * scale).toInt(), (y * scale).toInt())); return (c.red + c.green + c.blue) / 3 }
        val light = canvas()
        assertTrue(brightness(light, 405, 290) < 120, "Light mode renders canonical dark ink")
        assertTrue(brightness(light, 700, 560) > 230, "Light mode keeps a paper canvas")
        rule.onNodeWithText("Appearance", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Dark").performClick()
        rule.onNodeWithText("Dark").assertIsSelected()
        rule.onNodeWithText("Done").performClick()
        rule.runOnIdle { assertEquals(Appearance.Dark, store.load()) }
        val dark = rule.onRoot().captureToImage().toAwtImage()
        assertEquals(0x202922, dark.getRGB(5, 5) and 0xffffff)
        val darkCanvas = canvas()
        assertTrue(brightness(darkCanvas, 405, 290) > 150, "Dark mode lightens dark ink for display")
        assertTrue(brightness(darkCanvas, 700, 560) < 40, "Dark mode darkens the canvas")
        val file = File("build/test-artifacts/desktop-dark.png"); file.parentFile.mkdirs(); ImageIO.write(dark, "png", file)
        rule.runOnIdle { assertEquals(before, controller.state.value.elements) }
        rule.onNodeWithText("Appearance", useUnmergedTree = true).performClick()
        rule.onNodeWithText("Light").performClick()
        rule.onNodeWithText("Light").assertIsSelected()
        rule.onNodeWithText("System").performClick()
        rule.onNodeWithText("System").assertIsSelected()
        rule.onNodeWithText("Done").performClick()
        rule.runOnIdle { assertEquals(before, controller.state.value.elements); assertEquals(Appearance.System, store.load()) }
    }

    @Test fun desktopRestoresPersistedAppearance() {
        val store = MemoryAppearanceStore(Appearance.Dark)
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MeshboardApp(LocalController(), qrImage = ::qrImage, appearanceStore = store) } }
        val image = rule.onRoot().captureToImage().toAwtImage()
        assertEquals(0x202922, image.getRGB(5, 5) and 0xffffff)
    }

    @Test fun desktopSelectionMovesGroupsAndEscapeCancelsDraftMove() {
        val controller = LocalController()
        for ((id,x) in listOf("one" to 450.0, "two" to 650.0)) controller.put(BoardElement(id,"rectangle","#293b36",3.0,listOf(Point(x,200.0),Point(x+60,260.0))))
        render(controller, 650)
        rule.onNodeWithTag("tool-select").assertIsDisplayed().performClick()
        rule.onNodeWithTag("drawing-canvas").performMouseInput { moveTo(Offset(400f,150f)); press(); moveTo(Offset(750f,300f)); release() }
        rule.onNodeWithTag("drawing-canvas").performMouseInput { moveTo(Offset(480f,230f)); press(); moveTo(Offset(580f,330f)); release() }
        rule.runOnIdle { assertEquals(listOf(550.0,750.0), controller.state.value.elements.map { it.points.first().x }) }
        val before = controller.state.value.elements
        rule.onNodeWithTag("drawing-canvas").performMouseInput { moveTo(Offset(580f,330f)); press(); moveTo(Offset(680f,430f)) }
        rule.onNodeWithTag("drawing-canvas").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Escape) }
        rule.onNodeWithTag("drawing-canvas").performMouseInput { release() }
        rule.runOnIdle { assertEquals(before, controller.state.value.elements) }
    }
    @Test fun mobileSelectionMovesGroupsAndPinchCancelsMovement() {
        val controller = localBoard { "unused" }
        for ((id,x) in listOf("one" to 100.0, "two" to 240.0)) controller.put(BoardElement(id,"rectangle","#293b36",3.0,listOf(Point(x,100.0),Point(x+40,140.0))))
        rule.setContent { Box(Modifier.requiredSize(540.dp,720.dp)) { MobileBoardApp(controller, appearanceStore = lightAppearance()) } }
        mobileTool("select")
        rule.onNodeWithTag("mobile-canvas").performTouchInput { down(Offset(80f,80f)); moveTo(Offset(300f,160f)); up() }
        rule.onNodeWithTag("mobile-canvas").performTouchInput { down(Offset(120f,120f)); moveTo(Offset(140f,150f)); up() }
        rule.runOnIdle { assertEquals(listOf(120.0,260.0), controller.state.value.elements.map { it.points.first().x }) }
        val before = controller.state.value.elements
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(0,Offset(140f,150f)); moveBy(0,Offset(10f,10f))
            down(1,Offset(250f,250f)); moveBy(1,Offset(20f,20f)); up(1); up(0)
        }
        rule.runOnIdle { assertEquals(before, controller.state.value.elements) }
    }
    @Test fun mobileArrowEndpointsAttachAndDetachWithoutCreatingDuplicates() {
        val controller = localBoard { "arrow" }
        controller.put(BoardElement("box","rectangle","#123456",3.0,listOf(Point(100.0,100.0),Point(200.0,200.0))))
        rule.setContent { Box(Modifier.requiredSize(1024.dp,768.dp)) { MobileBoardApp(controller, appearanceStore = lightAppearance()) } }
        mobileTool("arrow")
        rule.onNodeWithTag("mobile-canvas").performTouchInput { down(Offset(200f,150f)); moveTo(Offset(400f,150f)); up() }
        rule.runOnIdle { assertEquals("box",controller.state.value.elements.first { it.id=="arrow" }.startAttachment?.id) }
        rule.onNodeWithTag("mobile-canvas").performTouchInput { down(Offset(200f,150f)); moveTo(Offset(300f,300f)); up() }
        rule.runOnIdle { assertEquals(2,controller.state.value.elements.size); assertNull(controller.state.value.elements.first { it.id=="arrow" }.startAttachment) }
        rule.onNodeWithTag("mobile-undo").performClick()
        rule.runOnIdle { assertEquals("box",controller.state.value.elements.first { it.id=="arrow" }.startAttachment?.id) }
    }

    @Test fun mobileImagesPaintPixelsAndEraseThroughTheirInterior() {
        val controller = localBoard { "unused" }
        val bytes = File(System.getProperty("meshboard.fixtures"),"image.png").readBytes()
        controller.put(imageElement("image",bytes,Point(200.0,200.0)))
        rule.setContent { Box(Modifier.requiredSize(1024.dp,768.dp)) { MobileBoardApp(controller, appearanceStore = lightAppearance()) } }
        rule.onNodeWithTag("mobile-more").performClick()
        rule.onNodeWithTag("insert-image").assertIsDisplayed()
        rule.onNodeWithText("Done").performClick()
        val image = rule.onNodeWithTag("mobile-canvas").captureToImage().toAwtImage()
        val scale = image.width / 1024.0
        val pixel = java.awt.Color(image.getRGB((200*scale).toInt(),(200*scale).toInt()))
        assertTrue(pixel.red > 180 && pixel.green < 80, "Embedded image must paint its pixels")
        mobileTool("eraser")
        rule.onNodeWithTag("mobile-canvas").performTouchInput { click(Offset(200f,200f)) }
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
        rule.onNodeWithTag("mobile-undo").performClick()
        rule.runOnIdle { assertEquals(1,controller.state.value.elements.size) }
    }

    @Test fun mobileContactPressureSurvivesInputCommitAndRelease() {
        val controller = localBoard { "finger-pressure" }
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) {
            MobileBoardApp(controller, appearanceStore = lightAppearance(), contactPressure = { _, change ->
                if (!change.pressed) 0f else if (change.position.x < 200f) .25f else .75f
            })
        } }
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(100f, 100f)); moveTo(Offset(150f, 100f)); moveTo(Offset(250f, 100f)); up()
        }
        rule.runOnIdle {
            val points = controller.state.value.elements.single().points
            assertEquals(.25, points.first().pressure)
            assertEquals(.75, points.last().pressure)
            assertTrue(points.all { it.pressure == .25 || it.pressure == .75 })
        }
    }

    @Test fun mobilePressureStrokePaintsDifferentWidths() {
        val controller = localBoard { "pressure" }
        controller.put(BoardElement("pressure", "pen", "#293b36", 8.0, listOf(
            Point(100.0,100.0,0.0), Point(200.0,100.0,0.0), Point(300.0,100.0,1.0), Point(400.0,100.0,1.0))))
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MobileBoardApp(controller, appearanceStore = lightAppearance()) } }
        val image = rule.onNodeWithTag("mobile-canvas").captureToImage().toAwtImage()
        val scale = image.width / 1024.0
        fun pixel(x: Int, y: Int) = java.awt.Color(image.getRGB((x * scale).toInt(), (y * scale).toInt()))
        assertTrue(pixel(150, 103).red > 200, "Low pressure must remain narrow")
        assertTrue(pixel(350, 103).red < 150, "High pressure must paint a wider stroke")
    }
    @Test fun mobileArrowsDrawAndEraseWithTouch() {
        val controller = localBoard { "mobile-arrow" }
        rule.setContent { Box(Modifier.requiredSize(540.dp, 720.dp)) { MobileBoardApp(controller, appearanceStore = lightAppearance()) } }
        mobileTool("arrow")
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(100f, 100f)); moveTo(Offset(250f, 100f)); up()
        }
        rule.runOnIdle { assertEquals("arrow", controller.state.value.elements.single().type) }
        val image = rule.onNodeWithTag("mobile-canvas").captureToImage().toAwtImage()
        val scale = image.width / 540.0
        val wing = java.awt.Color(image.getRGB((238 * scale).toInt(), (106 * scale).toInt()))
        assertTrue(wing.red < 150 && wing.green < 150, "The mobile canvas must render the arrowhead, not just the shaft")
        mobileTool("eraser")
        rule.onNodeWithTag("mobile-canvas").performTouchInput { click(Offset(250f, 100f)) }
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
    }
    @Test fun mobileAppearanceIsAvailableInOverflow() {
        val controller = localBoard { "theme-stroke" }; val store = MemoryAppearanceStore()
        rule.setContent { Box(Modifier.requiredSize(1024.dp, 768.dp)) { MobileBoardApp(controller, appearanceStore = store) } }
        rule.onNodeWithTag("mobile-more").performClick()
        rule.onNodeWithText("Settings").performScrollTo().performClick()
        rule.onNodeWithText("Dark").performClick()
        rule.onNodeWithText("Dark").assertIsSelected()
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithTag("mobile-canvas").performTouchInput {
            down(Offset(200f, 200f)); moveTo(Offset(300f, 280f)); up()
        }
        rule.runOnIdle { assertEquals("#293b36", controller.state.value.elements.single().color); assertEquals(Appearance.Dark, store.load()) }
        val image = rule.onNodeWithTag("mobile-canvas").captureToImage().toAwtImage()
        val scale = image.width / 1024.0
        fun brightness(x: Int, y: Int) = java.awt.Color(image.getRGB((x * scale).toInt(), (y * scale).toInt())).let { (it.red + it.green + it.blue) / 3 }
        assertTrue(brightness(600, 500) < 40, "Dark mode darkens the tablet canvas")
        assertTrue(brightness(250, 240) > 150, "Dark mode lightens dark ink for display")
        val file = File("build/test-artifacts/mobile-dark.png"); file.parentFile.mkdirs(); ImageIO.write(rule.onRoot().captureToImage().toAwtImage(), "png", file)
    }

    @Test fun nativeTextAndNotesCanBeEditedAndErased() {
        val controller = LocalController(); render(controller, height = 650)
        rule.onNodeWithTag("tool-text").performClick()
        rule.onNodeWithTag("drawing-canvas").performMouseInput { click(Offset(350f, 250f)) }
        rule.onNodeWithTag("text-editor").performTextInput("Hello <team>\n世界 👋")
        rule.onNodeWithText("Save text").performClick()
        rule.runOnIdle { assertEquals("Hello <team>\n世界 👋", controller.state.value.elements.single().text) }
        rule.onNodeWithTag("drawing-canvas").performMouseInput { click(Offset(380f, 280f)) }
        rule.onNodeWithTag("text-editor").performTextReplacement("Edited box")
        rule.onNodeWithText("Save text").performClick()
        rule.runOnIdle { assertEquals("Edited box", controller.state.value.elements.single().text) }
        rule.onNodeWithTag("tool-sticky").performClick()
        rule.onNodeWithTag("drawing-canvas").performMouseInput { click(Offset(680f, 250f)) }
        rule.onNodeWithTag("text-editor").performTextInput("A sticky note")
        rule.onNodeWithText("Save text").performClick()
        val file = File("build/test-artifacts/desktop-text.png"); file.parentFile.mkdirs()
        ImageIO.write(rule.onRoot().captureToImage().toAwtImage(), "png", file)
        rule.runOnIdle { assertEquals(2, controller.state.value.elements.size) }
        rule.onNodeWithTag("tool-eraser").performClick()
        rule.onNodeWithTag("drawing-canvas").performMouseInput { click(Offset(700f, 280f)) }
        rule.runOnIdle { assertEquals(1, controller.state.value.elements.size) }
    }

    @Test fun deletingAnOpenTextObjectDisablesSave() {
        val controller = LocalController()
        controller.put(textElement("remote-text", "text", Point(350.0, 250.0), "#293b36", "Delete while editing"))
        render(controller)
        rule.onNodeWithTag("tool-text").performClick()
        rule.onNodeWithTag("drawing-canvas").performMouseInput { click(Offset(380f, 280f)) }
        rule.onNodeWithTag("text-editor").assertTextContains("Delete while editing")
        rule.runOnIdle { controller.remove(listOf("remote-text")) }
        rule.onNodeWithText("Save text").assertIsNotEnabled()
        rule.onNodeWithText("Cancel").performClick()
        rule.runOnIdle { assertTrue(controller.state.value.elements.isEmpty()) }
    }

}
