package meshboard

import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** Test-only stdin/stdout adapter; all board and network work uses the real controller. */
fun main(args: Array<String>) = runBlocking {
    val trace = java.util.concurrent.atomic.AtomicReference<InteropCrdtTrace>()
    val recoveryDirectory = args.firstOrNull { it.startsWith("--recovery-directory=") }?.substringAfter("=")
    val controller = DesktopController(forceRelay = "--relay" in args, recoveryStorage = recoveryDirectory?.let { FileRecoveryStorage(java.nio.file.Path.of(it)) } ?: MemoryRecoveryStorage(), crdtFactory = {
        InteropCrdtTrace(meshboard.crdt.JvmCrdtBoard()).also { trace.set(it) }
    })
    val collector = launch(Dispatchers.Default) {
        controller.state.collect { state ->
            val value = buildJsonObject {
                put("crdt", trace.get().snapshot())
                put("connected", state.connected); put("relayed", state.relayed)
                putJsonObject("recovery") {
                    put("enabled", state.recovery.enabled)
                    put("entries", JsonArray(state.recovery.entries.map { entry -> buildJsonObject { put("id", entry.id); put("name", entry.name) } }))
                }
                put("invite", state.invite); put("signaling", state.signaling); put("boardName", state.boardName)
                put("error", state.error?.let(::JsonPrimitive) ?: JsonNull)
                put("elements", JsonArray(state.elements.map(Wire::elementJson)))
                put("previews", JsonArray(state.previews.map(Wire::elementJson)))
                put("participants", JsonArray(state.participants.map { peer -> buildJsonObject {
                    put("peerId", peer.peerId); put("name", peer.name)
                    put("cursor", peer.cursor?.let { buildJsonObject { put("x", it.x); put("y", it.y) } } ?: JsonNull)
                } }))
            }
            println("MESHBOARD $value")
        }
    }
    try {
        while (true) {
            val line = readlnOrNull() ?: break
            val command = Json.parseToJsonElement(line).jsonObject
            when (command.text("type")) {
                "remember" -> controller.rememberBoard(command.text("origin"))
                "refresh-recovery" -> controller.refreshSavedBoards()
                "resume-recovery" -> check(controller.resumeSavedBoard(command.text("id")))
                "delete-recovery" -> controller.deleteSavedBoard(command.text("id"))
                "share" -> controller.share(command.text("origin"))
                "join" -> controller.join(command.text("invite"))
                "import-snapshot" -> check(controller.importSnapshot(BoardSnapshots.decode(command.text("json").encodeToByteArray()), command.text("origin")))
                "put" -> controller.put(Wire.element(command.getValue("element")))
                "undo" -> controller.undo()
                "redo" -> controller.redo()
                "move" -> controller.move(command.getValue("ids").jsonArray.map { it.jsonPrimitive.content }, meshboard.Point(command.getValue("dx").jsonPrimitive.double, command.getValue("dy").jsonPrimitive.double))
                "remove" -> controller.remove(command.getValue("ids").jsonArray.map { it.jsonPrimitive.content })
                "set-name" -> controller.setDisplayName(command.text("name"))
                "cursor" -> controller.cursor(command["point"]?.takeUnless { it == JsonNull }?.jsonObject?.let { Point(it.number("x"), it.number("y")) })
                "preview" -> controller.preview(command["element"]?.takeUnless { it == JsonNull }?.let(Wire::element))
                "leave" -> controller.leave()
                "retry" -> controller.retry()
                "close-channels" -> closeInteropChannels(controller)
                "close" -> break
                else -> error("Unknown harness command")
            }
        }
    } finally { controller.close(); collector.cancelAndJoin() }
}
