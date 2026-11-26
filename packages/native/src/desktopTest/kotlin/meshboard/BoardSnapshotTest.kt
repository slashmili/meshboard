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
        fixtures().getValue("invalidJson").jsonArray.forEach { fixture ->
            val json = fixture.jsonPrimitive.content
            assertFails { BoardSnapshots.decode(json.encodeToByteArray()) }
            val name = Json.parseToJsonElement(json).jsonObject.text("name")
            assertFails { BoardSnapshots.encode(BoardSnapshot(name, emptyList())) }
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

    @Test fun rejectsDeepNestingBeforeRecursiveParserWithoutChangingPreviousContent() {
        val previous = BoardSnapshots.decode(fixtures().getValue("valid").jsonArray.first().toString().encodeToByteArray())
        val before = BoardSnapshots.encode(previous)
        for (depth in listOf(BoardSnapshots.MAX_DEPTH + 1, BoardSnapshots.MAX_BYTES / 2 - 1)) {
            val hostile = ("[".repeat(depth) + "0" + "]".repeat(depth)).encodeToByteArray()
            assertTrue(hostile.size <= BoardSnapshots.MAX_BYTES)
            val failure = assertFailsWith<IllegalArgumentException> { BoardSnapshots.decode(hostile) }
            assertEquals("Snapshot nesting exceeds 16 containers.", failure.message)
        }
        assertContentEquals(before, BoardSnapshots.encode(previous))
    }

    @Test fun quotedPunctuationDoesNotContributeToNesting() {
        val snapshot = BoardSnapshots.decode(fixtures().getValue("valid").jsonArray.first().toString().encodeToByteArray())
        val text = snapshot.elements.first { it.type == "text" }.copy(text = "[{".repeat(50) + "\\\"" + "]}".repeat(50))
        val punctuation = snapshot.copy(elements = listOf(text))
        assertEquals(punctuation, BoardSnapshots.decode(BoardSnapshots.encode(punctuation)))
    }
}
