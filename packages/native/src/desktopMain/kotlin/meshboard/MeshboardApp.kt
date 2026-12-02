@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
package meshboard

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

private val Palette = listOf("Ink" to "#293b36", "Fern" to "#387c59", "Blue" to "#4878c8", "Violet" to "#9563be", "Coral" to "#d76857", "Amber" to "#c49226")
private fun Point.offset() = Offset(x.toFloat(), y.toFloat())

@Composable
fun MeshboardApp(controller: BoardController, defaultOrigin: String = "http://127.0.0.1:5173", qrImage: (String) -> ImageBitmap? = { null }, appearanceStore: AppearanceStore? = null) {
    val state by controller.state.collectAsState()
    val images = rememberBoardImages(state.elements)
    val currentState by rememberUpdatedState(state)
    var tool by remember { mutableStateOf(Tool.Pen) }
    var color by remember { mutableStateOf(Palette.first().second) }
    var width by remember { mutableStateOf(3.0) }
    var view by remember { mutableStateOf(View()) }
    val textMeasurer = rememberTextMeasurer()
    var textEdit by remember { mutableStateOf<BoardElement?>(null) }
    var editingExisting by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(Selection()) }
    var draft by remember { mutableStateOf<BoardElement?>(null) }
    var space by remember { mutableStateOf(false) }
    var cancelled by remember { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var origin by remember { mutableStateOf(defaultOrigin) }
    var joinLink by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(Size.Zero) }
    val focus = remember { FocusRequester() }
    val density = LocalDensity.current.density
    val clipboard = LocalClipboardManager.current
    fun cancel() { selection = Selection(); draft = null; cancelled++; controller.preview(null); controller.cursor(null) }
    fun zoom(factor: Double) { cancel(); view = view.zoomAt(Point(canvasSize.width / density / 2.0, canvasSize.height / density / 2.0), view.zoom * factor) }

    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val presenceFocused by rememberUpdatedState(windowFocused)
    DisposableEffect(windowFocused) { if (!windowFocused) { cancel(); space = false }; onDispose { } }
    DisposableEffect(controller) { onDispose { controller.preview(null); controller.cursor(null) } }

    val store = remember(appearanceStore) { appearanceStore ?: MemoryAppearanceStore() }
    var appearance by rememberAppearance(store)
    val dark = appearance.isDark(rememberDesktopSystemDark())
    val colors = appearanceColors(dark)
    val canvasColors = DisplayColors.canvas(dark)
    BoardTheme(colors) {
        if (dialog == "participants") ParticipantsDialog(state, dark, { dialog = null }, controller::setDisplayName)
        if (dialog == "recovery") SavedBoardsDialog(controller, origin, { dialog = null }) { cancel(); selection = Selection(); textEdit = null; view = View(); dialog = null }
        if (dialog == "rename") BoardNameDialog(state.boardName, { dialog = null }, controller::rename)
        Column(Modifier.fillMaxSize().background(colors.background).onPreviewKeyEvent { event ->
            if (dialog != null || textEdit != null || event.isAltPressed) return@onPreviewKeyEvent false
            if ((event.isCtrlPressed || event.isMetaPressed) && event.type == KeyEventType.KeyDown && event.key in listOf(Key.Z, Key.Y)) {
                cancel(); if (event.isShiftPressed || event.key == Key.Y) controller.redo() else controller.undo()
                return@onPreviewKeyEvent true
            }
            if (event.isCtrlPressed || event.isMetaPressed) return@onPreviewKeyEvent false
            if (event.key == Key.Spacebar) { space = event.type == KeyEventType.KeyDown; return@onPreviewKeyEvent true }
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            if (event.key == Key.Escape) { cancel(); return@onPreviewKeyEvent true }
            val next = when (event.key) { Key.V -> Tool.Select; Key.P -> Tool.Pen; Key.E -> Tool.Eraser; Key.R -> Tool.Rectangle; Key.O -> Tool.Ellipse; Key.L -> Tool.Line; Key.A -> Tool.Arrow; Key.H -> Tool.Hand; Key.T -> Tool.Text; Key.N -> Tool.Sticky; else -> null }
            if (next != null) { cancel(); tool = next; true } else false
        }) {
            Row(Modifier.fillMaxWidth().height(76.dp).background(colors.surface).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                MeshboardLogo(Modifier.size(36.dp))
                Text("Meshboard", color = colors.primary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                VerticalDivider(Modifier.height(28.dp))
                Column(Modifier.widthIn(max = 240.dp).clickable(onClickLabel = "Rename board") { cancel(); dialog = "rename" }) { Text(state.boardName, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, fontSize = 13.sp, fontWeight = FontWeight.Medium); Text("Desktop · a space for ideas", color = colors.onSurfaceVariant, fontSize = 10.sp) }
                Spacer(Modifier.weight(1f))
                Surface(onClick = { cancel(); dialog = "participants" }, modifier = Modifier.semantics { contentDescription = "Participants" }.testTag("desktop-participants"), shape = RoundedCornerShape(30.dp), color = colors.primaryContainer, border = BorderStroke(1.dp, colors.outline)) { Text(state.connectionLabel, Modifier.padding(10.dp, 7.dp).testTag("connection-status"), fontSize = 11.sp, color = colors.primary) }
                TextButton(onClick = { cancel(); dialog = "join" }) { Text("Join", fontSize = 12.sp) }
                Button(onClick = { cancel(); copied = false; dialog = "share" }, shape = RoundedCornerShape(8.dp)) { Text("Share", fontSize = 12.sp) }
                TextButton(onClick = { cancel(); dialog = "appearance" }) { Text("Appearance", fontSize = 12.sp) }
                TextButton(onClick = { cancel(); dialog = "clear" }, enabled = state.elements.isNotEmpty()) { Text("Clear", fontSize = 12.sp) }
            }
            HorizontalDivider(color = colors.outline)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Canvas(Modifier.fillMaxSize().clipToBounds().testTag("drawing-canvas").semantics { contentDescription = "Drawing canvas" }
                    .onSizeChanged { canvasSize = Size(it.width.toFloat(), it.height.toFloat()) }
                    .focusRequester(focus).focusable()
                    .pointerHoverIcon(if (tool == Tool.Hand || space) PointerIcon.Hand else PointerIcon.Crosshair)
                    .onPointerEvent(PointerEventType.Scroll) { event ->
                        if (draft != null || selection.start != null) return@onPointerEvent
                        val change = event.changes.first()
                        val p = Point(change.position.x / density.toDouble(), change.position.y / density.toDouble())
                        if (event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed) view = view.zoomAt(p, view.zoom * exp(-change.scrollDelta.y * .12))
                        else view = view.copy(x = view.x - change.scrollDelta.x * 32, y = view.y - change.scrollDelta.y * 32)
                        controller.cursor(if (presenceFocused && tool != Tool.Hand && !space) view.world(p) else null)
                        change.consume()
                    }
                    .pointerInput(tool, color, width, cancelled) {
                        try {
                            awaitPointerEventScope {
                                var active: Tool? = null
                                var last: Point? = null
                                var start: Point? = null
                                var arrowEndpoint = 1
                                var editingArrow = false
                                var pressureInput = StrokePressure(PointerType.Mouse)
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull() ?: continue
                                    val p = Point(change.position.x / density.toDouble(), change.position.y / density.toDouble())
                                    val world = view.world(p)
                                    val showCursor = presenceFocused && dialog == null && textEdit == null && event.type != PointerEventType.Exit &&
                                        change.position.x >= 0 && change.position.y >= 0 && change.position.x < size.width && change.position.y < size.height &&
                                        (change.type != PointerType.Touch || change.pressed) && !space && !event.buttons.isTertiaryPressed && tool != Tool.Hand
                                    controller.cursor(if (showCursor) world else null)
                                    if (change.pressed && !change.previousPressed) {
                                        pressureInput = StrokePressure(change.type)
                                        focus.requestFocus()
                                        active = if (space || event.buttons.isTertiaryPressed) Tool.Hand else tool
                                        last = p; start = world
                                        if (active == Tool.Select) selection = selection.begin(resolveConnectors(currentState.elements), world, 6 / view.zoom, event.keyboardModifiers.isShiftPressed)
                                        if (active != Tool.Select && active != Tool.Hand && active != Tool.Eraser && active != Tool.Text && active != Tool.Sticky) {
                                            draft = BoardElement(controller.newId(), active!!.wire, color, width, if (active == Tool.Pen) pressureInput.add(world, change.pressure) else listOf(world, world))
                                            if (tool == Tool.Arrow) { val arrow = beginArrow(currentState.elements, world, 10 / view.zoom, draft!!); draft = arrow.element; arrowEndpoint = arrow.index; editingArrow = arrow.existing } else editingArrow = false
                                            controller.preview(draft)
                                        }
                                    }
                                    if (active != null) {
                                        when (active) {
                                        Tool.Select -> selection = selection.copy(end = world)
                                            Tool.Hand -> if (change.previousPressed) { val previous = last!!; view = view.copy(x = view.x + p.x - previous.x, y = view.y + p.y - previous.y) }
                                            Tool.Eraser -> {
                                                val from = last?.let(view::world) ?: world
                                                val ids = resolveConnectors(currentState.elements).filter { hits(it, from, world, 9 / view.zoom) }.map { it.id }
                                                if (ids.isNotEmpty()) controller.remove(ids)
                                            }
                                            else -> if (change.previousPressed) {
                                                val element = draft
                                                if (element != null) {
                                                    if (active == Tool.Arrow) draft = dragArrow(element,arrowEndpoint,if (event.keyboardModifiers.isShiftPressed) constrained(element.points[1-arrowEndpoint],world,"arrow") else world,currentState.elements,10/view.zoom)
                                                    else if (active == Tool.Pen) {
                                                        val points = pressureInput.add(world, change.pressure, change.pressed)
                                                        draft = element.copy(points = points)
                                                        if (points.size > Wire.MAX_POINTS) {
                                                            controller.put(element.copy(points = points.take(Wire.MAX_POINTS)))
                                                            pressureInput.retainLast(2)
                                                            draft = element.copy(id = controller.newId(), points = points.takeLast(2))
                                                        }
                                                    } else draft = element.copy(points = listOf(start!!, if (event.keyboardModifiers.isShiftPressed) constrained(start!!, world, element.type) else world))
                                                    controller.preview(draft)
                                                }
                                            }
                                        }
                                        last = p
                                        if (!change.pressed) {
                                        if (active == Tool.Select) {
                                            if (selection.moving) controller.move(selection.ids, selection.delta())
                                            selection = selection.finish(resolveConnectors(currentState.elements))
                                        }
                                            if ((active == Tool.Text || active == Tool.Sticky) && start != null && hypot(world.x - start!!.x, world.y - start!!.y) * view.zoom < 10) {
                                                val existing = currentState.elements.lastOrNull { it.text != null && hits(it, world, world, 0.0) }
                                                editingExisting = existing != null
                                                textEdit = existing ?: textElement(controller.newId(), active!!.wire, world, color, "")
                                            }
                                            draft?.let { element ->
                                                val first = element.points.first(); val end = element.points.last()
                                                if (element.type == "pen" || hypot(end.x - first.x, end.y - first.y) > 1 / view.zoom) { if (!editingArrow || currentState.elements.any { it.id == element.id }) controller.put(element) }
                                            }
                                            draft = null; active = null; controller.preview(null)
                                        }
                                        change.consume()
                                    }
                                }
                            }
                        } finally { selection = Selection(); draft = null; controller.preview(null) }
                    }) {
                    val spacing = (24 * view.zoom * density).toFloat()
                    val ox = ((view.x * density % spacing + spacing) % spacing).toFloat()
                    val oy = ((view.y * density % spacing + spacing) % spacing).toFloat()
                    var x = ox
                    while (x < size.width) { var y = oy; while (y < size.height) { drawCircle(hexColor(canvasColors.grid), .8f * density, Offset(x, y)); y += spacing }; x += spacing }
                    withTransform({
                        scale(density, density, Offset.Zero)
                        translate(view.x.toFloat(), view.y.toFloat())
                        scale(view.zoom.toFloat(), view.zoom.toFloat(), Offset.Zero)
                    }) {
                        val displayState = selection.display(state.elements)
                        val displayed = resolveConnectors(displayState).filter { it.id != draft?.id }
                        displayed.forEach { drawBoardElement(it, textMeasurer, images, dark = dark) }
                        if (tool == Tool.Arrow) displayed.filter { it.type == "arrow" }.flatMap { it.points }.forEach { drawCircle(hexColor(canvasColors.paper), (4/view.zoom).toFloat(), Offset(it.x.toFloat(),it.y.toFloat())); drawCircle(hexColor(canvasColors.handle), (4/view.zoom).toFloat(), Offset(it.x.toFloat(),it.y.toFloat()), style=Stroke((1/view.zoom).toFloat())) }
                        if (tool == Tool.Select) drawSelection(selection, displayed, view.zoom, dark)
                        drawPeerCursors(state.participants, textMeasurer, view.zoom, dark)
                        state.previews.mapNotNull { resolveConnector(it,state.elements) }.filter { preview -> state.elements.none { it.id == preview.id } }.forEach { drawBoardElement(it, textMeasurer, images, .65f, dark) }
                        draft?.let { resolveConnector(it,displayState) }?.let { drawBoardElement(it, textMeasurer, images, dark = dark) }
                    }
                }
                if (state.elements.isEmpty() && draft == null && state.previews.isEmpty()) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("A LITTLE SPACE. ENDLESS POSSIBILITIES.", fontSize = 10.sp, letterSpacing = 1.5.sp, color = colors.onSurfaceVariant)
                    Spacer(Modifier.height(18.dp)); Text("What’s on your mind?", fontSize = 34.sp, color = colors.onBackground)
                    Spacer(Modifier.height(12.dp)); Text("A rough sketch. A big idea. A place to start.", fontSize = 13.sp, color = colors.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp)); Text("Pick a tool and make it yours.", fontSize = 13.sp, color = colors.onSurfaceVariant)
                }
                Row(Modifier.align(Alignment.TopStart).padding(24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(shape = RoundedCornerShape(14.dp), shadowElevation = 3.dp, border = BorderStroke(1.dp, colors.outline)) {
                        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Tool.entries.forEach { item ->
                                TextButton(onClick = { cancel(); tool = item }, modifier = Modifier.width(125.dp).height(42.dp).testTag("tool-${item.wire}"), shape = RoundedCornerShape(8.dp), colors = ButtonDefaults.textButtonColors(containerColor = if (tool == item) colors.primaryContainer else Color.Transparent, contentColor = if (tool == item) colors.onPrimaryContainer else colors.onSurfaceVariant)) {
                                    Text(item.shortcut, fontSize = 11.sp, modifier = Modifier.width(24.dp)); Text(item.label, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    Surface(shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, colors.outline)) {
                        Column(Modifier.width(137.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("STROKE", fontSize = 9.sp, letterSpacing = 1.sp, color = colors.onSurfaceVariant)
                            Palette.chunked(3).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) { row.forEach { (label, hex) ->
                                Box(Modifier.size(29.dp).border(1.dp, if (color == hex) displayPaint(hex, dark) else Color.Transparent, CircleShape).padding(4.dp).background(displayPaint(hex, dark), CircleShape).clickable { color = hex }.semantics { contentDescription = label })
                            } } }
                            HorizontalDivider(color = colors.outline)
                            Row { listOf(2.0, 3.0, 6.0).forEach { value ->
                                Box(Modifier.size(34.dp, 29.dp).background(if (width == value) colors.primaryContainer else Color.Transparent, RoundedCornerShape(5.dp)).clickable { width = value }.semantics { contentDescription = "Stroke width ${value.toInt()}" }, contentAlignment = Alignment.Center) { Box(Modifier.size(17.dp, value.dp).background(colors.onSurfaceVariant, CircleShape)) }
                            } }
                        }
                    }
                }
                Column(Modifier.align(Alignment.TopEnd).padding(25.dp), horizontalAlignment = Alignment.End) {
                    Text(if (state.invite.isEmpty()) "Just this window, just for now." else "Shared live. Never saved.", color = colors.onSurfaceVariant, fontSize = 11.sp)
                    Text(if (state.invite.isEmpty()) "Closing discards your board." else "Gone when everyone leaves.", color = colors.onSurfaceVariant, fontSize = 11.sp)
                }
                Row(Modifier.align(Alignment.BottomStart).padding(24.dp).background(colors.surface, RoundedCornerShape(10.dp)).border(1.dp, colors.outline, RoundedCornerShape(10.dp)).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { zoom(1 / 1.2) }, enabled = view.zoom > .25, modifier = Modifier.width(40.dp)) { Text("−") }
                    Text("${(view.zoom * 100).roundToInt()}%", fontSize = 11.sp, modifier = Modifier.testTag("zoom"))
                    TextButton(onClick = { zoom(1.2) }, enabled = view.zoom < 4, modifier = Modifier.width(40.dp)) { Text("+") }
                    TextButton(onClick = { cancel(); view = View() }) { Text("Reset view", fontSize = 11.sp) }
                }
                Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp).background(colors.surface, RoundedCornerShape(10.dp))) {
                    InsertImageButton(controller, { view.world(Point(canvasSize.width / density / 2.0, canvasSize.height / density / 2.0)) }, ::cancel)
                    SnapshotFileActions(controller, origin, ::cancel, onImported = { cancel(); view = View(); textEdit = null })
                    TextButton(onClick = { cancel(); dialog = "recovery" }) { Text("Saved boards") }
                    PdfExportButton(state.boardName, state.elements, dark, ::cancel)
                    TextButton(onClick = { cancel(); controller.undo() }, enabled = state.canUndo, modifier = Modifier.testTag("undo")) { Text("Undo") }
                    TextButton(onClick = { cancel(); controller.redo() }, enabled = state.canRedo, modifier = Modifier.testTag("redo")) { Text("Redo") }
                }
                TextButton(onClick = { cancel(); dialog = "help" }, modifier = Modifier.align(Alignment.BottomEnd).padding(24.dp), colors = ButtonDefaults.textButtonColors(contentColor = colors.primary)) { Text("Help") }
                state.error?.let { error -> Surface(Modifier.align(Alignment.TopCenter).padding(top = 8.dp).widthIn(max = 480.dp), color = colors.errorContainer, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, if (dark) Color(0xff7a6338) else Color(0xffe0c89e))) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Text(error, Modifier.weight(1f), fontSize = 12.sp, color = colors.onErrorContainer); if (state.invite.isNotEmpty()) TextButton(onClick = controller::retry) { Text("Retry") } }
                } }
            }
            HorizontalDivider(color = colors.outline)
            Row(Modifier.fillMaxWidth().height(34.dp).background(colors.surface).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (space) "Pan" else tool.label, color = colors.primary, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(16.dp)); Text("V select · P pen · E eraser · R rectangle · O ellipse · L line · A arrow · T text · N note · H pan · Shift constrains shapes", color = colors.onSurfaceVariant, fontSize = 10.sp)
                Spacer(Modifier.weight(1f)); Text(if (state.connected == 0) "WEB ↔ DESKTOP / 03" else if (state.relayed > 0) "VIA RELAY / 03" else "DIRECT CONNECTION / 03", fontSize = 9.sp, color = colors.onSurfaceVariant, modifier = Modifier.testTag("connection-route"))
            }
        }
        textEdit?.let { editing -> TextEditor(editing, deleted = editingExisting && state.elements.none { it.id == editing.id }, onSave = { controller.put(it); textEdit = null }, onDismiss = { textEdit = null }) }
        when (dialog) {
            "share" -> AlertDialog(onDismissRequest = { dialog = null }, title = { Text("Make room for a friend.") }, text = {
                Column(Modifier.width(370.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.invite.isEmpty()) {
                        Text("Create a shared board from this window. Your existing drawing will be included.", fontSize = 13.sp)
                        OutlinedTextField(origin, { origin = it }, label = { Text("App address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Text("Use the address where the web app and signaling service run.", fontSize = 11.sp, color = colors.onSurfaceVariant)
                    } else {
                        Text("Open this invite in the web app or another desktop window.", fontSize = 13.sp)
                        val image = remember(state.invite) { qrImage(state.invite) }
                        if (image != null) Image(image, "QR code for this board", Modifier.size(192.dp).align(Alignment.CenterHorizontally))
                        OutlinedTextField(state.invite, {}, readOnly = true, label = { Text("Board invite") }, modifier = Modifier.fillMaxWidth().testTag("invite"))
                        Text(if (copied) "Link copied." else "The localhost address works on this computer only.", fontSize = 11.sp, color = colors.onSurfaceVariant)
                    }
                    Text("Board traffic is end-to-end encrypted. Anyone with the link can read, edit, and invite others. Keep it private.", fontSize = 11.sp, color = colors.onSurfaceVariant)
                }
            }, confirmButton = { Button(onClick = { if (state.invite.isEmpty()) controller.share(origin) else { clipboard.setText(AnnotatedString(state.invite)); copied = true } }) { Text(if (state.invite.isEmpty()) "Create invite" else "Copy invite") } }, dismissButton = { Row { if (state.invite.isNotEmpty()) TextButton(onClick = { dialog = "leave" }) { Text("Leave board") }; TextButton(onClick = { dialog = null }) { Text("Done") } } })
            "join" -> AlertDialog(onDismissRequest = { dialog = null }, title = { Text("Join a board") }, text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Paste the full invite link from the web or desktop app.", fontSize = 13.sp)
                OutlinedTextField(joinLink, { joinLink = it }, label = { Text("Invite link") }, modifier = Modifier.width(380.dp).testTag("join-link"))
                if (state.elements.isNotEmpty() || state.invite.isNotEmpty()) Text("Joining discards this window’s current copy. Other connected peers keep theirs.", fontSize = 12.sp, color = colors.onSurfaceVariant)
            } }, confirmButton = { Button(onClick = { controller.join(joinLink); view = View(); dialog = null }, enabled = joinLink.isNotBlank()) { Text("Join board") } }, dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } })
            "clear", "leave" -> {
                val leaving = dialog == "leave"
                AlertDialog(onDismissRequest = { dialog = null }, title = { Text(if (leaving) "Leave this board?" else "Clear this board?") }, text = {
                    Text(if (leaving) "Your copy will be discarded. Others can keep drawing; if you’re the last participant, the board is gone." else "Remove the objects you currently see for everyone on the board? There’s no undo in this version.")
                }, confirmButton = { Button(onClick = { cancel(); if (leaving) { controller.leave(); view = View() } else controller.remove(state.elements.map { it.id }); dialog = null }) { Text(if (leaving) "Leave" else "Clear board") } }, dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } })
            }
            "appearance" -> AlertDialog(onDismissRequest = { dialog = null }, title = { Text("Appearance") }, text = {
                AppearanceOptions(appearance) { appearance = it }
            }, confirmButton = { TextButton(onClick = { dialog = null }) { Text("Done") } })
            "help" -> AlertDialog(onDismissRequest = { dialog = null }, title = { Text("A few handy shortcuts") }, text = { Text("V select · P pen · E eraser · R rectangle · O ellipse · L line · A arrow · T text · N note · H pan\n\nSelect: click an object or drag a box around several, then drag to move. Shift-click toggles objects.\n\nDrag to draw. The eraser removes whole objects. Arrow endpoints attach to objects; drag an endpoint with Arrow to reconnect or detach. Deleting a target hides its connectors until restored. Hold Shift for squares, circles, or snapped lines. Hold Space and drag to pan; scroll to pan, Ctrl/⌘ + scroll to zoom. Escape cancels a draft.\n\nUse Share to create an invite or Join to paste one. Drawing lives only in participant memory. Invites authenticate peers and board traffic is end-to-end encrypted. Anyone with the link can read and edit the board.", fontSize = 13.sp) }, confirmButton = { TextButton(onClick = { dialog = null }) { Text("Back to the board") } })
        }
    }
}
