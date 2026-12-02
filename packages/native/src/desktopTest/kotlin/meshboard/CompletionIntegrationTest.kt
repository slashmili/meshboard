package meshboard

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import meshboard.crdt.JvmCrdtBoard
import org.junit.Test
import kotlin.test.*

/** Exercises the feature boundaries that are absent from each isolated task branch. */
class CompletionIntegrationTest {
    @Test fun importingNeverTransfersRecoveryOrPresenceIntoTheNewSnapshot() = runBlocking {
        val storage = MemoryRecoveryStorage()
        val controller = DesktopController(crdtFactory = { JvmCrdtBoard() }, recoveryStorage = storage)
        val old = BoardElement("old-ink", "pen", "#123456", 2.0, listOf(Point(1.0, 2.0)))
        val imported = old.copy(id = "imported-ink")
        suspend fun awaitState(predicate: (BoardState) -> Boolean) = withTimeout(15_000) { controller.state.first(predicate) }
        try {
            controller.put(old)
            awaitState { it.elements.any { element -> element.id == old.id } }
            controller.setDisplayName("Local artist")
            controller.rememberBoard("http://127.0.0.1:9")
            val remembered = awaitState { it.recovery.enabled && it.recovery.entries.size == 1 && it.localName == "Local artist" }
            val invite = remembered.invite
            val saved = remembered.recovery.entries.single()
            controller.retry()
            assertFalse(controller.importSnapshot(BoardSnapshot("Invalid", listOf(old, old)), "http://127.0.0.1:9"))
            assertEquals("Local artist", controller.state.value.localName)
            assertEquals(invite, controller.state.value.invite)
            assertTrue(controller.state.value.recovery.enabled)
            assertTrue(controller.importSnapshot(BoardSnapshot("Imported board", listOf(imported)), "http://127.0.0.1:9"))
            val opened = awaitState { it.boardName == "Imported board" }
            assertNotEquals(invite, opened.invite)
            assertFalse(opened.recovery.enabled)
            assertEquals("Guest", opened.localName)
            assertEquals(listOf(imported), opened.elements)
            assertFalse(opened.canUndo)
            assertTrue(opened.participants.isEmpty())
            controller.refreshSavedBoards()
            awaitState { it.recovery.entries.singleOrNull()?.id == saved.id }
            controller.setDisplayName("Imported artist")
            awaitState { it.localName == "Imported artist" }
            assertTrue(controller.resumeSavedBoard(saved.id))
            val restored = awaitState { it.invite == invite && it.recovery.enabled }
            assertEquals(listOf(old), restored.elements)
            assertEquals("Guest", restored.localName)
            controller.deleteSavedBoard(saved.id)
            val deleted = awaitState { !it.recovery.enabled && it.recovery.entries.isEmpty() }
            assertEquals(listOf(old), deleted.elements)
            assertEquals(invite, deleted.invite)
        } finally { controller.close() }
    }
}
