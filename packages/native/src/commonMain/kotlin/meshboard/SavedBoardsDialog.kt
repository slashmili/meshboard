package meshboard

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(kotlin.time.ExperimentalTime::class)
@Composable
fun SavedBoardsDialog(controller: BoardController, origin: String, onClose: () -> Unit, onResumed: () -> Unit) {
    val board by controller.state.collectAsState()
    val state = board.recovery
    val scope = rememberCoroutineScope()
    var appOrigin by remember(origin) { mutableStateOf(origin) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(controller) { controller.refreshSavedBoards() }
    AlertDialog(onDismissRequest = { if (!busy) onClose() }, title = { Text("Saved boards on this device") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Recovery is off by default. Remembering saves this board and its invitation secret on this device. Anyone with access to this app's local files can resume it. Nothing is stored on a server.")
            Text("Resume reconnects to the original session. Export/import creates a separate session.")
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("recovery-error")) }
            if (board.invite.isEmpty()) OutlinedTextField(appOrigin, { appOrigin = it }, label = { Text("App address") }, singleLine = true)
            Button(enabled = !busy, onClick = { controller.rememberBoard(appOrigin) }) {
                Text(if (state.enabled) "Saved · save again" else "Remember this board on this device")
            }
            state.entries.forEach { entry ->
                HorizontalDivider()
                Text(entry.name, style = MaterialTheme.typography.titleSmall)
                if (!entry.damaged) Text("Saved ${kotlin.time.Instant.fromEpochMilliseconds(entry.savedAt)}", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!entry.damaged) TextButton(enabled = !busy, onClick = {
                        busy = true
                        scope.launch { try { if (controller.resumeSavedBoard(entry.id)) onResumed() } finally { busy = false } }
                    }) { Text("Resume") }
                    TextButton(enabled = !busy, onClick = { controller.deleteSavedBoard(entry.id) }) { Text("Delete saved copy") }
                }
            }
            Text("Deleting a saved copy stops recovery for that board here. It keeps the active drawing and other participants intact.")
        }
    }, confirmButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Keep drawing") } })
}
