package meshboard

import kotlin.test.*

class PdfLayoutTest {
    private fun pen(points: List<Point>) = BoardElement("pen", "pen", "#293b36", 6.0, points)
    @Test fun tilesKeepPressureCapsAndNegativeCoordinatesAtReadableScale() {
        val stroke = pen(listOf(Point(-30.0, -20.0, 0.0), Point(200.0, 100.0, 1.0)))
        val layout = pdfLayout(listOf(stroke))
        assertEquals(listOf(stroke), layout.elements)
        assertEquals(listOf(PdfTile(-34.0, -24.0)), layout.tiles)
        val tiles = pdfLayout(listOf(pen(listOf(Point(0.0, 0.0), Point(PdfPage.TILE_WIDTH * 1.5, PdfPage.TILE_HEIGHT * 1.5))))).tiles
        assertEquals(listOf(PdfTile(-4.0, -4.0), PdfTile(PdfPage.TILE_WIDTH - 4, -4.0), PdfTile(-4.0, PdfPage.TILE_HEIGHT - 4), PdfTile(PdfPage.TILE_WIDTH - 4, PdfPage.TILE_HEIGHT - 4)), tiles)
        assertEquals(listOf(PdfTile(0.0, 0.0)), pdfLayout(emptyList()).tiles)
        assertFailsWith<IllegalArgumentException> { pdfLayout(listOf(pen(listOf(Point(0.0, 0.0), Point(PdfPage.TILE_WIDTH * 32, 0.0))))) }
    }
    @Test fun exportResolvesConnectorsAndNeverAcceptsExternalImageData() {
        val target = BoardElement("target", "rectangle", "#293b36", 2.0, listOf(Point(100.0, 100.0), Point(300.0, 300.0)))
        val arrow = BoardElement("arrow", "arrow", "#293b36", 2.0, listOf(Point(0.0, 0.0), Point(400.0, 200.0)), startAttachment = Attachment("target", 1.0, .5))
        assertEquals(Point(300.0, 200.0), pdfLayout(listOf(target, arrow)).elements[1].points.first())
        assertTrue(pdfLayout(listOf(arrow)).elements.isEmpty())
        assertFails { pdfLayout(listOf(BoardElement("image", "image", "#293b36", 1.0, listOf(Point(0.0, 0.0), Point(40.0, 30.0)), image = "https://example.invalid/private.png"))) }
        assertFails { pdfLayout(listOf(target, target)) }
    }
    @Test fun portableFilenameDoesNotExposePathsOrReservedDeviceNames() {
        assertEquals("Neon-Kernel-Riot.pdf", PdfPage.filename("../../Neon: Kernel/Riot"))
        assertEquals("Meshboard-CON.pdf", PdfPage.filename("CON"))
        assertEquals("Meshboard.pdf", PdfPage.filename("🌈"))
    }
}
