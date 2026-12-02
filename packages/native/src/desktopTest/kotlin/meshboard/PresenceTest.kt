package meshboard

import java.io.File
import kotlinx.serialization.json.*
import kotlin.test.*

class PresenceTest {
    private fun update(clock: Long, state: JsonElement) = YWire.Writer().uint(1).uint(42).uint(clock).string(state.toString()).finish()
    private fun state(value: JsonElement) = buildJsonObject { put("meshboard", value) }
    @Test fun sharedNamesAndCursorBounds() {
        val fixtures = Json.parseToJsonElement(File(System.getProperty("meshboard.fixtures"), "presence.json").readText()).jsonObject
        fixtures.getValue("valid").jsonArray.forEach { value -> assertNotNull(presence(value.jsonObject)) }
        assertFails { presence(buildJsonObject { put("peerId", "peer"); put("name", "\ud800") }) }
        fixtures.getValue("invalid").jsonArray.forEach { value -> assertFails(value.toString()) { presence(value.jsonObject) } }
    }
    @Test fun nativePresenceClocksRemovalExpiryAndAtomicRejection() {
        var now = 0L
        val awareness = YAwareness { now }
        val valid = Json.parseToJsonElement("""{"peerId":"peer-a","name":"Neon 🌈","cursor":{"x":5,"y":6}}""")
        awareness.receive(update(1, state(valid)))
        assertEquals(listOf(PeerPresence("peer-a", "Neon 🌈", Point(5.0, 6.0))), awareness.participants())
        val invalid = Json.parseToJsonElement("""{"peerId":"peer-a","cursor":{"x":1e8,"y":0}}""")
        assertFails { awareness.receive(update(2, state(invalid))) }
        assertEquals("Neon 🌈", awareness.participants().single().name)
        awareness.receive(update(0, JsonNull)); assertEquals(1, awareness.participants().size)
        awareness.expire("peer-a"); assertTrue(awareness.participants().isEmpty())
        awareness.receive(update(2, state(valid))); now = 30_001
        awareness.expire(); assertTrue(awareness.participants().isEmpty())
    }
    @Test fun rateLimitsDuplicateTrafficAndResetsBudget() {
        var now = 0L
        val awareness = YAwareness { now }
        val bytes = update(1, state(Json.parseToJsonElement("""{"peerId":"peer-a"}""")))
        repeat(240) { awareness.receive(bytes) }
        assertFails { awareness.receive(bytes) }
        awareness.receive(bytes, "another-peer") // Other authenticated connections have their own budget.
        now = 1000; awareness.receive(bytes)
    }
    @Test fun nativeSendsCompatibleNameAndCursorWithoutDocumentData() {
        val native = YAwareness(); val remote = YAwareness()
        val frame = YWire.Reader(native.local("native", null, "Native guest", Point(2.0, 3.0)))
        assertEquals(1L, frame.uint()); remote.receive(frame.bytes()); frame.end()
        assertEquals(listOf(PeerPresence("native", "Native guest", Point(2.0, 3.0))), remote.participants())
    }
    @Test fun localPresenceIsBoundedTransientAndResetSeparatelyFromDocumentHistory() {
        val local = LocalPresence()
        assertTrue(local.rename("  Native 🌿  "))
        assertEquals("Native 🌿", local.name)
        assertFalse(local.rename("\ud800")); assertFalse(local.rename("x".repeat(33)))
        assertTrue(local.move(Point(20.0, 30.0)))
        assertFalse(local.move(Point(20.0, 30.0)))
        local.move(Point(Double.NaN, 0.0)); assertNull(local.cursor)
        local.move(Point(1.0, 2.0)); local.clear(); assertNull(local.cursor)
        assertEquals("Native 🌿", local.name) // Same-room reconnect keeps the session label.
        local.reset(); assertEquals("Guest", local.name); assertNull(local.cursor)
        assertEquals("#007a8a", presenceColor(""))
        assertNotEquals(presenceColor("a"), presenceColor("b"))
    }
}
