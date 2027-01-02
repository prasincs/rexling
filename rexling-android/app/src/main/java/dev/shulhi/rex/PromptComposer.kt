package dev.shulhi.rex

import android.icu.text.BreakIterator
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class PromptPane(val server: String, val session: String, val block: String)

internal class PromptDraft(val pane: PromptPane) {
    var value by mutableStateOf(TextFieldValue())
    var attachment by mutableStateOf<Uri?>(null)
    var sending by mutableStateOf(false)
    var error by mutableStateOf("")
    val hasContent get() = value.text.isNotBlank() || attachment != null
    var layout: TextLayoutResult? = null
    private var column: Float? = null

    fun edit(next: TextFieldValue) {
        value = next
        column = null
        error = ""
    }

    fun paste(text: String) {
        val selection = value.selection
        val result = value.text.replaceRange(selection.min, selection.max, text)
        edit(TextFieldValue(result, TextRange(selection.min + text.length)))
    }

    fun pasteClipboard(context: Context) {
        val pasted = runCatching {
            pasteTerminalClipboard(context, { uri ->
                if (attachment != null) false else {
                    attachment = uri
                    true
                }
            }, ::paste)
        }.getOrDefault(false)
        error = if (pasted) "" else "Nothing to paste or an attachment is already selected."
    }

    fun move(direction: String) {
        val selection = value.selection
        val cursor = selection.end
        val text = value.text
        val next = when (direction) {
            "left", "right" -> {
                column = null
                if (!selection.collapsed) {
                    if (direction == "left") selection.min else selection.max
                } else {
                    val boundaries = BreakIterator.getCharacterInstance().apply { setText(text) }
                    val offset = if (direction == "left") boundaries.preceding(cursor) else boundaries.following(cursor)
                    if (offset == BreakIterator.DONE) cursor else offset
                }
            }
            "up", "down" -> {
                val lines = layout?.takeIf { it.layoutInput.text.text == text } ?: return
                val line = lines.getLineForOffset(cursor)
                val nextLine = line + if (direction == "up") -1 else 1
                if (nextLine !in 0 until lines.lineCount) return
                val x = column ?: lines.getCursorRect(cursor).left.also { column = it }
                val y = (lines.getLineTop(nextLine) + lines.getLineBottom(nextLine)) / 2f
                lines.getOffsetForPosition(Offset(x, y))
            }
            else -> return
        }
        value = value.copy(selection = TextRange(next), composition = null)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable internal fun BoxScope.PromptComposer(
    draft: PromptDraft, haze: HazeState, backdrop: Backdrop?, exitProgress: () -> Float = { 0f }, onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    var actionsExpanded by remember(draft) { mutableStateOf(false) }
    val close by rememberUpdatedState(onClose)
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        if (it != null) draft.attachment = it
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) draft.attachment = it
    }
    LaunchedEffect(focus) {
        focus.requestFocus()
        keyboard?.show()
    }
    DisposableEffect(draft) { onDispose { draft.layout = null } }
    // Keep a tap outside the editor from also activating the terminal underneath it.
    val toolbar = LocalWorkspaceNoticeObstacles.current?.get(FloatingControlsNoticeAnchor)
    var paneBottom by remember { mutableFloatStateOf(0f) }
    val clearance = with(LocalDensity.current) { toolbar?.let { (paneBottom-it.top).coerceAtLeast(0f).toDp() } ?: 0.dp }
    Box(Modifier.matchParentSize().then(Modifier.onGloballyPositioned {
        paneBottom=it.boundsInWindow().bottom
    }).pointerInput(draft) { detectTapGestures { close() } })
    val shape = RoundedCornerShape(22.dp)
    Column(Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = size.height * exitProgress() }.padding(start=12.dp,end=12.dp,top=10.dp,bottom=10.dp+clearance)
        .widthIn(max = 600.dp).fillMaxWidth().testTag("Prompt composer")
        .paneControlGlass(haze, backdrop, shape, readable = true, frostLevel = 100)
        .pointerInput(draft) { detectTapGestures { focus.requestFocus(); keyboard?.show() } }
        .padding(horizontal = 10.dp, vertical = 8.dp)) {
        BasicTextField(
            value = draft.value, onValueChange = draft::edit,
            modifier = Modifier.fillMaxWidth().focusRequester(focus).padding(horizontal = 8.dp, vertical = 4.dp),
            textStyle = SettingsType.row.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary), minLines = 4, maxLines = 10,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
            onTextLayout = { draft.layout = it },
            decorationBox = { field ->
                Box {
                    if (draft.value.text.isEmpty()) Text("Write a prompt", style = SettingsType.row,
                        color = colors.onSurfaceVariant)
                    field()
                }
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f, fill = false)
                .paneControlGlass(haze, backdrop, CircleShape, tint = colors.surfaceVariant,
                    readable = true, frostLevel = 100),
                verticalAlignment = Alignment.CenterVertically) {
                ChromeButton(if (actionsExpanded) ChromeIcon.CLOSE else ChromeIcon.ADD,
                    if (actionsExpanded) "Collapse prompt actions" else "Add to prompt",
                    modifier = Modifier.size(48.dp)) {
                    actionsExpanded = !actionsExpanded
                }
                AnimatedVisibility(actionsExpanded,
                    enter = expandHorizontally(MaterialTheme.motionScheme.fastSpatialSpec(), Alignment.Start),
                    exit = shrinkHorizontally(MaterialTheme.motionScheme.fastSpatialSpec(), Alignment.Start)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 8.dp)
                        .testTag("Prompt actions"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChromeButton(ChromeIcon.IMAGE, "Choose photo", enabled = draft.attachment == null,
                            modifier = Modifier.size(48.dp)) {
                            actionsExpanded = false
                            photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        ChromeButton(ChromeIcon.FILE, "Attach file", enabled = draft.attachment == null,
                            modifier = Modifier.size(48.dp)) {
                            actionsExpanded = false
                            file.launch(arrayOf("*/*"))
                        }
                        ChromeButton(ChromeIcon.PASTE, "Paste", modifier = Modifier.size(48.dp)) {
                            actionsExpanded = false
                            draft.pasteClipboard(context)
                        }
                    }
                }
            }
            ChromeButton(ChromeIcon.CLOSE, "Close composer", onClick = onClose)
        }
        draft.attachment?.let { uri ->
            val name by produceState("Attachment", uri) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { if (it.moveToFirst()) it.getString(0) else null }
                    }.getOrNull() ?: "Attachment"
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                ChromeSymbol(ChromeIcon.FILE, Modifier.size(18.dp), colors.onSurfaceVariant)
                Text(name, Modifier.weight(1f).padding(horizontal = 8.dp), style = SettingsType.detail,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                ChromeButton(ChromeIcon.DELETE, "Remove attachment") { draft.attachment = null }
            }
        }
        if (draft.error.isNotEmpty()) Text(draft.error, Modifier.padding(horizontal = 8.dp),
            style = SettingsType.detail, color = colors.error)
    }
}
