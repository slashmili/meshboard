package meshboard

import kotlinx.coroutines.flow.StateFlow

data class BoardState(
    val elements: List<BoardElement> = emptyList(), val previews: List<BoardElement> = emptyList(),
    val boardName: String = DEFAULT_BOARD_NAME,
    val recovery: RecoveryState = RecoveryState(),
    val invite: String = "", val connected: Int = 0, val connecting: Int = 0,
    val canUndo: Boolean = false, val canRedo: Boolean = false,
    val signaling: Boolean = false, val relayed: Int = 0, val error: String? = null,
    val participants: List<PeerPresence> = emptyList(),
    val localName: String = "Guest",
) {
    val connectionLabel get() = when {
        invite.isEmpty() -> "Local only"
        connected > 0 -> "$connected peer${if (connected == 1) "" else "s"} connected"
        connecting > 0 -> "Connecting…"
        signaling -> "Waiting for a peer"
        else -> "Joining…"
    }
}

interface DrawingController {
    val state: StateFlow<BoardState>
    fun rename(name: String) {}
    /** Ephemeral session presence; never stored in the CRDT document. */
    fun setDisplayName(name: String) {}
    fun cursor(point: Point?) {}
    fun newId(): String
    fun put(element: BoardElement)
    fun remove(ids: List<String>)
    fun move(ids: List<String>, delta: Point)
    fun undo()
    fun redo()
    fun preview(element: BoardElement?)
}

interface BoardController : DrawingController {
    /** Validation/cancellation must finish before replacing the active document. */
    suspend fun importSnapshot(snapshot: BoardSnapshot, origin: String): Boolean = false
    fun refreshSavedBoards() {}
    fun rememberBoard(origin: String) {}
    suspend fun resumeSavedBoard(id: String): Boolean = false
    fun deleteSavedBoard(id: String) {}
    /** Transactional document replacement only; call on the controller executor/main thread. */
    fun stopRecovery() {}
    fun share(origin: String)
    /** Validation must not change the current board or start networking. */
    fun validInvite(invite: String): Boolean = false
    fun join(invite: String)
    fun retry()
    fun leave()
}
