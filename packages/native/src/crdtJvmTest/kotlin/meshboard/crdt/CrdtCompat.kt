package meshboard.crdt

import kotlinx.serialization.json.*
import meshboard.Wire

/** Same one-request harness as Rust's compat CLI, but every operation crosses JNI. */
fun main() {
    println(crdtCompat(Json.parseToJsonElement(System.`in`.bufferedReader().readText()).jsonObject))
}

/** Shared by the desktop CLI and Android instrumentation; each request owns a fresh document. */
fun crdtCompat(request: JsonObject): JsonObject {
    fun JsonElement.bytes() = jsonArray.map { value ->
        value.jsonPrimitive.int.also { require(it in 0..255) }.toByte()
    }.toByteArray()
    fun ByteArray.json() = JsonArray(map { JsonPrimitive(it.toInt() and 255) })
    JvmCrdtBoard(request.getValue("clientId").jsonPrimitive.long).use { board ->
        request["updates"]?.jsonArray?.forEach { board.apply(it.bytes()) }
        request["operations"]?.jsonArray?.forEach { raw ->
            val operation = raw.jsonObject
            val id = operation["id"]?.jsonPrimitive?.content ?: ""
            when (operation.getValue("type").jsonPrimitive.content) {
                "put" -> board.put(Wire.element(operation.getValue("element")).also { require(it.id == id) })
                "remove" -> board.remove(id)
                "rename" -> board.rename(operation.getValue("name").jsonPrimitive.content)
                else -> error("Unknown operation")
            }
        }
        val target = request["targetStateVector"]?.bytes() ?: byteArrayOf(0)
        return buildJsonObject {
            put("elements", JsonObject(board.elements().associate { it.id to Wire.elementJson(it) }))
            put("metadata", buildJsonObject { board.metadata().name?.let { put("name", it) } })
            put("stateVector", board.stateVector().json())
            put("update", board.update(target).json())
        }
    }
}
