package meshboard

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag

@Composable
internal fun BoardNameDialog(name: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var value by remember { mutableStateOf(name) }
    val focus = remember { FocusRequester() }
    val valid = validBoardName(trimBoardName(value))
    fun save() { if (valid) { onSave(trimBoardName(value)); onDismiss() } }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Rename board") }, text = {
        OutlinedTextField(value, { value = it }, label = { Text("Board name") }, singleLine = true,
            isError = !valid, supportingText = { Text("1–60 characters. Shared with everyone on this board.") },
            modifier = Modifier.testTag("board-name-input").focusRequester(focus).onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) { save(); true }
                else if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) { onDismiss(); true } else false
            })
    }, confirmButton = { TextButton(::save, enabled = valid) { Text("Save name") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
    LaunchedEffect(Unit) { focus.requestFocus() }
}
