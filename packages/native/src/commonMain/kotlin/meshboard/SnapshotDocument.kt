package meshboard

import meshboard.crdt.CrdtBoard

/** Prepare an independent document, with no imported undo history or live session state. */
fun snapshotDocument(snapshot: BoardSnapshot, factory: () -> CrdtBoard): CrdtBoard {
    BoardSnapshots.encode(snapshot) // Also validate snapshots supplied without the file decoder.
    snapshot.elements.mapNotNull { it.image }.distinct().forEach { decodeBoardImage(imageBytes(it)) }
    val next = factory()
    try { next.initializeSnapshot(snapshot); return next }
    catch (error: Throwable) { next.close(); throw error }
}
