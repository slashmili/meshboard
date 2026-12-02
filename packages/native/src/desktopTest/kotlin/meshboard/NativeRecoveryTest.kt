package meshboard

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import meshboard.crdt.CachedCrdtBoard
import meshboard.crdt.CrdtBoard
import meshboard.crdt.JvmCrdtBoard
import org.junit.Test

class NativeRecoveryTest {
    private val id = "12345678-1234-4234-8234-123456789abc"
    private val invite = "http://127.0.0.1:9/#crdt=$id&key=${SecureWire.key(ByteArray(32) { 7 })}"
    private fun board() = CachedCrdtBoard(JvmCrdtBoard())
    private fun session(storage: RecoveryStorage) = NativeRecoverySession(storage, ::JvmCrdtBoard, DesktopController::parseInvite) { 123L }
    private fun element(id: String) = BoardElement(id, "pen", "#123456", 2.0, listOf(Point(1.0, 2.0)))

    @Test fun defaultOffAndFullHistoryResume() {
        val storage = MemoryRecoveryStorage(); val recovery = session(storage); val board = board()
        try {
            board.initializeName("Neon Recovery Studio"); board.put(element("deleted")); board.remove("deleted"); board.put(element("kept"))
            recovery.refresh(); recovery.checkpoint(invite, board)
            assertTrue(storage.ids().isEmpty()); assertFalse(recovery.state.enabled)
            recovery.remember(invite, board)
            assertTrue(recovery.state.enabled)
            assertEquals("Neon Recovery Studio", recovery.state.entries.single().name)
            board.rename("Renamed Recovery Studio"); recovery.checkpoint(invite, board)
            assertEquals("Renamed Recovery Studio", recovery.state.entries.single().name)
            val nextSession = session(storage); nextSession.refresh()
            assertFalse(nextSession.state.enabled)
            assertEquals("Renamed Recovery Studio", nextSession.state.entries.single().name)
            val (record, restored) = nextSession.prepare(id)
            try {
                assertEquals(invite, record.invite)
                assertEquals(listOf("kept"), restored.elements().map { it.id })
                assertFalse(restored.history().first)
                val stale = JvmCrdtBoard()
                try { stale.put(element("other")); restored.apply(stale.update()); assertEquals(setOf("kept", "other"), restored.elements().map { it.id }.toSet()) }
                finally { stale.close() }
                assertEquals(setOf("version", "invite", "state", "savedAt"), kotlinx.serialization.json.Json.parseToJsonElement(storage.read(id)!!).let { (it as kotlinx.serialization.json.JsonObject).keys })
            } finally { restored.close() }
        } finally { board.close() }
    }

    @Test fun deletedRecordCannotBeRecreatedByAnotherOptedInWindow() {
        val storage = MemoryRecoveryStorage(); val a = session(storage); val b = session(storage)
        val first = board(); val second = board()
        try {
            first.initializeName("Deletion Test"); first.put(element("base")); second.apply(first.update())
            a.remember(invite, first); b.remember(invite, second)
            a.delete(id); second.put(element("still-active")); b.checkpoint(invite, second)
            assertTrue(storage.ids().isEmpty()); assertFalse(b.state.enabled)
            assertEquals(2, second.elements().size)
        } finally { first.close(); second.close() }
    }

    @Test fun failuresKeepLastCheckpointAndActiveDrawing() {
        val storage = MemoryRecoveryStorage()
        var fail = false
        val failing = object : RecoveryStorage by storage {
            override fun update(id: String, change: (String?) -> String?) { if (fail) error("unavailable"); storage.update(id, change) }
        }
        val recovery = session(failing); val board = board()
        try {
            board.initializeName("Failure Test"); board.put(element("old")); recovery.remember(invite, board)
            val before = storage.read(id)
            fail = true; board.put(element("new")); recovery.checkpoint(invite, board)
            assertEquals(before, storage.read(id)); assertEquals(2, board.elements().size); assertNotNull(recovery.state.error)
            recovery.delete(id); assertEquals(before, storage.read(id)); assertTrue(recovery.state.enabled)
            fail = false; recovery.checkpoint(invite, board)
            assertNotEquals(before, storage.read(id)); assertNull(recovery.state.error)
        } finally { board.close() }
    }

