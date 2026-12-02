package meshboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield
import kotlin.math.ceil

internal expect fun encodePdfJpeg(bitmap: ImageBitmap): ByteArray

/** Render the committed board with the exporting participant's captured appearance. */
suspend fun exportPdf(source: List<BoardElement>, dark: Boolean, textMeasurer: TextMeasurer): ByteArray {
    currentCoroutineContext().ensureActive()
    val layout = pdfLayout(source)
    val images = layout.elements.mapNotNull { it.image }.distinct().associateWith { data ->
        currentCoroutineContext().ensureActive()
        decodeBoardImage(imageBytes(data))
    }
    val paper = DisplayColors.canvas(dark).paper
    val pdf = PdfDocument(paper)
    val width = ceil((PdfPage.WIDTH - 2 * PdfPage.MARGIN) * PdfPage.PIXELS_PER_POINT).toInt()
    val height = ceil((PdfPage.HEIGHT - 2 * PdfPage.MARGIN) * PdfPage.PIXELS_PER_POINT).toInt()
    val bitmap = ImageBitmap(width, height)
    val canvas = Canvas(bitmap)
    val scope = CanvasDrawScope()
    for (tile in layout.tiles) {
        currentCoroutineContext().ensureActive()
        scope.draw(Density(1f), LayoutDirection.Ltr, canvas, Size(width.toFloat(), height.toFloat())) {
            drawRect(displayPaint(paper, false))
            scale((PdfPage.SCALE * PdfPage.PIXELS_PER_POINT).toFloat(), pivot = Offset.Zero) {
                translate(-tile.x.toFloat(), -tile.y.toFloat()) {
                    layout.elements.forEach { drawBoardElement(it, textMeasurer, images, dark = dark) }
                }
            }
        }
        pdf.addPage(encodePdfJpeg(bitmap), width, height)
        yield() // Let Cancel run between bounded tiles.
    }
    currentCoroutineContext().ensureActive()
    return pdf.finish()
}
