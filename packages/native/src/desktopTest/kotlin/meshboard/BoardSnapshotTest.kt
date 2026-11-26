package meshboard

import java.io.File
import kotlinx.serialization.json.*
import kotlin.test.*

class BoardSnapshotTest {
    private fun fixtures() = Json.parseToJsonElement(File(System.getProperty("meshboard.fixtures"), "snapshots.json").readText()).jsonObject

    @Test fun sharedInterchangeAndMalformedFixtures() {
        fixtures().getValue("valid").jsonArray.forEach { fixture ->
            val snapshot = BoardSnapshots.decode(fixture.toString().encodeToByteArray())
            assertEquals(snapshot, BoardSnapshots.decode(BoardSnapshots.encode(snapshot)))
            // JSON number spellings (1 / 1.0) may differ; compare decoded values.
            assertEquals(fixture.jsonObject.text("name"), snapshot.name)
            assertEquals(fixture.jsonObject.getValue("elements").jsonArray.map(Wire::element), snapshot.elements)
        }
        fixtures().getValue("invalid").jsonArray.forEach { fixture ->
            assertFails(fixture.toString()) { BoardSnapshots.decode(fixture.toString().encodeToByteArray()) }
        }
    }

    @Test fun allTypesPressureUnicodeAndDanglingAttachmentsSurvive() {
        val snapshot = BoardSnapshots.decode(fixtures().getValue("valid").jsonArray.first().toString().encodeToByteArray())
        assertEquals(setOf("pen", "rectangle", "ellipse", "line", "arrow", "text", "sticky", "image"), snapshot.elements.map { it.type }.toSet())
        assertTrue(snapshot.elements.any { e -> e.points.any { it.pressure != null } })
        val arrow = snapshot.elements.first { it.type == "arrow" }.copy(startAttachment = Attachment("deleted-target", 0.5, 0.5))
        val withAttachment = BoardSnapshot("Neon 🌈", listOf(arrow))
        assertEquals(withAttachment, BoardSnapshots.decode(BoardSnapshots.encode(withAttachment)))
    }

    @Test fun boundedFilesAndSafeFilenames() {
        for (bytes in listOf(byteArrayOf(), byteArrayOf(255.toByte()), "{".encodeToByteArray(), ByteArray(BoardSnapshots.MAX_BYTES + 1)))
            assertFails { BoardSnapshots.decode(bytes) }
        assertEquals("Neon-Kernel-Riot.meshboard", BoardSnapshots.filename("../../Neon: Kernel/Riot"))
        assertEquals("Meshboard.meshboard", BoardSnapshots.filename("🌈"))
        assertEquals("Meshboard-CON.meshboard", BoardSnapshots.filename("CON"))
    }
}
