package meshboard.crdt

import meshboard.BoardElement

/** Shared CRDT document API for native platform bindings. */
interface CrdtBoard {
    fun metadata(): meshboard.BoardMetadata = meshboard.BoardMetadata()
    fun rename(name: String) { error("This document does not support board names") }
    fun initializeName(name: String) { error("This document does not support board names") }
    /** Bulk initialize a fresh replica; one atomic validation, no imported undo. */
    fun initializeSnapshot(snapshot: meshboard.BoardSnapshot) { error("This document does not support snapshot initialization") }
    fun put(element: BoardElement)
    fun remove(id: String)
    fun removeAll(ids: List<String>) { ids.forEach(::remove) }
    fun move(ids: List<String>, delta: meshboard.Point)
    fun undo()
    fun redo()
    fun history(): Pair<Boolean, Boolean>
    fun elements(): List<BoardElement>
    fun apply(update: ByteArray)
    fun stateVector(): ByteArray
    fun update(targetStateVector: ByteArray = byteArrayOf(0)): ByteArray
    fun close()
}
