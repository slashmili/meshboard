package meshboard

import io.github.vinceglb.filekit.core.PlatformFile
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.*
import meshboard.crdt.JvmCrdtBoard
import kotlin.test.*

class SnapshotDocumentTest {
    private fun snapshot() = BoardSnapshots.decode(Json.parseToJsonElement(File(System.getProperty("meshboard.fixtures"), "snapshots.json").readText()).jsonObject.getValue("valid").jsonArray.first().toString().encodeToByteArray())

    @Test fun allTypesArePreparedWithNameAndFreshHistory() {
        val snapshot = snapshot()
        val document = snapshotDocument(snapshot) { JvmCrdtBoard() }
        try {
            assertEquals(snapshot.name, document.metadata().name)
            assertEquals(snapshot.elements.sortedBy { it.id }, document.elements())
            assertEquals(false to false, document.history())
        } finally { document.close() }
    }

    @Test fun maximumObjectCountImportsWithoutHistory() {
        val snapshot = BoardSnapshot("Large Snapshot", List(Wire.MAX_ELEMENTS) { index ->
            BoardElement("element-${index.toString().padStart(4, '0')}", "pen", "#293b36", 2.0, listOf(Point(index.toDouble(), 2.0)))
        })
        val document = snapshotDocument(snapshot) { JvmCrdtBoard() }
        try { assertEquals(Wire.MAX_ELEMENTS, document.elements().size); assertEquals(false to false, document.history()) }
        finally { document.close() }
    }

    @Test fun boundedNativeFileReadRejectsOversizeAndMalformedContent() = runBlocking {
        val file = File.createTempFile("meshboard-snapshot", ".meshboard")
        try {
            val bytes = BoardSnapshots.encode(snapshot())
            file.writeBytes(bytes)
            assertContentEquals(bytes, readSnapshotFile(PlatformFile(file)))
            file.writeBytes(ByteArray(BoardSnapshots.MAX_BYTES + 1))
            assertFails { readSnapshotFile(PlatformFile(file)) }
            file.writeText("{")
            assertFails { BoardSnapshots.decode(readSnapshotFile(PlatformFile(file))) }
        } finally { file.delete() }
        Unit
    }

    @Test fun importedControllerUsesNewInviteAndInvalidImportRetainsCurrentBoard() = runBlocking {
        DesktopController().use { controller ->
            assertTrue(controller.importSnapshot(snapshot(), "http://127.0.0.1:1"))
            val first = controller.state.value
            assertEquals(snapshot().name, first.boardName)
            assertTrue(first.invite.contains("#crdt="))
            assertFalse(first.canUndo)
            assertTrue(controller.importSnapshot(snapshot(), "http://127.0.0.1:1"))
            val second = controller.state.value
            assertNotEquals(first.invite, second.invite)
            assertFalse(controller.importSnapshot(snapshot().copy(name = ""), "http://127.0.0.1:1"))
            assertEquals(second.invite, controller.state.value.invite)
            assertEquals(second.elements, controller.state.value.elements)
            assertFalse(controller.importSnapshot(snapshot(), "http://invalid.example"))
            assertEquals(second.invite, controller.state.value.invite)
        }
    }
    @Test fun cancellingPreparationKeepsTheOriginalDocument() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val factories = AtomicInteger()
        try {
            DesktopController(crdtFactory = {
                JvmCrdtBoard().also {
                    if (factories.incrementAndGet() == 2) { entered.complete(Unit); check(release.await(5, TimeUnit.SECONDS)) }
                }
            }).use { controller ->
                val before = controller.state.value
                val operation = launch { controller.importSnapshot(snapshot(), "http://127.0.0.1:1") }
                withTimeout(5000) { entered.await() }
                operation.cancel(); release.countDown(); operation.join()
                // A later queued edit proves cancellation finished on the executor.
                controller.put(BoardElement("after-cancel", "pen", "#293b36", 2.0, listOf(Point(1.0, 2.0))))
                val after = withTimeout(5000) { controller.state.first { state -> state.elements.any { it.id == "after-cancel" } } }
                assertEquals(before.boardName, after.boardName)
                assertEquals(before.invite, after.invite)
                assertEquals(listOf("after-cancel"), after.elements.map { it.id })
            }
        } finally { release.countDown() }
    }

}
