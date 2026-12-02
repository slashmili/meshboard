package meshboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun ParticipantsDialog(state: BoardState, dark: Boolean, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var value by remember { mutableStateOf(state.localName) }
    var saved by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val trimmed = trimPresenceName(value)
    val valid = validPresenceName(trimmed)
    fun save() { if (valid) { onRename(trimmed); value = trimmed; saved = true } }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Participants") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Choose the name others see beside your cursor.")
            OutlinedTextField(value, { value = it; saved = false }, label = { Text("Your name for this session") }, singleLine = true,
                isError = !valid, supportingText = { Text("1–32 characters. Kept only for this session.") },
                modifier = Modifier.fillMaxWidth().testTag("participant-name-input").focusRequester(focus).onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) { save(); true }
                    else if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) { onDismiss(); true } else false
                })
            TextButton(::save, enabled = valid) { Text("Use name") }
            if (saved) Text("Name updated for this session.", Modifier.testTag("participant-name-status"))
            Text("Other participants (${state.participants.size})", style = MaterialTheme.typography.titleSmall)
            if (state.participants.isEmpty()) Text("No one else is connected yet. Use Share to invite someone.")
            state.participants.forEach { peer ->
                Row(Modifier.fillMaxWidth().testTag("participant-${peer.peerId}"), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(12.dp).background(displayPaint(presenceColor(peer.peerId), dark), CircleShape))
                    Text(peer.name, Modifier.weight(1f))
                }
            }
            Text("Names are labels, not verified identities. Everyone with the invite has equal access.", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(onDismiss) { Text("Back to the board") } })
    LaunchedEffect(Unit) { focus.requestFocus() }
}
