package meshboard

import java.io.File
import kotlinx.serialization.json.*
import kotlin.test.*
import meshboard.crdt.JvmCrdtBoard

class BoardMetadataTest {
    @Test fun sharedMetadataAndGenerationFixtures() {
        val fixtures = Json.parseToJsonElement(File(System.getProperty("meshboard.fixtures"), "board-metadata.json").readText()).jsonObject
        fixtures.getValue("valid").jsonArray.forEach { boardMetadata(it) }
        fixtures.getValue("invalid").jsonArray.forEach { assertFailsWith<IllegalArgumentException> { boardMetadata(it) } }
        val words = Json.parseToJsonElement(File(System.getProperty("meshboard.fixtures"), "board-names.json").readText()).jsonObject
        assertEquals(words.getValue("adjectives").jsonArray.map { it.jsonPrimitive.content }, BoardNameWords.adjectives)
        assertEquals(words.getValue("techNouns").jsonArray.map { it.jsonPrimitive.content }, BoardNameWords.techNouns)
        assertEquals(words.getValue("collectives").jsonArray.map { it.jsonPrimitive.content }, BoardNameWords.collectives)
        repeat(100) { assertTrue(validBoardName(generateBoardName())) }
    }
    @Test fun nativeNamesSyncUndoAndConverge() {
        JvmCrdtBoard().use { a -> JvmCrdtBoard().use { b ->
            a.initializeName("Neon Kernel Riot"); assertFalse(a.history().first)
            b.apply(a.update()); assertEquals(a.metadata(), b.metadata())
            a.rename("  Local name  "); a.undo(); assertEquals("Neon Kernel Riot", a.metadata().name)
            a.redo(); assertEquals("Local name", a.metadata().name)
            b.apply(a.update()); a.rename("Concurrent A"); b.rename("Concurrent B")
            a.apply(b.update()); b.apply(a.update()); assertEquals(a.metadata(), b.metadata())
            assertFailsWith<IllegalArgumentException> { a.rename("\n") }
        } }
    }
}