    @Test fun malformedRecordsAreListedForDeletionAndCannotReplaceActiveState() {
        val storage = MemoryRecoveryStorage(); storage.update(id) { "{" }
        val recovery = session(storage); val active = board()
        try {
            active.put(element("active")); recovery.refresh()
            assertTrue(recovery.state.entries.single().damaged)
            assertFails { recovery.prepare(id) }
            assertEquals(listOf("active"), active.elements().map { it.id })
            recovery.delete(id); assertTrue(storage.ids().isEmpty())
        } finally { active.close() }
    }

    @Test fun atomicFileTransactionsMergeConcurrentWindowEditsAndTombstones() {
        val directory = Files.createTempDirectory("meshboard-recovery-test")
        val a = session(FileRecoveryStorage(directory)); val b = session(FileRecoveryStorage(directory))
        val first = board(); val second = board(); val workers = Executors.newFixedThreadPool(2)
        try {
            first.initializeName("Concurrent Recovery Test"); first.put(element("deleted")); first.put(element("base")); second.apply(first.update())
            a.remember(invite, first); b.remember(invite, second)
            first.remove("deleted"); first.put(element("a")); second.put(element("b"))
            val ready = CountDownLatch(2); val start = CountDownLatch(1)
            val jobs = listOf(workers.submit { ready.countDown(); start.await(); a.checkpoint(invite, first) }, workers.submit { ready.countDown(); start.await(); b.checkpoint(invite, second) })
            assertTrue(ready.await(5, TimeUnit.SECONDS)); start.countDown(); jobs.forEach { it.get(10, TimeUnit.SECONDS) }
            assertNull(a.state.error); assertNull(b.state.error)
            val (_, restored) = a.prepare(id)
            try { assertEquals(setOf("a", "b", "base"), restored.elements().map { it.id }.toSet()) } finally { restored.close() }
            assertTrue(Files.list(directory).use { paths -> paths.noneMatch { it.fileName.toString().endsWith(".tmp") } })
        } finally { workers.shutdownNow(); first.close(); second.close(); directory.toFile().deleteRecursively() }
    }

    @Test fun desktopControllerRemembersExplicitlyAndResumesOriginalSessionWithFreshController() = runBlocking {
        val storage = MemoryRecoveryStorage(); val first = DesktopController(recoveryStorage = storage)
        var savedInvite = ""
        try {
            assertTrue(storage.ids().isEmpty())
            first.put(element("restored")); first.rememberBoard("http://127.0.0.1:9")
            await { first.state.value.recovery.enabled }
            savedInvite = first.state.value.invite
            assertTrue(savedInvite.contains("#crdt="))
        } finally { first.close() }
        val second = DesktopController(recoveryStorage = storage)
        try {
            assertTrue(second.state.value.elements.isEmpty()); assertFalse(second.state.value.recovery.enabled)
            second.refreshSavedBoards(); await { second.state.value.recovery.entries.size == 1 }
            assertTrue(second.resumeSavedBoard(second.state.value.recovery.entries.single().id))
            assertEquals(savedInvite, second.state.value.invite)
            assertEquals(listOf("restored"), second.state.value.elements.map { it.id })
            second.deleteSavedBoard(second.state.value.recovery.entries.single().id)
            await { storage.ids().isEmpty() }
            assertEquals(1, second.state.value.elements.size)
            second.put(element("still-drawing")); await { second.state.value.elements.size == 2 }
            assertTrue(storage.ids().isEmpty())
        } finally { second.close() }
    }
    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition()) { check(System.nanoTime() < deadline) { "Timed out" }; Thread.sleep(10) }
    }
}
