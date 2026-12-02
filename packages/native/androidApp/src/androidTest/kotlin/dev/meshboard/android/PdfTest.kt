package dev.meshboard.android

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Rule
import org.junit.Test
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class PdfTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>(effectContext = StandardTestDispatcher())
    private fun draw() {
        rule.onNodeWithTag("mobile-canvas").performTouchInput { swipe(Offset(width * .25f, height * .3f), Offset(width * .65f, height * .6f), 250) }
        rule.waitUntil(5000) { rule.onNodeWithTag("mobile-canvas").fetchSemanticsNode().config[SemanticsProperties.StateDescription] == "1 objects" }
    }
    private fun scrollMenu(target: SemanticsNodeInteraction) {
        // Use the real scrolling panel because clipped Android semantics have zero bounds.
        repeat(5) {
            if (runCatching { target.assertIsDisplayed() }.isSuccess) return
            rule.onNodeWithTag("tablet-panel-content", useUnmergedTree = true).performTouchInput {
                down(Offset(center.x, height * .85f))
                moveTo(Offset(center.x, height * .05f), delayMillis = 500)
                advanceEventTime(200)
                up()
            }
            rule.mainClock.advanceTimeBy(1000)
        }
        target.assertIsDisplayed()
    }
    private fun openExport() {
        rule.onNodeWithTag("mobile-more").performClick()
        scrollMenu(rule.onNodeWithTag("export-pdf"))
        rule.onNodeWithTag("export-pdf").assertIsDisplayed().performClick()
        rule.onNodeWithText("Export board as PDF").assertExists()
    }
    private fun waitForCanvas() {
        rule.waitUntil(10000) { runCatching { rule.onNodeWithTag("mobile-canvas").fetchSemanticsNode().config[SemanticsProperties.StateDescription] == "1 objects" }.getOrDefault(false) }
    }
    @Test fun savesRealDarkPdfThroughSystemDocumentFlowWithoutChangingDrawing() {
        Intents.init()
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val uri = Uri.parse("content://dev.meshboard.android.debug.pdf/export.pdf")
        try {
            resolver.delete(uri, null, null)
            Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT)).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri)))
            // Exercise the real appearance control rather than changing the board's colors.
            rule.onNodeWithTag("mobile-more").performClick()
            scrollMenu(rule.onNodeWithText("Settings"))
            rule.onNodeWithText("Settings").assertIsDisplayed().performClick()
            rule.onNodeWithText("Dark", substring = false).performClick()
            rule.onNodeWithText("Done", substring = false).performClick()
            draw(); openExport()
            rule.onNodeWithTag("save-pdf").performClick()
            rule.waitUntil(15000) { runCatching { resolver.openInputStream(uri)?.use { it.readBytes().size > 100 } == true }.getOrDefault(false) }
            waitForCanvas()
            Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT))
            resolver.openFileDescriptor(uri, "r")!!.use { descriptor ->
                PdfRenderer(descriptor).use { pdf ->
                    assertEquals(1, pdf.pageCount)
                    pdf.openPage(0).use { page ->
                        val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        assertEquals(android.graphics.Color.rgb(22, 27, 23), bitmap.getPixel(0, 0))
                        bitmap.recycle()
                    }
                }
            }
        } finally { resolver.delete(uri, null, null); Intents.release() }
    }
    @Test fun cancelledSystemSaveLeavesDrawingAndExportRetryable() {
        Intents.init()
        try {
            Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT)).respondWith(Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null))
            draw(); openExport()
            rule.onNodeWithTag("save-pdf").performClick()
            Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT))
            waitForCanvas()
            openExport()
            rule.onNodeWithTag("cancel-pdf").performClick()
            waitForCanvas()
        } finally { Intents.release() }
    }
}
