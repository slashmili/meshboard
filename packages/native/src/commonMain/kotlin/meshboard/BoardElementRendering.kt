package meshboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.TextMeasurer
import kotlin.math.*

/** Shared on-screen and export rendering; transient overlays are separate. */
fun DrawScope.drawBoardElement(element: BoardElement, textMeasurer: TextMeasurer, images: Map<String, ImageBitmap?>, alpha: Float = 1f, dark: Boolean = false) {
    if (element.image != null) { drawImageElement(element, images, alpha); return }
    if (element.text != null) { drawTextElement(element, textMeasurer, alpha, dark); return }
    val color = displayPaint(element.color, dark).copy(alpha = alpha)
    if (element.type == "pen" && element.points.any { it.pressure != null }) { drawPressurePen(element, color); return }
    val a = element.points.first(); val b = element.points.last()
    if (element.points.size == 1) { drawCircle(color, element.width.toFloat() / 2, Offset(a.x.toFloat(), a.y.toFloat())); return }
    val style = Stroke(element.width.toFloat(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    if (element.type == "rectangle" || element.type == "ellipse") {
        val top = Offset(min(a.x, b.x).toFloat(), min(a.y, b.y).toFloat())
        val size = Size(abs(b.x - a.x).toFloat(), abs(b.y - a.y).toFloat())
        if (element.type == "rectangle") drawRect(color, top, size, style = style) else drawOval(color, top, size, style = style)
    } else {
        val path = Path().apply { moveTo(a.x.toFloat(), a.y.toFloat()); outline(element).drop(1).forEach { lineTo(it.x.toFloat(), it.y.toFloat()) } }
        drawPath(path, color, style = style)
    }
}
