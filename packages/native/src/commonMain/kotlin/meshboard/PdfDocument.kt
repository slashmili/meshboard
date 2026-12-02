package meshboard

/** Minimal bounded PDF 1.4 container for opaque RGB JPEG pages; no platform PDF dependency. */
internal class PdfDocument(private val paper: String) {
    private val chunks = mutableListOf<ByteArray>()
    private var size = 0
    private val offsets = mutableMapOf<Int, Int>()
    private var pages = 0
    private var finished = false
    init {
        require(Regex("^#[0-9a-f]{6}$").matches(paper))
        text("%PDF-1.4\n%Meshboard\n")
    }
    private fun append(bytes: ByteArray) {
        require(bytes.size <= PdfPage.MAX_BYTES - size) { "PDF exceeds the 32 MiB output limit." }
        chunks.add(bytes); size += bytes.size
    }
    private fun text(value: String) = append(value.encodeToByteArray())
    private fun objectStart(id: Int) { offsets[id] = size; text("$id 0 obj\n") }
    private fun objectEnd() = text("\nendobj\n")
    fun addPage(jpeg: ByteArray, width: Int, height: Int) {
        check(!finished)
        require(pages < PdfPage.MAX_PAGES && width > 0 && height > 0)
        require(jpeg.size >= 4 && jpeg[0] == 0xff.toByte() && jpeg[1] == 0xd8.toByte()) { "Could not encode the PDF page." }
        val page = 4 + 3 * pages; val image = page + 1; val content = page + 2
        objectStart(page)
        text("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${PdfPage.WIDTH} ${PdfPage.HEIGHT}] /Resources << /XObject << /Im0 $image 0 R >> >> /Contents $content 0 R >>")
        objectEnd()
        objectStart(image)
        text("<< /Type /XObject /Subtype /Image /Width $width /Height $height /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpeg.size} >>\nstream\n")
        append(jpeg); text("\nendstream"); objectEnd()
        val rgb = listOf(1, 3, 5).joinToString(" ") { (paper.substring(it, it + 2).toInt(16) / 255.0).toString() }
        val commands = "$rgb rg 0 0 ${PdfPage.WIDTH} ${PdfPage.HEIGHT} re f\nq ${PdfPage.WIDTH - 2 * PdfPage.MARGIN} 0 0 ${PdfPage.HEIGHT - 2 * PdfPage.MARGIN} ${PdfPage.MARGIN} ${PdfPage.MARGIN} cm /Im0 Do Q\n"
        objectStart(content); text("<< /Length ${commands.encodeToByteArray().size} >>\nstream\n$commands" + "endstream"); objectEnd()
        pages++
    }
    fun finish(): ByteArray {
        check(!finished && pages > 0); finished = true
        objectStart(1); text("<< /Type /Catalog /Pages 2 0 R >>"); objectEnd()
        objectStart(2); text("<< /Type /Pages /Count $pages /Kids [${(0 until pages).joinToString(" ") { "${4 + 3 * it} 0 R" }}] >>"); objectEnd()
        objectStart(3); text("<< /Creator (Meshboard) /Producer (Meshboard) >>"); objectEnd()
        val start = size; val count = 4 + 3 * pages
        text("xref\n0 $count\n0000000000 65535 f \n")
        for (id in 1 until count) text("${offsets.getValue(id).toString().padStart(10, '0')} 00000 n \n")
        text("trailer\n<< /Size $count /Root 1 0 R /Info 3 0 R >>\nstartxref\n$start\n%%EOF\n")
        return ByteArray(size).also { result -> var at = 0; chunks.forEach { it.copyInto(result, at); at += it.size } }
    }
}
