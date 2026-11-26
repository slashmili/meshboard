package meshboard

import kotlinx.serialization.json.*
import kotlin.random.Random

const val DEFAULT_BOARD_NAME = "Untitled board"
const val MAX_BOARD_NAME = 60

data class BoardMetadata(val name: String? = null)

fun trimBoardName(name: String): String = name.trim { c ->
    c.code in 9..13 || c.code in 0x2000..0x200a || c.code in listOf(0x20, 0x85, 0xa0, 0x1680, 0x2028, 0x2029, 0x202f, 0x205f, 0x3000, 0xfeff)
}

fun validBoardName(name: String): Boolean = name.length in 1..MAX_BOARD_NAME && name == trimBoardName(name) &&
    name.none { it.code in 0..31 || it.code in 127..159 } && name.indices.all { index ->
        val c = name[index]
        when {
            c.isHighSurrogate() -> index + 1 < name.length && name[index + 1].isLowSurrogate()
            c.isLowSurrogate() -> index > 0 && name[index - 1].isHighSurrogate()
            else -> true
        }
    }

fun boardMetadata(json: JsonElement): BoardMetadata {
    val value = json.jsonObject
    require(value.keys.all { it == "name" }) { "Unknown board metadata" }
    val name = value["name"]?.let { item ->
        require(item is JsonPrimitive && item.isString)
        item.content.also { require(validBoardName(it)) { "Invalid board name" } }
    }
    return BoardMetadata(name)
}

/** Cosmetic random choices; never use session identities or invitation secrets. */
fun generateBoardName(): String = listOf(BoardNameWords.adjectives, BoardNameWords.techNouns, BoardNameWords.collectives)
    .joinToString(" ") { it[Random.nextInt(it.size)] }
