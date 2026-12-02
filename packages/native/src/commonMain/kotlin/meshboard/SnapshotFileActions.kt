package meshboard

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.vinceglb.filekit.core.FileKit
import io.github.vinceglb.filekit.core.PickerMode
import io.github.vinceglb.filekit.core.PickerType
import io.github.vinceglb.filekit.core.PlatformFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.yield
import kotlinx.coroutines.launch

/** Native document pickers share the same bounded portable format on every host. */
@Composable
fun SnapshotFileActions(controller: BoardController, origin: String, cancel: () -> Unit, onImported: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var operation by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<BoardSnapshot?>(null) }
    var importOrigin by remember { mutableStateOf(origin) }
    val currentController by rememberUpdatedState(controller)
    val currentImported by rememberUpdatedState(onImported)
    TextButton(onClick = { cancel(); error = null; importOrigin = currentController.state.value.invite.takeIf { it.isNotEmpty() }?.substringBefore("/#") ?: origin; open = true }, modifier = Modifier.testTag("snapshot-actions")) { Text("Snapshots") }
    if (open) AlertDialog(onDismissRequest = { operation?.cancel(); pending = null; busy = false; open = false }, title = { Text("Board snapshots") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Export a portable copy, or import a .meshboard file into a new session. Snapshots contain board content, not invitation secrets.")
            if (pending == null) {
                Button(enabled = !busy, onClick = { operation = scope.launch {
                    busy = true; error = null
                    try {
                        val state = currentController.state.value
                        val bytes = BoardSnapshots.encode(BoardSnapshot(state.boardName, state.elements))
                        FileKit.saveFile(bytes = bytes, baseName = BoardSnapshots.filename(state.boardName).removeSuffix(".meshboard"), extension = "meshboard")
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = "Could not export this board. Your active board is unchanged." }
                    finally { busy = false }
                } }, modifier = Modifier.testTag("snapshot-export")) { Text("Export snapshot") }
                Button(enabled = !busy, onClick = { operation = scope.launch {
                    busy = true; error = null
                    try {
                        val file = FileKit.pickFile(type = PickerType.File(extensions = listOf("meshboard")), mode = PickerMode.Single, title = "Import board snapshot") ?: return@launch
                        val candidate = BoardSnapshots.decode(readSnapshotFile(file))
                        // Check full image decoding before offering destructive confirmation.
                        candidate.elements.mapNotNull { it.image }.distinct().forEach { yield(); decodeBoardImage(imageBytes(it)) }
                        pending = candidate
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = "Choose a valid .meshboard file up to 2 MiB with supported PNG/JPEG images. Your active board is unchanged." }
                    finally { busy = false }
                } }, modifier = Modifier.testTag("snapshot-import")) { Text("Import snapshot") }
            } else {
                Text("Open “${pending!!.name}” in a new session? This replaces your current local board. Other participants can keep drawing. Saved copies stay on this device.")
                OutlinedTextField(importOrigin, { importOrigin = it }, label = { Text("App address") })
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("snapshot-error")) }
            if (busy) Text("Preparing snapshot…")
        }
    }, confirmButton = {
        if (pending != null) Button(enabled = !busy, onClick = { operation = scope.launch {
            busy = true; error = null
            try {
                if (currentController.importSnapshot(pending!!, importOrigin)) { pending = null; open = false; currentImported() }
                else error = "Could not open this snapshot. Check the app address and file; your active board is unchanged."
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Could not open this snapshot. Your active board is unchanged." }
            finally { busy = false }
        } }, modifier = Modifier.testTag("snapshot-confirm-import")) { Text("Open in new session") }
    }, dismissButton = { TextButton(onClick = { operation?.cancel(); pending = null; busy = false; open = false }) { Text("Cancel") } })
}

/** Read one byte beyond the limit; metadata is not a trusted read bound. */
suspend fun readSnapshotFile(file: PlatformFile): ByteArray {
    val stream = file.getStream()
    try {
        val result = ByteArray(BoardSnapshots.MAX_BYTES + 1)
        val chunk = ByteArray(8192)
        var size = 0
        while (size < result.size) {
            val count = stream.readInto(chunk, minOf(chunk.size, result.size - size))
            if (count <= 0) break
            chunk.copyInto(result, size, 0, count); size += count
        }
        require(size in 1..BoardSnapshots.MAX_BYTES) { "Snapshot exceeds the 2 MiB file limit." }
        return result.copyOf(size)
    } finally { stream.close() }
}
