package meshboard

import kotlin.test.*
import meshboard.crdt.JvmCrdtBoard

class DefaultCrdtTest {
    @Test fun packagedLibraryLoadsWithoutAnExternalLibraryPath() {
        assertNull(System.getProperty("meshboard.crdt.library"))
        JvmCrdtBoard().use { board ->
            assertTrue(board.elements().isEmpty())
            assertTrue(board.stateVector().isNotEmpty())
        }
    }
    @Test fun normalControllerCreatesCrdtInvites() {
        DesktopController().use { controller ->
            controller.share("https://board.example.com")
            val deadline = System.currentTimeMillis() + 5000
            while (controller.state.value.invite.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10)
            assertTrue(controller.state.value.invite.startsWith("https://board.example.com/#crdt="))
        }
    }
    @Test fun normalInviteParserRejectsOldProtocol() {
        val id = "12345678-1234-4234-8234-123456789abc"
        assertEquals(Triple("https://board.example.com", id, "A".repeat(43)), DesktopController.parseInvite("https://board.example.com/#crdt=$id&key=${"A".repeat(43)}"))
        assertFailsWith<IllegalArgumentException> { DesktopController.parseInvite("https://board.example.com/#room=$id") }
    }
    @Test fun sessionNameSurvivesFirstShareAndRetryButResetsForAnotherRoom() {
        DesktopController().use { controller ->
            fun await(condition: () -> Boolean) {
                val deadline = System.currentTimeMillis() + 5000
                while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
                assertTrue(condition(), "Controller transition did not complete")
            }
            controller.setDisplayName("Local artist")
            await { controller.state.value.localName == "Local artist" }
            controller.share("http://127.0.0.1:9")
            await { controller.state.value.invite.isNotEmpty() && controller.state.value.error != null }
            assertEquals("Local artist", controller.state.value.localName)
            val previous = controller.state.value
            controller.retry()
            await { controller.state.value !== previous }
            assertEquals("Local artist", controller.state.value.localName)
            val room = "12345678-1234-4234-8234-123456789abc"
            controller.join("http://127.0.0.1:9/#crdt=$room&key=${"A".repeat(43)}")
            await { controller.state.value.invite.contains(room) }
            assertEquals("Guest", controller.state.value.localName)
        }
    }
}
