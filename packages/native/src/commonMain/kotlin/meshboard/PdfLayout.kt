package meshboard

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

object PdfPage {
    const val WIDTH = 841.89
    const val HEIGHT = 595.28
    const val MARGIN = 24.0
    const val SCALE = 0.75
    const val PIXELS_PER_POINT = 3.0
    const val TILE_WIDTH = (WIDTH - 2 * MARGIN) / SCALE
    const val TILE_HEIGHT = (HEIGHT - 2 * MARGIN) / SCALE
    const val MAX_PAGES = 32
    const val MAX_BYTES = 32 * 1024 * 1024
    fun filename(name: String) = BoardSnapshots.filename(name).removeSuffix(".meshboard") + ".pdf"
}

data class PdfTile(val x: Double, val y: Double)
data class PdfLayout(val elements: List<BoardElement>, val tiles: List<PdfTile>)

/** One validated committed snapshot. Never accepts a session/controller or presence. */
fun pdfLayout(source: List<BoardElement>): PdfLayout {
    require(source.size <= Wire.MAX_ELEMENTS) { "This board exceeds the object limit." }
    val snapshot = source.map { Wire.element(Wire.elementJson(it)) }
    require(snapshot.map { it.id }.toSet().size == snapshot.size) { "Duplicate element IDs." }
    require(snapshot.count { it.image != null } <= 8) { "This board exceeds the image limit." }
    val elements = snapshot.mapNotNull { resolveConnector(it, snapshot) }
    var left = Double.POSITIVE_INFINITY; var top = Double.POSITIVE_INFINITY
    var right = Double.NEGATIVE_INFINITY; var bottom = Double.NEGATIVE_INFINITY
    elements.forEach { element ->
        val padding = element.width / 2 + 1
        outline(element).forEach { point ->
            left = min(left, point.x - padding); top = min(top, point.y - padding)
            right = max(right, point.x + padding); bottom = max(bottom, point.y + padding)
        }
    }
    if (elements.isEmpty()) { left = 0.0; top = 0.0; right = 0.0; bottom = 0.0 }
    val columns = max(1.0, ceil((right - left) / PdfPage.TILE_WIDTH))
    val rows = max(1.0, ceil((bottom - top) / PdfPage.TILE_HEIGHT))
    require((columns * rows).isFinite() && columns * rows <= PdfPage.MAX_PAGES) {
        "This board needs more than ${PdfPage.MAX_PAGES} PDF pages. Move distant objects closer together and try again."
    }
    return PdfLayout(elements, List((columns * rows).toInt()) { index ->
        PdfTile(left + index % columns.toInt() * PdfPage.TILE_WIDTH, top + index / columns.toInt() * PdfPage.TILE_HEIGHT)
    })
}
