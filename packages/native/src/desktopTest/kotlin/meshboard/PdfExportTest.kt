package meshboard

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.io.File
import kotlinx.coroutines.*
import org.junit.Rule
import org.junit.Test
import kotlin.test.*

class PdfExportTest {
    @get:Rule val rule = createComposeRule()
    private val pen = BoardElement("pressure", "pen", "#293b36", 12.0, listOf(Point(-25.0, -10.0, .1), Point(180.0, 30.0, 1.0)))
    @Test fun rendersEveryElementAndThemeToBoundedTwoPageFilesWithoutChangingContent() {
        lateinit var measurer: TextMeasurer
        rule.setContent { val value = rememberTextMeasurer(); SideEffect { measurer = value } }
        val fixture = File(System.getProperty("meshboard.fixtures"), "image.png").readBytes()
        val rectangle = BoardElement("rectangle", "rectangle", "#4878c8", 3.0, listOf(Point(650.0, 140.0), Point(850.0, 280.0)))
        val elements = listOf(
            pen,
            BoardElement("text", "text", "#293b36", 2.0, listOf(Point(50.0, 70.0), Point(550.0, 184.0)), text = "Meshboard PDF\nHello 世界 👋"),
            BoardElement("note", "sticky", "#293b36", 2.0, listOf(Point(50.0, 260.0), Point(500.0, 374.0)), text = "Plan → sketch → share\nPrivate and local"),
            rectangle,
            BoardElement("ellipse", "ellipse", "#9563be", 3.0, listOf(Point(650.0, 380.0), Point(850.0, 500.0))),
            BoardElement("arrow", "arrow", "#293b36", 3.0, listOf(Point(0.0, 0.0), Point(750.0, 380.0)), startAttachment = Attachment("rectangle", .5, 1.0)),
            BoardElement("line", "line", "#387c59", 3.0, listOf(Point(100.0, 550.0), Point(850.0, 550.0))),
            imageElement("image", fixture, Point(970.0, 600.0)),
            BoardElement("second", "text", "#293b36", 2.0, listOf(Point(1300.0, 70.0), Point(1650.0, 160.0)), text = "Second page\nNothing is cropped"),
        )
        assertEquals(2, pdfLayout(elements).tiles.size)
        val before = elements.toString()
        for (dark in listOf(false, true)) {
            val bytes = rule.runOnIdle { runBlocking { exportPdf(elements, dark, measurer) } }
            assertTrue(bytes.size < PdfPage.MAX_BYTES)
            assertTrue(bytes.decodeToString().startsWith("%PDF-1.4"))
            assertTrue(bytes.decodeToString().contains("/Count 2"))
            val folder = File("build/pdf").apply { mkdirs() }
            File(folder, if (dark) "native-dark.pdf" else "native-light.pdf").writeBytes(bytes)
        }
        assertEquals(before, elements.toString())
    }
    @Test fun pdfOffsetsPointAtTheirObjectsAndRenderedPaperMatchesCapturedTheme() {
        val bitmap = ImageBitmap(20, 20)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(20f, 20f)) { drawRect(Color.Red) }
        val jpeg = encodePdfJpeg(bitmap)
        val bytes = PdfDocument(DisplayColors.dark.paper).apply { addPage(jpeg, 20, 20) }.finish()
        val text = bytes.toString(Charsets.ISO_8859_1)
        val xref = text.substringAfter("xref\n0 7\n").lineSequence().drop(1).take(6).toList()
        for ((index, line) in xref.withIndex()) {
            val at = line.take(10).toInt()
            assertTrue(text.substring(at).startsWith("${index + 1} 0 obj"))
        }
        assertTrue(text.contains("/ColorSpace /DeviceRGB"))
        assertFalse(text.contains("/Title"))
        assertTrue(text.contains("0.08627450980392157 0.10588235294117647 0.09019607843137255 rg"))
    }
    @Test fun cancelledRenderingNeverCallsSaverAndWriteFailureLeavesActionRetryable() {
        var saved = 0
        var cancelled = false
        var fail = false
        val elements = listOf(pen)
        rule.setContent {
            MaterialTheme {
                PdfExportButton("Neon Kernel Riot", elements, true, {},
                    saveFile = { _, filename -> assertEquals("Neon-Kernel-Riot.pdf", filename); saved++; error("Disk full") },
                    render = { content, dark, _ ->
                        assertEquals(elements, content); assertTrue(dark)
                        if (fail) byteArrayOf(1) else try { awaitCancellation() } finally { cancelled = true }
                    })
            }
        }
        rule.onNodeWithTag("export-pdf").performClick()
        rule.onNodeWithTag("save-pdf").performClick()
        rule.onNodeWithTag("cancel-pdf").performClick()
        rule.runOnIdle { assertTrue(cancelled); assertEquals(0, saved); fail = true }
        rule.onNodeWithTag("export-pdf").performClick()
        rule.onNodeWithTag("save-pdf").performClick()
        rule.onNodeWithText("Disk full").assertExists()
        rule.onNodeWithTag("save-pdf").assertIsEnabled()
        rule.runOnIdle { assertEquals(1, saved); assertEquals(listOf(pen), elements) }
        rule.onNodeWithTag("cancel-pdf").performClick()
    }
}
