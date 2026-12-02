package meshboard

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import io.github.vinceglb.filekit.core.FileKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private suspend fun savePdfFile(bytes: ByteArray, filename: String): Boolean =
    FileKit.saveFile(bytes, baseName = filename.removeSuffix(".pdf"), extension = "pdf") != null

/** Export takes visible content only; it cannot change the active document/session. */
@Composable
fun PdfExportButton(
    name: String,
    elements: List<BoardElement>,
    dark: Boolean,
    cancelGesture: () -> Unit,
    modifier: Modifier = Modifier,
    onComplete: () -> Unit = {},
    saveFile: suspend (ByteArray, String) -> Boolean = ::savePdfFile,
    render: suspend (List<BoardElement>, Boolean, TextMeasurer) -> ByteArray = ::exportPdf,
) {
    val scope = rememberCoroutineScope()
    val textMeasurer = rememberTextMeasurer()
    val latestName by rememberUpdatedState(name)
    val latestElements by rememberUpdatedState(elements)
    val latestDark by rememberUpdatedState(dark)
    val latestComplete by rememberUpdatedState(onComplete)
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun close() { job?.cancel(); open = false; error = null; latestComplete() }
    TextButton(onClick = { cancelGesture(); error = null; open = true }, modifier = modifier.testTag("export-pdf")) { Text("Export PDF") }
    if (open) AlertDialog(
        onDismissRequest = ::close,
        title = { Text("Export board as PDF") },
        text = {
            Text(error ?: if (busy) "Preparing PDF…" else "Save committed drawings in your current appearance. A4 landscape pages keep text at its original size; larger boards continue left to right, then top to bottom. Text is a high-resolution image. Nothing is uploaded.")
        },
        confirmButton = {
            TextButton(enabled = !busy, modifier = Modifier.testTag("save-pdf"), onClick = {
                // Snapshot at Save, before any asynchronous rendering or native dialog.
                val snapshot = latestElements.toList()
                val filename = PdfPage.filename(latestName)
                val exportDark = latestDark
                busy = true; error = null
                job = scope.launch {
                    try {
                        val bytes = render(snapshot, exportDark, textMeasurer)
                        saveFile(bytes, filename) // Null/cancel is a quiet completion.
                        open = false; latestComplete()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Could not export this board. Try again." }
                    finally { busy = false }
                }
            }) { Text("Save PDF") }
        },
        dismissButton = { TextButton(onClick = ::close, modifier = Modifier.testTag("cancel-pdf")) { Text("Cancel") } },
    )
}
