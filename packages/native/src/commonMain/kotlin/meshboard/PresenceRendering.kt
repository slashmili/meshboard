package meshboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.sp

/** Drawn separately from elements so exports and history never contain presence. */
internal fun DrawScope.drawPeerCursors(peers: List<PeerPresence>, text: TextMeasurer, zoom: Double, dark: Boolean) {
    peers.forEach { peer ->
        val cursor = peer.cursor ?: return@forEach
        val color = displayPaint(presenceColor(peer.peerId), dark)
        val paper = hexColor(DisplayColors.canvas(dark).paper)
        val label = text.measure(peer.name, TextStyle(fontSize = 12.sp), maxLines = 1)
        withTransform({
            translate(cursor.x.toFloat(), cursor.y.toFloat())
            scale((1 / zoom).toFloat(), (1 / zoom).toFloat(), Offset.Zero)
        }) {
            val arrow = Path().apply { moveTo(0f, 0f); lineTo(0f, 17f); lineTo(5f, 12f); lineTo(10f, 22f); lineTo(14f, 20f); lineTo(9f, 10f); lineTo(17f, 10f); close() }
            drawPath(arrow, color)
            drawPath(arrow, paper, style = Stroke(1.5f))
            val top = Offset(18f, 16f)
            drawRoundRect(paper, top, Size(label.size.width + 10f, label.size.height + 6f), androidx.compose.ui.geometry.CornerRadius(4f))
            drawRoundRect(color, top, Size(label.size.width + 10f, label.size.height + 6f), androidx.compose.ui.geometry.CornerRadius(4f), style = Stroke(1f))
            drawText(label, color, topLeft = top + Offset(5f, 3f))
        }
    }
}
